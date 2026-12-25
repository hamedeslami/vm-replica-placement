package com.vmplacement.constraints;

import com.vmplacement.model.*;

import java.util.*;
import java.util.concurrent.atomic.LongAdder;

/**
 * Deterministic interpretation of the paper's Algorithm 1.
 * Resource usage is maintained incrementally during reinsertion so candidate
 * PM checks do not rescan the complete VM chromosome.
 */
public final class SolutionRepair {
    private final ConstraintValidator validator;
    private final LongAdder repairCalls = new LongAdder();
    private final LongAdder failedRepairs = new LongAdder();
    private final LongAdder invalidVmsReinserted = new LongAdder();
    private final LongAdder pmCandidatesExamined = new LongAdder();
    private final LongAdder profileBuilds = new LongAdder();

    private Dataset cachedDataset;
    private RepairContext cachedContext;

    public record RepairStatistics(
            long repairCalls,
            long failedRepairs,
            long invalidVmsReinserted,
            long pmCandidatesExamined,
            long profileBuilds
    ) {}

    public SolutionRepair(ConstraintValidator validator) {
        this.validator = Objects.requireNonNull(validator);
    }

    public RepairStatistics statistics() {
        return new RepairStatistics(
                repairCalls.sum(),
                failedRepairs.sum(),
                invalidVmsReinserted.sum(),
                pmCandidatesExamined.sum(),
                profileBuilds.sum()
        );
    }

    public PlacementSolution repair(Dataset dataset, PlacementSolution original) {
        repairCalls.increment();
        try {
            return repairInternal(dataset, original);
        } catch (RuntimeException failure) {
            failedRepairs.increment();
            throw failure;
        }
    }

    private PlacementSolution repairInternal(Dataset dataset, PlacementSolution original) {
        if (original.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("Chromosome length must equal M + R");
        }

        PlacementSolution repaired = original.copy();
        Set<Integer> invalidVmIds = findInvalidVmIds(dataset, repaired);
        if (invalidVmIds.isEmpty()) return repaired;
        invalidVmsReinserted.add(invalidVmIds.size());
        RepairContext context = contextFor(dataset);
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
            int selectedPm = selectPm(dataset, repaired, vmId, ramUsed, cpuUsed, context);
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
                         long[] ramUsed, long[] cpuUsed, RepairContext context) {
        // selectPm inspects every PM exactly once; record the search work for the experiment.
        pmCandidatesExamined.add(dataset.numberOfPms());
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
                int replicaOptions = context.countReplicaHostOptions(dataset, vmId, pmId);
                if (!dataset.replicasOf(vmId).isEmpty() && replicaOptions == 0) continue;
                double capabilityScore = context.capabilityScore(pmId);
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
    /**
     * Reuses immutable hardware/resource profiles across all repair calls for one dataset.
     * The old implementation rescanned all PMs inside the PM-candidate loop. Here those
     * dataset-only counts and normalized capability scores are computed once.
     */
    private synchronized RepairContext contextFor(Dataset dataset) {
        if (cachedDataset != dataset) {
            cachedContext = new RepairContext(dataset);
            cachedDataset = dataset;
            profileBuilds.increment();
        }
        return cachedContext;
    }

    private static final class RepairContext {
        private final Map<HardwareKey, Map<ResourceKey, Integer>> replicaHostOptions = new HashMap<>();
        private final double[] capabilityScores;

        private RepairContext(Dataset dataset) {
            double maxRam = 0;
            double maxCores = 0;
            double maxClock = 0;
            Set<HardwareKey> hardwareProfiles = new HashSet<>();
            Set<ResourceKey> resourceProfiles = new HashSet<>();

            for (int pmId = 0; pmId < dataset.numberOfPms(); pmId++) {
                PhysicalMachine pm = dataset.pm(pmId);
                hardwareProfiles.add(HardwareKey.of(pm));
                maxRam = Math.max(maxRam, pm.ramCapacityMiB());
                maxCores = Math.max(maxCores, pm.cpuCapacityCores());
                maxClock = Math.max(maxClock, pm.clockRateGHz());
            }
            for (int vmId = 0; vmId < dataset.numberOfVms(); vmId++) {
                VirtualMachine vm = dataset.vm(vmId);
                resourceProfiles.add(ResourceKey.of(vm));
            }

            capabilityScores = new double[dataset.numberOfPms()];
            for (int pmId = 0; pmId < dataset.numberOfPms(); pmId++) {
                PhysicalMachine pm = dataset.pm(pmId);
                capabilityScores[pmId] = pm.ramCapacityMiB() / maxRam
                        + pm.cpuCapacityCores() / maxCores
                        + pm.clockRateGHz() / maxClock;
            }

            for (HardwareKey primaryProfile : hardwareProfiles) {
                Map<ResourceKey, Integer> countsByResource = new HashMap<>();
                for (ResourceKey resourceProfile : resourceProfiles) {
                    int count = 0;
                    for (int candidatePmId = 0; candidatePmId < dataset.numberOfPms(); candidatePmId++) {
                        PhysicalMachine candidate = dataset.pm(candidatePmId);
                        if (isStrictlyStronger(candidate, primaryProfile)
                                && candidate.ramCapacityMiB() >= resourceProfile.ramMiB()
                                && candidate.cpuCapacityCores() >= resourceProfile.cpuCores()) {
                            count++;
                        }
                    }
                    countsByResource.put(resourceProfile, count);
                }
                replicaHostOptions.put(primaryProfile, Map.copyOf(countsByResource));
            }
        }

        private int countReplicaHostOptions(Dataset dataset, int primaryVmId, int primaryPmId) {
            List<Integer> replicas = dataset.replicasOf(primaryVmId);
            if (replicas.isEmpty()) return 0;

            Map<ResourceKey, Integer> countsByResource =
                    replicaHostOptions.get(HardwareKey.of(dataset.pm(primaryPmId)));
            int minimumOptions = Integer.MAX_VALUE;
            for (int replicaId : replicas) {
                int options = countsByResource.getOrDefault(
                        ResourceKey.of(dataset.vm(replicaId)), 0);
                if (options == 0) return 0;
                minimumOptions = Math.min(minimumOptions, options);
            }
            return minimumOptions == Integer.MAX_VALUE ? 0 : minimumOptions;
        }

        private double capabilityScore(int pmId) {
            return capabilityScores[pmId];
        }

        private static boolean isStrictlyStronger(PhysicalMachine candidate, HardwareKey required) {
            double requiredClock = Double.longBitsToDouble(required.clockBits());
            return candidate.ramCapacityMiB() >= required.ramMiB()
                    && candidate.cpuCapacityCores() >= required.cpuCores()
                    && candidate.clockRateGHz() + 1e-9 >= requiredClock
                    && (candidate.ramCapacityMiB() > required.ramMiB()
                    || candidate.cpuCapacityCores() > required.cpuCores()
                    || candidate.clockRateGHz() > requiredClock + 1e-9);
        }
    }

    private record HardwareKey(long ramMiB, int cpuCores, long clockBits) {
        private static HardwareKey of(PhysicalMachine pm) {
            return new HardwareKey(pm.ramCapacityMiB(), pm.cpuCapacityCores(),
                    Double.doubleToLongBits(pm.clockRateGHz()));
        }
    }

    private record ResourceKey(long ramMiB, int cpuCores) {
        private static ResourceKey of(VirtualMachine vm) {
            return new ResourceKey(vm.ramRequiredMiB(), vm.cpuRequiredCores());
        }
    }

}
