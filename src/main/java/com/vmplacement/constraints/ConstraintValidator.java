package com.vmplacement.constraints;

import com.vmplacement.model.*;

import java.util.*;

public final class ConstraintValidator {

    public List<ConstraintViolation> validate(Dataset dataset, PlacementSolution solution) {
        Objects.requireNonNull(dataset);
        Objects.requireNonNull(solution);

        if (solution.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("Chromosome length must equal M + R");
        }

        List<ConstraintViolation> violations = new ArrayList<>();
        int n = dataset.numberOfPms();

        long[] ramUsed = new long[n];
        long[] cpuUsed = new long[n];
        List<List<Integer>> vmIdsByPm = new ArrayList<>(n);
        for (int i = 0; i < n; i++) vmIdsByPm.add(new ArrayList<>());

        for (int vmId = 0; vmId < solution.size(); vmId++) {
            int pmId = solution.getHost(vmId);
            if (pmId == -1) {
                violations.add(new ConstraintViolation(
                        ConstraintViolation.Type.UNASSIGNED_VM, vmId, -1,
                        "VM " + vmId + " is not assigned to a PM"));
                continue;
            }
            if (pmId < 0 || pmId >= n) {
                violations.add(new ConstraintViolation(
                        ConstraintViolation.Type.INVALID_PM_ID, vmId, pmId,
                        "VM " + vmId + " references unknown PM " + pmId));
                continue;
            }

            VirtualMachine vm = dataset.vm(vmId);
            ramUsed[pmId] += vm.ramRequiredMiB();
            cpuUsed[pmId] += vm.cpuRequiredCores();
            vmIdsByPm.get(pmId).add(vmId);
        }

        for (int pmId = 0; pmId < n; pmId++) {
            PhysicalMachine pm = dataset.pm(pmId);
            if (cpuUsed[pmId] > pm.cpuCapacityCores()) {
                for (int vmId : vmIdsByPm.get(pmId)) {
                    violations.add(new ConstraintViolation(
                            ConstraintViolation.Type.CPU_CAPACITY, vmId, pmId,
                            "PM " + pmId + " CPU usage " + cpuUsed[pmId]
                                    + " exceeds capacity " + pm.cpuCapacityCores()));
                }
            }
            if (ramUsed[pmId] > pm.ramCapacityMiB()) {
                for (int vmId : vmIdsByPm.get(pmId)) {
                    violations.add(new ConstraintViolation(
                            ConstraintViolation.Type.RAM_CAPACITY, vmId, pmId,
                            "PM " + pmId + " RAM usage " + ramUsed[pmId]
                                    + " MiB exceeds capacity " + pm.ramCapacityMiB() + " MiB"));
                }
            }
        }

        for (VmReplicaMapping mapping : dataset.replicaMappings()) {
            int primaryPm = solution.getHost(mapping.primaryVmId());
            if (primaryPm < 0 || primaryPm >= n) continue;

            for (int replicaId : mapping.replicaVmIds()) {
                int replicaPm = solution.getHost(replicaId);
                if (replicaPm == primaryPm) {
                    violations.add(new ConstraintViolation(
                            ConstraintViolation.Type.PRIMARY_REPLICA_COLOCATION,
                            replicaId, replicaPm,
                            "Primary VM " + mapping.primaryVmId()
                                    + " and replica VM " + replicaId
                                    + " are placed on the same PM " + primaryPm));
                } else if (replicaPm >= 0 && replicaPm < n
                        && !hardwareStrictlyStronger(dataset.pm(replicaPm), dataset.pm(primaryPm))) {
                    violations.add(new ConstraintViolation(
                            ConstraintViolation.Type.REPLICA_HARDWARE_INCOMPATIBLE,
                            replicaId, replicaPm,
                            "Replica VM " + replicaId + " is hosted by PM " + replicaPm
                                    + " whose RAM/CPU/clock is not strictly stronger than primary host PM " + primaryPm));
                }
            }
        }

        return List.copyOf(violations);
    }

    public boolean isFeasible(Dataset dataset, PlacementSolution solution) {
        Objects.requireNonNull(dataset);
        Objects.requireNonNull(solution);
        if (solution.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("Chromosome length must equal M + R");
        }

        int n = dataset.numberOfPms();
        long[] ramUsed = new long[n];
        long[] cpuUsed = new long[n];
        for (int vmId = 0; vmId < solution.size(); vmId++) {
            int pmId = solution.getHost(vmId);
            if (pmId < 0 || pmId >= n) return false;
            VirtualMachine vm = dataset.vm(vmId);
            ramUsed[pmId] += vm.ramRequiredMiB();
            cpuUsed[pmId] += vm.cpuRequiredCores();
        }
        for (int pmId = 0; pmId < n; pmId++) {
            PhysicalMachine pm = dataset.pm(pmId);
            if (ramUsed[pmId] > pm.ramCapacityMiB()
                    || cpuUsed[pmId] > pm.cpuCapacityCores()) return false;
        }
        for (VmReplicaMapping mapping : dataset.replicaMappings()) {
            int primaryHost = solution.getHost(mapping.primaryVmId());
            for (int replicaId : mapping.replicaVmIds()) {
                int replicaHost = solution.getHost(replicaId);
                if (replicaHost == primaryHost) return false;
                if (replicaHost < 0 || replicaHost >= n
                        || !hardwareStrictlyStronger(dataset.pm(replicaHost), dataset.pm(primaryHost))) return false;
            }
        }
        return true;
    }

    /**
     * Checks whether adding vmId to pmId is feasible against all currently
     * assigned VMs in the solution. vmId must be unassigned in this solution.
     */
    public boolean canPlace(
            Dataset dataset,
            PlacementSolution solution,
            int vmId,
            int pmId
    ) {
        if (pmId < 0 || pmId >= dataset.numberOfPms()) return false;
        if (solution.getHost(vmId) != -1) return false;

        PhysicalMachine pm = dataset.pm(pmId);
        VirtualMachine candidate = dataset.vm(vmId);
        long ram = candidate.ramRequiredMiB();
        long cpu = candidate.cpuRequiredCores();

        for (int otherId = 0; otherId < solution.size(); otherId++) {
            if (otherId == vmId || solution.getHost(otherId) != pmId) continue;
            ram += dataset.vm(otherId).ramRequiredMiB();
            cpu += dataset.vm(otherId).cpuRequiredCores();
        }

        if (ram > pm.ramCapacityMiB() || cpu > pm.cpuCapacityCores()) return false;

        OptionalInt primary = dataset.primaryOfReplica(vmId);
        if (primary.isPresent() && solution.getHost(primary.getAsInt()) == pmId) return false;

        for (int replicaId : dataset.replicasOf(vmId)) {
            int replicaHost = solution.getHost(replicaId);
            if (replicaHost == pmId) return false;
            if (replicaHost >= 0 && replicaHost < dataset.numberOfPms()
                    && !hardwareStrictlyStronger(dataset.pm(replicaHost), pm)) return false;
        }

        if (primary.isPresent()) {
            int primaryHost = solution.getHost(primary.getAsInt());
            if (primaryHost >= 0 && !hardwareStrictlyStronger(dataset.pm(pmId), dataset.pm(primaryHost))) return false;
        }

        return true;
    }

    /** A replica host must be no weaker in any dimension and strictly stronger in at least one. */
    public static boolean hardwareStrictlyStronger(PhysicalMachine candidate, PhysicalMachine required) {
        return candidate.ramCapacityMiB() >= required.ramCapacityMiB()
                && candidate.cpuCapacityCores() >= required.cpuCapacityCores()
                && candidate.clockRateGHz() + 1e-9 >= required.clockRateGHz()
                && (candidate.ramCapacityMiB() > required.ramCapacityMiB()
                || candidate.cpuCapacityCores() > required.cpuCapacityCores()
                || candidate.clockRateGHz() > required.clockRateGHz() + 1e-9);
    }
}
