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

    /**
     * Applies bounded PSO updates at primary/replica-group granularity.
     * Each donor group is adopted atomically only when all PM capacities and
     * strict replica-host hardware constraints remain satisfied.
     */
    static PlacementSolution applyGroupUpdates(Dataset dataset, PlacementSolution current,
                                                PlacementSolution personalBest, PlacementSolution leader,
                                                PlacementSolution exploratory, Random random, int maxUpdates) {
        if (current.size() != dataset.numberOfVms()
                || personalBest.size() != dataset.numberOfVms()
                || leader.size() != dataset.numberOfVms()
                || exploratory.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("All PSO placements must match the dataset VM count");
        }
        List<VmReplicaMapping> mappings = dataset.replicaMappings();
        if (mappings.isEmpty() || maxUpdates <= 0) return current.copy();

        PlacementSolution updated = current.copy();
        PlacementState state = new PlacementState(dataset, updated);
        int[] order = new int[mappings.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        int updates = Math.min(maxUpdates, order.length);
        for (int i = 0; i < updates; i++) {
            int selected = i + random.nextInt(order.length - i);
            int temporary = order[i];
            order[i] = order[selected];
            order[selected] = temporary;

            double draw = random.nextDouble();
            PlacementSolution donor = draw < 0.35 ? personalBest
                    : draw < 0.90 ? leader : exploratory;
            VmReplicaMapping mapping = mappings.get(order[i]);
            if (!tryAdoptGroup(dataset, updated, mapping, donor, state)) {
                // A failed attraction is skipped; never invoke a chromosome-wide repair.
                PlacementSolution alternate = donor == personalBest ? leader : personalBest;
                tryAdoptGroup(dataset, updated, mapping, alternate, state);
            }
        }
        return updated;
    }

    /**
     * MOEA/D variation at primary/replica-group granularity.
     * Crossover adopts complete groups from the second neighborhood parent;
     * mutation relocates a bounded number of complete groups. Every accepted
     * operation preserves capacity and strict hardware constraints, so a
     * chromosome-wide repair is not required.
     */
    static PlacementSolution createMoeadOffspring(Dataset dataset,
                                                   PlacementSolution parentA,
                                                   PlacementSolution parentB,
                                                   Random random,
                                                   int crossoverGroupCount,
                                                   int mutationGroupCount,
                                                   boolean[] primaryTypesWithStrongerHost) {
        if (parentA.size() != dataset.numberOfVms() || parentB.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("MOEA/D parents must match the dataset VM count");
        }
        if (crossoverGroupCount < 0 || mutationGroupCount < 0) {
            throw new IllegalArgumentException("Group variation counts must not be negative");
        }

        PlacementSolution child = parentA.copy();
        List<VmReplicaMapping> mappings = dataset.replicaMappings();
        if (mappings.isEmpty()) return child;

        PlacementState state = new PlacementState(dataset, child);
        int[] order = new int[mappings.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        for (int i = order.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int temporary = order[i];
            order[i] = order[j];
            order[j] = temporary;
        }

        int crossoverCount = Math.min(crossoverGroupCount, order.length);
        for (int i = 0; i < crossoverCount; i++) {
            tryAdoptGroup(dataset, child, mappings.get(order[i]), parentB, state);
        }

        int mutationCount = Math.min(mutationGroupCount, order.length - crossoverCount);
        for (int i = 0; i < mutationCount; i++) {
            tryMoveGroup(dataset, child, mappings.get(order[crossoverCount + i]),
                    state, random, primaryTypesWithStrongerHost);
        }
        return child;
    }

    /**
     * Constructs an ant by recombining complete primary/replica groups from the
     * current colony. Donor selection is pheromone-guided; a group is adopted
     * atomically only if all capacity and strict hardware constraints remain valid.
     */
    static PlacementSolution createAntOffspring(Dataset dataset,
                                                 PlacementSolution base,
                                                 List<PlacementSolution> colony,
                                                 double[][] pheromone,
                                                 int[] selectedDonors,
                                                 Random random) {
        if (base.size() != dataset.numberOfVms() || colony == null || colony.isEmpty()
                || pheromone.length != dataset.replicaMappings().size()
                || selectedDonors.length != dataset.replicaMappings().size()) {
            throw new IllegalArgumentException("Invalid ant-construction inputs");
        }
        for (double[] row : pheromone) {
            if (row.length != colony.size()) {
                throw new IllegalArgumentException("Pheromone columns must match colony size");
            }
        }

        PlacementSolution ant = base.copy();
        PlacementState state = new PlacementState(dataset, ant);
        List<VmReplicaMapping> mappings = dataset.replicaMappings();
        for (int group = 0; group < mappings.size(); group++) {
            int donorIndex = rouletteWheel(pheromone[group], random);
            selectedDonors[group] = donorIndex;
            if (donorIndex != -1) {
                tryAdoptGroup(dataset, ant, mappings.get(group), colony.get(donorIndex), state);
            }
        }

        // A small local-search component prevents the colony from collapsing
        // into copies of the same donor combination while preserving feasibility.
        int mutationCount = Math.min(3, Math.max(1, mappings.size() / 250));
        boolean[] eligiblePrimaryTypes = findEligiblePrimaryTypes(dataset);
        int[] mutationOrder = shuffledPmIds(mappings.size(), random);
        for (int i = 0; i < mutationCount && i < mutationOrder.length; i++) {
            tryMoveGroup(dataset, ant, mappings.get(mutationOrder[i]), state,
                    random, eligiblePrimaryTypes);
        }
        return ant;
    }

    private static int rouletteWheel(double[] weights, Random random) {
        double total = 0.0;
        for (double weight : weights) {
            if (!Double.isFinite(weight) || weight < 0.0) {
                throw new IllegalArgumentException("Pheromone values must be finite and non-negative");
            }
            total += weight;
        }
        if (total <= 0.0) return random.nextInt(weights.length);
        double draw = random.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            draw -= weights[i];
            if (draw <= 0.0) return i;
        }
        return weights.length - 1;
    }

    private static boolean tryAdoptGroup(Dataset dataset, PlacementSolution target,
                                         VmReplicaMapping mapping, PlacementSolution donor,
                                         PlacementState state) {
        int groupSize = mapping.replicaVmIds().size() + 1;
        int[] ids = new int[groupSize];
        int[] oldHosts = new int[groupSize];
        int[] newHosts = new int[groupSize];
        ids[0] = mapping.primaryVmId();
        for (int i = 0; i < mapping.replicaVmIds().size(); i++) {
            ids[i + 1] = mapping.replicaVmIds().get(i);
        }
        boolean changed = false;
        for (int i = 0; i < groupSize; i++) {
            oldHosts[i] = target.getHost(ids[i]);
            newHosts[i] = donor.getHost(ids[i]);
            if (oldHosts[i] != newHosts[i]) changed = true;
        }
        if (!changed) return false;

        for (int i = 0; i < groupSize; i++) state.unassign(dataset, ids[i], oldHosts[i]);

        int assigned = 0;
        boolean feasible = true;
        boolean[] usedHosts = new boolean[dataset.numberOfPms()];
        for (int i = 0; i < groupSize; i++) {
            int pmId = newHosts[i];
            if (pmId < 0 || pmId >= dataset.numberOfPms() || usedHosts[pmId]
                    || !state.canAssign(dataset, ids[i], pmId)) {
                feasible = false;
                break;
            }
            if (i > 0) {
                int primaryPm = newHosts[0];
                if (pmId == primaryPm || !ConstraintValidator.hardwareStrictlyStronger(
                        dataset.pm(pmId), dataset.pm(primaryPm))) {
                    feasible = false;
                    break;
                }
            }
            state.assign(dataset, ids[i], pmId);
            usedHosts[pmId] = true;
            assigned++;
        }

        if (feasible) {
            for (int i = 0; i < groupSize; i++) target.setHost(ids[i], newHosts[i]);
            return true;
        }

        for (int i = 0; i < assigned; i++) state.unassign(dataset, ids[i], newHosts[i]);
        for (int i = 0; i < groupSize; i++) state.assign(dataset, ids[i], oldHosts[i]);
        return false;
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

    static boolean[] findEligiblePrimaryTypes(Dataset dataset) {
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
