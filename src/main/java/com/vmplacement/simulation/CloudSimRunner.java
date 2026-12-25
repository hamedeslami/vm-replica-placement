package com.vmplacement.simulation;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PhysicalMachine;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.model.VirtualMachine;
import org.cloudsimplus.allocationpolicies.VmAllocationPolicySimple;
import org.cloudsimplus.brokers.DatacenterBrokerSimple;
import org.cloudsimplus.cloudlets.Cloudlet;
import org.cloudsimplus.cloudlets.CloudletSimple;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.datacenters.DatacenterSimple;
import org.cloudsimplus.hosts.Host;
import org.cloudsimplus.hosts.HostSimple;
import org.cloudsimplus.resources.Pe;
import org.cloudsimplus.resources.PeSimple;
import org.cloudsimplus.schedulers.cloudlet.CloudletSchedulerTimeShared;
import org.cloudsimplus.schedulers.vm.VmSchedulerTimeShared;
import org.cloudsimplus.vms.Vm;
import org.cloudsimplus.vms.VmSimple;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Runs a fixed NSGA-III placement in CloudSim Plus. */
public final class CloudSimRunner {
    private static final long HOST_BW_MBPS = 100_000;
    private static final long HOST_STORAGE_MB = 1_000_000;
    private static final long VM_BW_MBPS = 1_000;
    private static final long VM_STORAGE_MB = 10_000;
    private static final double VM_MIPS_PER_PE = 1_000;

    public SimulationResult run(Dataset dataset, PlacementSolution placement) {
        return run(dataset, placement, 10_000);
    }

    /**
     * @param cloudletLength cloudlet length in MI; this is a simulation workload
     *                       parameter, not a value supplied by the placement paper.
     */
    public SimulationResult run(Dataset dataset, PlacementSolution placement, long cloudletLength) {
        if (cloudletLength <= 0) throw new IllegalArgumentException("Cloudlet length must be > 0");
        if (!new ConstraintValidator().isFeasible(dataset, placement)) {
            throw new IllegalArgumentException("Placement must be feasible before CloudSim execution");
        }

        CloudSimPlus simulation = new CloudSimPlus();
        List<Host> hosts = createHosts(dataset);
        Map<Integer, Host> hostById = new HashMap<>();
        hosts.forEach(host -> hostById.put(Math.toIntExact(host.getId()), host));

        Map<Integer, Integer> targetHostByVm = new HashMap<>();
        for (int vmId = 0; vmId < placement.size(); vmId++) {
            targetHostByVm.put(vmId, placement.getHost(vmId));
        }
        VmAllocationPolicySimple fixedPlacementPolicy = new VmAllocationPolicySimple((policy, vm) -> {
            Integer targetId = targetHostByVm.get(Math.toIntExact(vm.getId()));
            if (targetId == null) return Optional.empty();
            Host target = hostById.get(targetId);
            return target != null && target.isSuitableForVm(vm) ? Optional.of(target) : Optional.empty();
        });

        new DatacenterSimple(simulation, hosts, fixedPlacementPolicy)
                .setSchedulingInterval(1.0);
        DatacenterBrokerSimple broker = new DatacenterBrokerSimple(simulation);

        List<Vm> vms = createVms(dataset);
        List<Cloudlet> cloudlets = createCloudlets(dataset, cloudletLength);
        for (int i = 0; i < cloudlets.size(); i++) {
            cloudlets.get(i).setVm(vms.get(i));
        }
        broker.submitVmList(vms);
        broker.submitCloudletList(cloudlets);
        simulation.start();

        List<Cloudlet> finished = broker.getCloudletFinishedList();
        List<SimulationResult.VmExecutionResult> rows = new ArrayList<>();
        for (Cloudlet cloudlet : finished) {
            Vm vm = cloudlet.getVm();
            int vmId = Math.toIntExact(vm.getId());
            rows.add(new SimulationResult.VmExecutionResult(
                    vmId,
                    placement.getHost(vmId),
                    Math.toIntExact(vm.getHost().getId()),
                    cloudlet.getId(),
                    cloudlet.getExecStartTime(),
                    cloudlet.getFinishTime(),
                    cloudlet.getActualCpuTime()
            ));
        }

        int createdVmCount = (int) vms.stream()
        .filter(vm -> vm.getHost() != Host.NULL)
        .count();
        return new SimulationResult(
                simulation.clock(), vms.size(), createdVmCount, finished.size(), rows);
    }

    
    private List<Host> createHosts(Dataset dataset) {
        List<Host> hosts = new ArrayList<>(dataset.numberOfPms());

        for (PhysicalMachine pm : dataset.physicalMachines()) {
            List<Pe> pes = new ArrayList<>(pm.cpuCapacityCores());

            double mipsPerPe = pm.clockRateGHz() * 1_000.0;

            for (int peId = 0; peId < pm.cpuCapacityCores(); peId++) {
                pes.add(new PeSimple(mipsPerPe));
            }

            HostSimple host = new HostSimple(
                    pm.ramCapacityMiB(),
                    HOST_BW_MBPS,
                    HOST_STORAGE_MB,
                    pes
            );

            host.setId(pm.id());
            host.setVmScheduler(new VmSchedulerTimeShared());

            hosts.add(host);
        }

        return hosts;
    }


    private List<Vm> createVms(Dataset dataset) {
        List<Vm> vms = new ArrayList<>(dataset.numberOfVms());
        for (VirtualMachine source : dataset.virtualMachines()) {
            Vm vm = new VmSimple(source.id(), VM_MIPS_PER_PE, source.cpuRequiredCores())
                    .setRam(source.ramRequiredMiB())
                    .setBw(VM_BW_MBPS)
                    .setSize(VM_STORAGE_MB)
                    .setCloudletScheduler(new CloudletSchedulerTimeShared());
            vms.add(vm);
        }
        return vms;
    }

    private List<Cloudlet> createCloudlets(Dataset dataset, long length) {
        List<Cloudlet> cloudlets = new ArrayList<>(dataset.numberOfVms());
        for (VirtualMachine vm : dataset.virtualMachines()) {
            cloudlets.add(new CloudletSimple(vm.id(), length, vm.cpuRequiredCores()));
        }
        return cloudlets;
    }
}
