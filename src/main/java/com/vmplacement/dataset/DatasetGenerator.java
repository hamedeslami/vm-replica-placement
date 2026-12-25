package com.vmplacement.dataset;

import com.vmplacement.model.*;

import java.util.*;

/**
 * Heterogeneous profiles and percentages are based on Table 5 of the paper.
 * maxDistance is deliberately an explicit input because the paper does not
 * state the random distance range/distribution in the inspected description.
 */
public final class DatasetGenerator {
    private DatasetGenerator() {}

    private static final long GIB = 1024L;
    private static final long TIB = 1024L * 1024L;

    private record PmProfile(long ramMiB, int cores, double clockGHz, int percentage) {}
    private record VmProfile(long ramMiB, int cores, int percentage) {}

    private static final List<PmProfile> PM_PROFILES = List.of(
            new PmProfile(768 * GIB, 28, 2.50, 30),
            new PmProfile(2 * TIB, 32, 2.00, 15),
            new PmProfile(1 * TIB, 48, 4.50, 10),
            new PmProfile(1 * TIB, 24, 3.10, 25),
            new PmProfile(2 * TIB, 96, 3.60, 20)
    );

    private static final List<VmProfile> VM_PROFILES = List.of(
            new VmProfile(64 * GIB, 2, 25),
            new VmProfile(128 * GIB, 4, 25),
            new VmProfile(256 * GIB, 30, 20),
            new VmProfile(512 * GIB, 8, 25),
            new VmProfile(976 * GIB, 46, 5)
    );

    public record Config(
            int numberOfPrimaryVms,
            int numberOfPms,
            double replicaRatio,
            double maxDistance,
            long seed
    ) {
        public Config {
            if (numberOfPrimaryVms <= 0) throw new IllegalArgumentException("M must be > 0");
            if (numberOfPms <= 0) throw new IllegalArgumentException("N must be > 0");
            if (replicaRatio < 0 || replicaRatio > 2) {
                throw new IllegalArgumentException("Replica ratio must be between 0 and 2");
            }
            if (maxDistance <= 0 || !Double.isFinite(maxDistance)) {
                throw new IllegalArgumentException("maxDistance must be finite and > 0");
            }
        }
    }

    public static Dataset generate(Config config) {
        Random random = new Random(config.seed());
        int m = config.numberOfPrimaryVms();
        int r = (int) Math.round(m * config.replicaRatio());
        if (r > 2 * m) {
            throw new IllegalArgumentException("At most two replicas per primary are supported");
        }

        List<PhysicalMachine> pms = generatePms(config.numberOfPms(), random);
        List<VirtualMachine> vms = generateVms(m + r, random);
        List<VmReplicaMapping> mappings = generateReplicaMappings(m, r, random, pms, vms);
        validateStrictHardwareGroupCandidates(pms, vms, mappings);
        double[][] distances = generateDistances(config.numberOfPms(), config.maxDistance(), random);

        return new Dataset(pms, vms, mappings, distances);
    }


    /**
     * Rejects datasets where a primary/replica group has no possible host pair
     * under the strict hardware-superiority rule. This is a local feasibility preflight, not a proof that
     * the complete multi-VM placement fits aggregate PM capacities.
     */
    private static void validateStrictHardwareGroupCandidates(
            List<PhysicalMachine> pms,
            List<VirtualMachine> vms,
            List<VmReplicaMapping> mappings
    ) {
        for (VmReplicaMapping mapping : mappings) {
            VirtualMachine primaryVm = vms.get(mapping.primaryVmId());
            boolean groupHasCandidatePair = false;
            for (PhysicalMachine primaryPm : pms) {
                if (!canHost(primaryPm, primaryVm)) continue;
                boolean allReplicasHaveCandidate = true;
                for (int replicaId : mapping.replicaVmIds()) {
                    VirtualMachine replicaVm = vms.get(replicaId);
                    boolean replicaCandidateFound = false;
                    for (PhysicalMachine replicaPm : pms) {
                        if (replicaPm.id() == primaryPm.id()) continue;
                        if (strictlyStronger(replicaPm, primaryPm) && canHost(replicaPm, replicaVm)) {
                            replicaCandidateFound = true;
                            break;
                        }
                    }
                    if (!replicaCandidateFound) {
                        allReplicasHaveCandidate = false;
                        break;
                    }
                }
                if (allReplicasHaveCandidate) {
                    groupHasCandidatePair = true;
                    break;
                }
            }
            if (!groupHasCandidatePair) {
                throw new IllegalArgumentException(
                        "Generated dataset is infeasible under strict replica hardware superiority: primary VM "
                                + mapping.primaryVmId() + " has no feasible primary/replica PM combination. "
                                + "Increase the number of PMs or adjust the replica ratio.");
            }
        }
    }

    private static boolean canHost(PhysicalMachine pm, VirtualMachine vm) {
        return pm.ramCapacityMiB() >= vm.ramRequiredMiB()
                && pm.cpuCapacityCores() >= vm.cpuRequiredCores();
    }

    private static boolean strictlyStronger(PhysicalMachine candidate, PhysicalMachine required) {
        return candidate.ramCapacityMiB() >= required.ramCapacityMiB()
                && candidate.cpuCapacityCores() >= required.cpuCapacityCores()
                && candidate.clockRateGHz() + 1e-9 >= required.clockRateGHz()
                && (candidate.ramCapacityMiB() > required.ramCapacityMiB()
                || candidate.cpuCapacityCores() > required.cpuCapacityCores()
                || candidate.clockRateGHz() > required.clockRateGHz() + 1e-9);
    }

    private static List<PhysicalMachine> generatePms(int count, Random random) {
        int[] counts = allocateCounts(count, PM_PROFILES.stream().map(PmProfile::percentage).toList());
        List<PhysicalMachine> result = new ArrayList<>(count);
        int id = 0;
        for (int type = 0; type < PM_PROFILES.size(); type++) {
            PmProfile p = PM_PROFILES.get(type);
            for (int i = 0; i < counts[type]; i++) {
                result.add(new PhysicalMachine(id++, p.ramMiB(), p.cores(), p.clockGHz(), type + 1));
            }
        }
        Collections.shuffle(result, random);
        return reindexPms(result);
    }

    private static List<PhysicalMachine> reindexPms(List<PhysicalMachine> source) {
        List<PhysicalMachine> result = new ArrayList<>(source.size());
        for (int i = 0; i < source.size(); i++) {
            PhysicalMachine p = source.get(i);
            result.add(new PhysicalMachine(i, p.ramCapacityMiB(), p.cpuCapacityCores(), p.clockRateGHz(), p.type()));
        }
        return result;
    }

    private static List<VirtualMachine> generateVms(int count, Random random) {
        int[] counts = allocateCounts(count, VM_PROFILES.stream().map(VmProfile::percentage).toList());
        List<VirtualMachine> result = new ArrayList<>(count);
        int id = 0;
        for (int type = 0; type < VM_PROFILES.size(); type++) {
            VmProfile p = VM_PROFILES.get(type);
            for (int i = 0; i < counts[type]; i++) {
                result.add(new VirtualMachine(id++, p.ramMiB(), p.cores(), type + 1));
            }
        }
        Collections.shuffle(result, random);
        List<VirtualMachine> reindexed = new ArrayList<>(count);
        for (int i = 0; i < result.size(); i++) {
            VirtualMachine vm = result.get(i);
            reindexed.add(new VirtualMachine(i, vm.ramRequiredMiB(), vm.cpuRequiredCores(), vm.type()));
        }
        return reindexed;
    }

    private static List<VmReplicaMapping> generateReplicaMappings(int m, int r, Random random,
                                                                   List<PhysicalMachine> pms,
                                                                   List<VirtualMachine> vms) {
        List<Integer> primaryIds = new ArrayList<>(m);
        for (int i = 0; i < m; i++) {
            if (hasStrictlyStrongerHostOption(pms, vms.get(i))) primaryIds.add(i);
        }
        if (r > primaryIds.size() * 2) {
            throw new IllegalArgumentException("Replica ratio requires more eligible primary VMs than the generated PM profiles can support under strict hardware superiority.");
        }
        Collections.shuffle(primaryIds, random);

        List<List<Integer>> replicaIdsByPrimary = new ArrayList<>(m);
        for (int i = 0; i < m; i++) replicaIdsByPrimary.add(new ArrayList<>());

        for (int replicaIndex = 0; replicaIndex < r; replicaIndex++) {
            List<Integer> eligible = new ArrayList<>();
            for (int primaryId : primaryIds) {
                if (replicaIdsByPrimary.get(primaryId).size() < 2) eligible.add(primaryId);
            }
            if (eligible.isEmpty()) throw new IllegalStateException("No primary can accept another replica");
            int selectedPrimary = eligible.get(random.nextInt(eligible.size()));
            replicaIdsByPrimary.get(selectedPrimary).add(m + replicaIndex);
        }

        List<VmReplicaMapping> mappings = new ArrayList<>();
        for (int primaryId = 0; primaryId < m; primaryId++) {
            List<Integer> replicas = replicaIdsByPrimary.get(primaryId);
            if (!replicas.isEmpty()) mappings.add(new VmReplicaMapping(primaryId, replicas));
        }
        return mappings;
    }

    private static boolean hasStrictlyStrongerHostOption(List<PhysicalMachine> pms, VirtualMachine primaryVm) {
        for (PhysicalMachine primaryHost : pms) {
            if (!canHost(primaryHost, primaryVm)) continue;
            for (PhysicalMachine replicaHost : pms) {
                if (replicaHost.id() != primaryHost.id() && strictlyStronger(replicaHost, primaryHost)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double[][] generateDistances(int n, double maxDistance, Random random) {
        double[][] distances = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                double value = 1 + random.nextDouble() * (maxDistance - 1);
                distances[i][j] = value;
                distances[j][i] = value;
            }
        }
        return distances;
    }

    private static int[] allocateCounts(int total, List<Integer> percentages) {
        int[] counts = new int[percentages.size()];
        double[] remainders = new double[percentages.size()];
        int allocated = 0;

        for (int i = 0; i < percentages.size(); i++) {
            double exact = total * percentages.get(i) / 100.0;
            counts[i] = (int) Math.floor(exact);
            remainders[i] = exact - counts[i];
            allocated += counts[i];
        }

        while (allocated < total) {
            int best = 0;
            for (int i = 1; i < remainders.length; i++) {
                if (remainders[i] > remainders[best]) best = i;
            }
            counts[best]++;
            remainders[best] = -1;
            allocated++;
        }
        return counts;
    }
}
