package com.vmplacement.constraints;

import com.vmplacement.model.*;

import java.util.*;

/**
 * Deterministic interpretation of the paper's Algorithm 1.
 * Resource usage is maintained incrementally during reinsertion so candidate
 * PM checks do not rescan the complete VM chromosome.
 */
public final class SolutionRepair {
    private final ConstraintValidator validator;

    public SolutionRepair(ConstraintValidator validator) {
        this.validator = Objects.requireNonNull(validator);
    }

    public PlacementSolution repair(Dataset dataset, PlacementSolution original) {
        if (original.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("Chromosome length must equal M + R");
        }

        PlacementSolution repaired = original.copy();
        Set<Integer> invalidVmIds = findInvalidVmIds(dataset, repaired);
        if (invalidVmIds.isEmpty()) return repaired;
        for (int vmId : invalidVmIds) repaired.setHost(vmId, -1);

        long[] ramUsed = new long[dataset.numberOfPms()];
        long[] cpuUsed = new long[dataset.numberOfPms()];
        for (int vmId = 0; vmId < repaired.size(); vmId++) {
            int pmId = repaired.getHost(vmId);
            if (pmId >= 0 && pmId < dataset.numberOfPms()) {
                ramUsed[pmId] += dataset.vm(vmId).ramRequiredMiB();
                cpuUsed[pmId] += dataset.vm(vmId).cpuRequiredCores();
            }
        }

        List<Integer> ordered = new ArrayList<>(invalidVmIds);
        // Reinsert resource-heavy VMs first to reduce greedy dead-ends on heterogeneous PMs.
        // The paper does not specify the order of invalid VMs; ties are resolved by VM id.
        ordered.sort(Comparator
                // A primary must be reinserted before its replicas so their
                // strict hardware-superiority requirement can be evaluated.
                .comparing((Integer id) -> dataset.primaryOfReplica(id).isPresent())
                .thenComparing(Comparator.comparingInt(
                        (Integer id) -> dataset.vm(id).cpuRequiredCores()).reversed())
                .thenComparing(Comparator.comparingLong(
                        (Integer id) -> dataset.vm(id).ramRequiredMiB()).reversed())
                .thenComparingInt(Integer::intValue));
        for (int vmId : ordered) {
            int selectedPm = selectPm(dataset, repaired, vmId, ramUsed, cpuUsed);
            if (selectedPm < 0) {
                throw new IllegalStateException("No feasible PM found while repairing VM " + vmId
                        + ". Dataset may be infeasible.");
            }
            repaired.setHost(vmId, selectedPm);
            ramUsed[selectedPm] += dataset.vm(vmId).ramRequiredMiB();
            cpuUsed[selectedPm] += dataset.vm(vmId).cpuRequiredCores();
        }

        if (!validator.isFeasible(dataset, repaired)) {
            throw new IllegalStateException("Repair finished but solution is still infeasible.");
        }
        return repaired;
    }

    private Set<Integer> findInvalidVmIds(Dataset dataset, PlacementSolution solution) {
        int n = dataset.numberOfPms();
        boolean[] invalid = new boolean[solution.size()];
        long[] ram = new long[n];
        long[] cpu = new long[n];

        for (int vmId = 0; vmId < solution.size(); vmId++) {
            int pmId = solution.getHost(vmId);
            if (pmId == -1 || pmId < 0 || pmId >= n) {
                invalid[vmId] = true;
                continue;
            }
            VirtualMachine vm = dataset.vm(vmId);
            ram[pmId] += vm.ramRequiredMiB();
            cpu[pmId] += vm.cpuRequiredCores();
        }

        boolean[] overloaded = new boolean[n];
        for (int pmId = 0; pmId < n; pmId++) {
            PhysicalMachine pm = dataset.pm(pmId);
            overloaded[pmId] = ram[pmId] > pm.ramCapacityMiB()
                    || cpu[pmId] > pm.cpuCapacityCores();
        }
        for (int vmId = 0; vmId < solution.size(); vmId++) {
            int pmId = solution.getHost(vmId);
            if (pmId >= 0 && pmId < n && overloaded[pmId]) invalid[vmId] = true;
        }

        for (VmReplicaMapping mapping : dataset.replicaMappings()) {
            int primaryId = mapping.primaryVmId();
            int primaryPm = solution.getHost(primaryId);
            boolean groupInvalid = primaryPm < 0 || primaryPm >= n;
            for (int replicaId : mapping.replicaVmIds()) {
                int replicaPm = solution.getHost(replicaId);
                if (replicaPm < 0 || replicaPm >= n || replicaPm == primaryPm
                        || (primaryPm >= 0 && primaryPm < n
                        && !ConstraintValidator.hardwareStrictlyStronger(dataset.pm(replicaPm), dataset.pm(primaryPm)))) {
                    groupInvalid = true;
                }
            }
            if (groupInvalid) {
                invalid[primaryId] = true;
                for (int replicaId : mapping.replicaVmIds()) invalid[replicaId] = true;
            }
        }

        Set<Integer> result = new LinkedHashSet<>();
        for (int vmId = 0; vmId < invalid.length; vmId++) {
            if (invalid[vmId]) result.add(vmId);
        }
        return result;
    }

    private int selectPm(Dataset dataset, PlacementSolution solution, int vmId,
                         long[] ramUsed, long[] cpuUsed) {
        VirtualMachine vm = dataset.vm(vmId);
        OptionalInt primaryId = dataset.primaryOfReplica(vmId);
        int primaryHost = primaryId.isPresent() ? solution.getHost(primaryId.getAsInt()) : -1;
        int bestPm = -1;
        double bestScore = Double.POSITIVE_INFINITY;
        int bestReplicaOptions = -1;
        double bestCapabilityScore = Double.POSITIVE_INFINITY;
        for (int pmId = 0; pmId < dataset.numberOfPms(); pmId++) {
            PhysicalMachine pm = dataset.pm(pmId);
            if (ramUsed[pmId] + vm.ramRequiredMiB() > pm.ramCapacityMiB()
                    || cpuUsed[pmId] + vm.cpuRequiredCores() > pm.cpuCapacityCores()) {
                continue;
            }
            if (primaryHost == pmId) continue;
            if (primaryHost >= 0 && !ConstraintValidator.hardwareStrictlyStronger(pm, dataset.pm(primaryHost))) continue;
            if (primaryHost >= 0) {
                double score = dataset.distance(pmId, primaryHost);
                if (score < bestScore || (Double.compare(score, bestScore) == 0 && pmId < bestPm)) {
                    bestScore = score;
                    bestPm = pmId;
                }
            } else {
                int replicaOptions = countReplicaHostOptions(dataset, vmId, pmId);
                if (!dataset.replicasOf(vmId).isEmpty() && replicaOptions == 0) continue;
                double capabilityScore = capabilityScore(dataset, pm);
                if (replicaOptions > bestReplicaOptions
                        || (replicaOptions == bestReplicaOptions && capabilityScore < bestCapabilityScore)
                        || (replicaOptions == bestReplicaOptions
                        && Double.compare(capabilityScore, bestCapabilityScore) == 0
                        && (bestPm < 0 || pmId < bestPm))) {
                    bestReplicaOptions = replicaOptions;
                    bestCapabilityScore = capabilityScore;
                    bestPm = pmId;
                }
            }
        }
        return bestPm;
    }
    private int countReplicaHostOptions(Dataset dataset, int primaryVmId, int primaryPmId) {
        int minimumOptions = Integer.MAX_VALUE;
        for (int replicaId : dataset.replicasOf(primaryVmId)) {
            VirtualMachine replicaVm = dataset.vm(replicaId);
            int options = 0;
            for (int pmId = 0; pmId < dataset.numberOfPms(); pmId++) {
                if (pmId == primaryPmId) continue;
                PhysicalMachine candidate = dataset.pm(pmId);
                if (ConstraintValidator.hardwareStrictlyStronger(candidate, dataset.pm(primaryPmId))
                        && candidate.ramCapacityMiB() >= replicaVm.ramRequiredMiB()
                        && candidate.cpuCapacityCores() >= replicaVm.cpuRequiredCores()) {
                    options++;
                }
            }
            if (options == 0) return 0;
            minimumOptions = Math.min(minimumOptions, options);
        }
        return minimumOptions == Integer.MAX_VALUE ? 0 : minimumOptions;
    }

    /** Lower values prefer less capable hosts, preserving stronger PMs for replicas. */
    private double capabilityScore(Dataset dataset, PhysicalMachine pm) {
        double maxRam = 0;
        double maxCores = 0;
        double maxClock = 0;
        for (int i = 0; i < dataset.numberOfPms(); i++) {
            PhysicalMachine candidate = dataset.pm(i);
            maxRam = Math.max(maxRam, candidate.ramCapacityMiB());
            maxCores = Math.max(maxCores, candidate.cpuCapacityCores());
            maxClock = Math.max(maxClock, candidate.clockRateGHz());
        }
        return pm.ramCapacityMiB() / maxRam
                + pm.cpuCapacityCores() / maxCores
                + pm.clockRateGHz() / maxClock;
    }

}
