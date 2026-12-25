package com.vmplacement.comparison;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PhysicalMachine;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.model.VirtualMachine;
import com.vmplacement.model.VmReplicaMapping;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Builds a feasible starting population without repairing fully random chromosomes.
 *
 * A deterministic group-aware First-Fit placement is constructed once. Additional
 * individuals are diversified by moving complete primary/replica groups atomically,
 * preserving capacity and strict hardware-superiority constraints after every move.
 */
public final class FeasiblePlacementInitializer {
    private FeasiblePlacementInitializer() {}

    public static List<PlacementSolution> createPopulation(Dataset dataset, int populationSize, long seed) {
        if (dataset == null) throw new IllegalArgumentException("Dataset is required");
        if (populationSize < 1) throw new IllegalArgumentException("Population size must be positive");

        PlacementSolution base;
        try {
            base = GreedyPlacementAlgorithms.solve(dataset, GreedyPlacementAlgorithms.Strategy.FIRST_FIT);
        } catch (IllegalStateException firstFitFailure) {
            try {
                base = GreedyPlacementAlgorithms.solve(dataset, GreedyPlacementAlgorithms.Strategy.NEXT_FIT);
            } catch (IllegalStateException nextFitFailure) {
                nextFitFailure.addSuppressed(firstFitFailure);
                throw new IllegalStateException(
                        "Could not construct a feasible seed placement with First-Fit or Next-Fit. "
                                + "This is a constructive-heuristic failure, not proof of dataset infeasibility.",
                        nextFitFailure);
            }
        }

        System.out.printf("Initializer: feasible baseline constructed for %d VMs on %d PMs.%n",
                dataset.numberOfVms(), dataset.numberOfPms());

        ConstraintValidator validator = new ConstraintValidator();
        if (!validator.isFeasible(dataset, base)) {
            throw new IllegalStateException("Constructive initializer returned an infeasible seed placement: "
                    + validator.validate(dataset, base));
        }

        List<PlacementSolution> population = new ArrayList<>(populationSize);
        population.add(base.copy());
        if (populationSize == 1) return List.copyOf(population);

        Random random = new Random(seed);
        int groupCount = dataset.replicaMappings().size();
        boolean[] primaryTypesWithStrongerHost = findEligiblePrimaryTypes(dataset);
        int movesPerIndividual = Math.max(1, Math.min(8, groupCount / Math.max(1, populationSize / 2)));

        for (int individual = 1; individual < populationSize; individual++) {
            PlacementSolution candidate = base.copy();
            PlacementState state = new PlacementState(dataset, candidate);
            int successfulMoves = 0;
            int attempts = Math.max(12, movesPerIndividual * 5);
            for (int attempt = 0; attempt < attempts && successfulMoves < movesPerIndividual; attempt++) {
                if (groupCount == 0) break;
                VmReplicaMapping mapping = dataset.replicaMappings().get(random.nextInt(groupCount));
                if (tryMoveGroup(dataset, candidate, mapping, state, random, primaryTypesWithStrongerHost)) successfulMoves++;
            }
            if (!validator.isFeasible(dataset, candidate)) {
                throw new IllegalStateException("Group diversification produced an infeasible initial individual.");
            }
            population.add(candidate);
            if (individual % 4 == 0 || individual == populationSize - 1) {
                System.out.printf("Initializer population: %d/%d individuals built.%n",
                        individual + 1, populationSize);
            }
        }
        System.out.printf("Initializer completed: population=%d.%n", population.size());
        return List.copyOf(population);
    }

    private static boolean tryMoveGroup(Dataset dataset, PlacementSolution solution,
                                        VmReplicaMapping mapping, PlacementState state, Random random,
                                        boolean[] primaryTypesWithStrongerHost) {
        int primaryId = mapping.primaryVmId();
        int[] groupIds = new int[mapping.replicaVmIds().size() + 1];
        groupIds[0] = primaryId;
        for (int i = 0; i < mapping.replicaVmIds().size(); i++) {
            groupIds[i + 1] = mapping.replicaVmIds().get(i);
        }
        int[] originalHosts = new int[groupIds.length];
        for (int i = 0; i < groupIds.length; i++) {
            originalHosts[i] = solution.getHost(groupIds[i]);
            state.unassign(dataset, groupIds[i], originalHosts[i]);
        }

        int[] primaryCandidates = shuffledPmIds(dataset.numberOfPms(), random);
        for (int primaryPm : primaryCandidates) {
            if (primaryPm == originalHosts[0] || !state.canAssign(dataset, primaryId, primaryPm)) continue;
            if (groupIds.length > 1
                    && !primaryTypesWithStrongerHost[dataset.pm(primaryPm).type()]) continue;
            state.assign(dataset, primaryId, primaryPm);
            int[] newHosts = new int[groupIds.length];
            newHosts[0] = primaryPm;
            if (placeReplicas(dataset, groupIds, 1, primaryPm, newHosts, state, random)) {
                for (int i = 0; i < groupIds.length; i++) solution.setHost(groupIds[i], newHosts[i]);
                return true;
            }
            state.unassign(dataset, primaryId, primaryPm);
        }

        for (int i = 0; i < groupIds.length; i++) {
            solution.setHost(groupIds[i], originalHosts[i]);
            state.assign(dataset, groupIds[i], originalHosts[i]);
        }
        return false;
    }

    private static boolean placeReplicas(Dataset dataset, int[] groupIds, int index, int primaryPm,
                                         int[] selectedHosts, PlacementState state, Random random) {
        if (index == groupIds.length) return true;
        int replicaId = groupIds[index];
        int[] candidates = shuffledPmIds(dataset.numberOfPms(), random);
        PhysicalMachine primary = dataset.pm(primaryPm);
        for (int candidatePm : candidates) {
            if (candidatePm == primaryPm
                    || !ConstraintValidator.hardwareStrictlyStronger(dataset.pm(candidatePm), primary)
                    || !state.canAssign(dataset, replicaId, candidatePm)) continue;
            boolean siblingCollision = false;
            for (int i = 1; i < index; i++) {
                if (selectedHosts[i] == candidatePm) {
                    siblingCollision = true;
                    break;
                }
            }
            if (siblingCollision) continue;

            state.assign(dataset, replicaId, candidatePm);
            selectedHosts[index] = candidatePm;
            if (placeReplicas(dataset, groupIds, index + 1, primaryPm,
                    selectedHosts, state, random)) return true;
            state.unassign(dataset, replicaId, candidatePm);
        }
        return false;
    }

    private static boolean[] findEligiblePrimaryTypes(Dataset dataset) {
        int maxType = dataset.physicalMachines().stream().mapToInt(PhysicalMachine::type).max().orElse(0);
        boolean[] eligible = new boolean[maxType + 1];
        boolean[] checked = new boolean[maxType + 1];
        for (PhysicalMachine primary : dataset.physicalMachines()) {
            int type = primary.type();
            if (checked[type]) continue;
            checked[type] = true;
            for (PhysicalMachine candidate : dataset.physicalMachines()) {
                if (ConstraintValidator.hardwareStrictlyStronger(candidate, primary)) {
                    eligible[type] = true;
                    break;
                }
            }
        }
        return eligible;
    }

    private static int[] shuffledPmIds(int count, Random random) {
        int[] ids = new int[count];
        for (int i = 0; i < count; i++) ids[i] = i;
        for (int i = count - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int tmp = ids[i];
            ids[i] = ids[j];
            ids[j] = tmp;
        }
        return ids;
    }

    private static final class PlacementState {
        private final long[] ramUsed;
        private final int[] cpuUsed;

        private PlacementState(Dataset dataset, PlacementSolution solution) {
            ramUsed = new long[dataset.numberOfPms()];
            cpuUsed = new int[dataset.numberOfPms()];
            for (int vmId = 0; vmId < solution.size(); vmId++) {
                int pmId = solution.getHost(vmId);
                assign(dataset, vmId, pmId);
            }
        }

        private boolean canAssign(Dataset dataset, int vmId, int pmId) {
            VirtualMachine vm = dataset.vm(vmId);
            PhysicalMachine pm = dataset.pm(pmId);
            return ramUsed[pmId] + vm.ramRequiredMiB() <= pm.ramCapacityMiB()
                    && cpuUsed[pmId] + vm.cpuRequiredCores() <= pm.cpuCapacityCores();
        }

        private void assign(Dataset dataset, int vmId, int pmId) {
            VirtualMachine vm = dataset.vm(vmId);
            ramUsed[pmId] += vm.ramRequiredMiB();
            cpuUsed[pmId] += vm.cpuRequiredCores();
        }

        private void unassign(Dataset dataset, int vmId, int pmId) {
            VirtualMachine vm = dataset.vm(vmId);
            ramUsed[pmId] -= vm.ramRequiredMiB();
            cpuUsed[pmId] -= vm.cpuRequiredCores();
        }
    }
}
