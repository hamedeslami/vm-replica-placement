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
    private final LongAdder invalidVmsFlagged = new LongAdder();
    private final LongAdder pmCandidatesExamined = new LongAdder();
    private final LongAdder profileBuilds = new LongAdder();

    private Dataset cachedDataset;
    private RepairContext cachedContext;

    public record RepairStatistics(
            long repairCalls,
            long failedRepairs,
            long invalidVmsFlagged,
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
                invalidVmsFlagged.sum(),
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
        invalidVmsFlagged.add(invalidVmIds.size());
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

        List<Integer> ordered = orderInvalidVmIds(dataset, invalidVmIds);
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

    private List<Integer> orderInvalidVmIds(Dataset dataset, Set<Integer> invalidVmIds) {
        Comparator<Integer> resourceOrder = Comparator
                .comparingInt((Integer id) -> dataset.vm(id).cpuRequiredCores()).reversed()
                .thenComparing(Comparator.comparingLong(
                        (Integer id) -> dataset.vm(id).ramRequiredMiB()).reversed())
                .thenComparingInt(Integer::intValue);

        List<VmReplicaMapping> groups = new ArrayList<>(dataset.replicaMappings());
        groups.sort(Comparator
                .comparingInt((VmReplicaMapping mapping) -> groupMaxCpu(dataset, mapping)).reversed()
                .thenComparing(Comparator.comparingLong(
                        (VmReplicaMapping mapping) -> groupMaxRam(dataset, mapping)).reversed())
                .thenComparingInt(VmReplicaMapping::primaryVmId));

        List<Integer> ordered = new ArrayList<>(invalidVmIds.size());
        Set<Integer> added = new HashSet<>();
        for (VmReplicaMapping mapping : groups) {
            int primaryId = mapping.primaryVmId();
            boolean affected = invalidVmIds.contains(primaryId)
                    || mapping.replicaVmIds().stream().anyMatch(invalidVmIds::contains);
            if (!affected) continue;

            if (invalidVmIds.contains(primaryId) && added.add(primaryId)) ordered.add(primaryId);
            mapping.replicaVmIds().stream()
                    .filter(invalidVmIds::contains)
                    .sorted(resourceOrder)
                    .filter(added::add)
                    .forEach(ordered::add);
        }

        invalidVmIds.stream()
                .filter(id -> !added.contains(id))
                .sorted(resourceOrder)
                .forEach(ordered::add);
        return ordered;
    }

    private static int groupMaxCpu(Dataset dataset, VmReplicaMapping mapping) {
        int maximum = dataset.vm(mapping.primaryVmId()).cpuRequiredCores();
        for (int replicaId : mapping.replicaVmIds()) {
            maximum = Math.max(maximum, dataset.vm(replicaId).cpuRequiredCores());
        }
        return maximum;
    }

    private static long groupMaxRam(Dataset dataset, VmReplicaMapping mapping) {
        long maximum = dataset.vm(mapping.primaryVmId()).ramRequiredMiB();
        for (int replicaId : mapping.replicaVmIds()) {
            maximum = Math.max(maximum, dataset.vm(replicaId).ramRequiredMiB());
        }
        return maximum;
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
            // If the primary itself is invalid (including capacity overload), its
            // existing replicas must be reinserted too: moving only the primary
            // could leave a replica on hardware that is no longer strictly stronger.
            boolean groupInvalid = invalid[primaryId] || primaryPm < 0 || primaryPm >= n;
            for (int replicaId : mapping.replicaVmIds()) {
                int replicaPm = solution.getHost(replicaId);
                if (invalid[replicaId] || replicaPm < 0 || replicaPm >= n || replicaPm == primaryPm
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
        // Repair is feasibility-only: enumerate every PM satisfying hard constraints.
        // Do not rank or discard candidates using distance, active-PM impact, or
        // hardware-capability preference. NSGA-III evaluates the complete repaired
        // chromosome against all objective functions afterwards.
        VirtualMachine vm = dataset.vm(vmId);
        OptionalInt primaryId = dataset.primaryOfReplica(vmId);
        int primaryHost = primaryId.isPresent() ? solution.getHost(primaryId.getAsInt()) : -1;

        // Dataset-only eligibility is cached as PM-id lists. Dynamic free capacity
        // is still checked against the current partial placement below.
        int[] staticCandidates = primaryHost >= 0
                ? context.replicaHostCandidates(
                        HardwareKey.of(dataset.pm(primaryHost)), ResourceKey.of(vm))
                : context.hostablePmCandidates(ResourceKey.of(vm));

        List<Integer> feasibleCandidates = new ArrayList<>(staticCandidates.length);
        pmCandidatesExamined.add(staticCandidates.length);
        for (int pmId : staticCandidates) {
            PhysicalMachine pm = dataset.pm(pmId);
            if (ramUsed[pmId] + vm.ramRequiredMiB() > pm.ramCapacityMiB()
                    || cpuUsed[pmId] + vm.cpuRequiredCores() > pm.cpuCapacityCores()) {
                continue;
            }
            if (primaryHost < 0 && !dataset.replicasOf(vmId).isEmpty()
                    && context.countReplicaHostOptions(dataset, vmId, pmId) == 0) {
                // A primary host is infeasible only when every replica has no
                // hardware/resource-compatible host under the hard constraints.
                continue;
            }
            feasibleCandidates.add(pmId);
        }

        if (feasibleCandidates.isEmpty()) return -1;

        // Deterministic pseudo-random choice over the FULL hard-feasible candidate
        // set. No distance, active-PM, or capability score is used.
        long seed = 0x9E3779B97F4A7C15L
                ^ (((long) Arrays.hashCode(solution.toArray())) << 32)
                ^ (long) vmId;
        return feasibleCandidates.get(new SplittableRandom(seed).nextInt(feasibleCandidates.size()));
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
        private final Map<ResourceKey, int[]> hostablePms = new HashMap<>();
        private final Map<ReplicaCandidateKey, int[]> replicaHostPms = new HashMap<>();

        private RepairContext(Dataset dataset) {
            Set<HardwareKey> hardwareProfiles = new HashSet<>();
            Set<ResourceKey> resourceProfiles = new HashSet<>();

            for (int pmId = 0; pmId < dataset.numberOfPms(); pmId++) {
                hardwareProfiles.add(HardwareKey.of(dataset.pm(pmId)));
            }
            for (int vmId = 0; vmId < dataset.numberOfVms(); vmId++) {
                resourceProfiles.add(ResourceKey.of(dataset.vm(vmId)));
            }

            // Cache every PM that can statically host each VM resource profile.
            // No objective value participates in this eligibility filter.
            for (ResourceKey resource : resourceProfiles) {
                int[] candidates = java.util.stream.IntStream.range(0, dataset.numberOfPms())
                        .filter(pmId -> canHost(dataset.pm(pmId), resource))
                        .toArray();
                hostablePms.put(resource, candidates);
            }

            // Cache every strictly stronger PM that can host each replica resource
            // profile for each distinct primary-host hardware profile.
            for (HardwareKey primaryHardware : hardwareProfiles) {
                for (ResourceKey replicaResource : resourceProfiles) {
                    int[] candidates = java.util.stream.IntStream.range(0, dataset.numberOfPms())
                            .filter(pmId -> {
                                PhysicalMachine pm = dataset.pm(pmId);
                                return isStrictlyStronger(pm, primaryHardware)
                                        && canHost(pm, replicaResource);
                            })
                            .toArray();
                    replicaHostPms.put(
                            new ReplicaCandidateKey(primaryHardware, replicaResource), candidates);
                }
            }
        }

        private int[] hostablePmCandidates(ResourceKey resource) {
            return hostablePms.getOrDefault(resource, new int[0]);
        }

        private int[] replicaHostCandidates(HardwareKey primaryHardware, ResourceKey replicaResource) {
            return replicaHostPms.getOrDefault(
                    new ReplicaCandidateKey(primaryHardware, replicaResource), new int[0]);
        }

        private int countReplicaHostOptions(Dataset dataset, int primaryVmId, int primaryPmId) {
            List<Integer> replicas = dataset.replicasOf(primaryVmId);
            if (replicas.isEmpty()) return 0;

            HardwareKey primaryHardware = HardwareKey.of(dataset.pm(primaryPmId));
            int minimumOptions = Integer.MAX_VALUE;
            for (int replicaId : replicas) {
                int options = replicaHostCandidates(
                        primaryHardware, ResourceKey.of(dataset.vm(replicaId))).length;
                if (options == 0) return 0;
                minimumOptions = Math.min(minimumOptions, options);
            }
            return minimumOptions == Integer.MAX_VALUE ? 0 : minimumOptions;
        }

        private static boolean canHost(PhysicalMachine pm, ResourceKey required) {
            return pm.ramCapacityMiB() >= required.ramMiB()
                    && pm.cpuCapacityCores() >= required.cpuCores();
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

    private record ReplicaCandidateKey(HardwareKey primaryHardware, ResourceKey replicaResource) {}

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
