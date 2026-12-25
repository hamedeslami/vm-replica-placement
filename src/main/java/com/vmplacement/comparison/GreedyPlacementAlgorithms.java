package com.vmplacement.comparison;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PhysicalMachine;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.model.VirtualMachine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Deterministic constructive baselines for Scenario 1.
 *
 * All three strategies share the same constrained-first VM-group order and a
 * bounded backtracking mechanism. Their PM selection rules remain distinct:
 * First-Fit (ascending PM id), Next-Fit (cyclic scan), and Best-Fit (least
 * normalized residual RAM+CPU capacity).
 */
public final class GreedyPlacementAlgorithms {
    private static final long DEFAULT_SEARCH_BUDGET = 1_000_000L;

    private GreedyPlacementAlgorithms() {}

    public enum Strategy { FIRST_FIT, NEXT_FIT, BEST_FIT }

    public static PlacementSolution solve(Dataset dataset, Strategy strategy) {
        if (dataset == null || strategy == null) {
            throw new IllegalArgumentException("Dataset and strategy are required");
        }
        int pmCount = dataset.numberOfPms();
        int[] hosts = new int[dataset.numberOfVms()];
        Arrays.fill(hosts, -1);
        State state = new State(hosts, new long[pmCount], new int[pmCount]);

        List<Integer> primaryOrder = new ArrayList<>();
        for (int id = 0; id < dataset.numberOfPrimaryVms(); id++) primaryOrder.add(id);
        primaryOrder.sort(Comparator
                .comparingInt((Integer id) -> dataset.replicasOf(id).size()).reversed()
                .thenComparing(Comparator.comparingLong((Integer id) -> dataset.vm(id).ramRequiredMiB()).reversed())
                .thenComparing(Comparator.comparingInt((Integer id) -> dataset.vm(id).cpuRequiredCores()).reversed())
                .thenComparingInt(Integer::intValue));

        Search search = new Search(DEFAULT_SEARCH_BUDGET);
        boolean placed = placeGroups(dataset, strategy, primaryOrder, 0, 0, state, search);
        if (!placed) {
            throw new IllegalStateException(strategy + " could not find a feasible placement under Scenario 1. "
                    + "Search nodes=" + search.nodes + ", budget=" + search.budget
                    + ". Dataset may be infeasible or require a larger search budget.");
        }

        PlacementSolution solution = new PlacementSolution(hosts);
        ConstraintValidator validator = new ConstraintValidator();
        if (!validator.isFeasible(dataset, solution)) {
            throw new IllegalStateException(strategy + " produced an infeasible Scenario 1 placement: "
                    + validator.validate(dataset, solution));
        }
        return solution;
    }

    /**
     * Iterative group placement. Each primary and its replicas are treated as an
     * atomic group, but the algorithm does not recursively revisit earlier
     * primary groups. This keeps the greedy baselines bounded in stack usage at
     * paper scale; only the usually small replica list uses local backtracking.
     */
    private static boolean placeGroups(Dataset dataset, Strategy strategy, List<Integer> order,
                                       int groupIndex, int nextFitCursor, State state, Search search) {
        int cursor = nextFitCursor;

        for (int i = groupIndex; i < order.size(); i++) {
            if (++search.nodes > search.budget) return false;

            int primaryId = order.get(i);
            boolean groupPlaced = false;

            for (int primaryPm : orderedCandidates(dataset, primaryId, strategy, cursor, state)) {
                if (!hasCapacity(dataset, primaryId, primaryPm, state)) continue;

                assign(dataset, primaryId, primaryPm, state);

                int replicaCursor = strategy == Strategy.NEXT_FIT
                        ? (primaryPm + 1) % dataset.numberOfPms() : 0;
                int[] lastReplicaPm = {-1};
                boolean replicasPlaced = placeReplicas(dataset, strategy,
                        dataset.replicasOf(primaryId), 0, primaryPm, replicaCursor,
                        state, lastReplicaPm, search);

                if (replicasPlaced) {
                    if (strategy == Strategy.NEXT_FIT) {
                        int lastPm = lastReplicaPm[0] >= 0 ? lastReplicaPm[0] : primaryPm;
                        cursor = (lastPm + 1) % dataset.numberOfPms();
                    }
                    groupPlaced = true;
                    break;
                }

                // placeReplicas rolls back its own partial assignments.
                unassign(dataset, primaryId, primaryPm, state);
                if (search.nodes > search.budget) return false;
            }

            // A constructive greedy baseline may fail on a fragmented dataset.
            // It must report that honestly rather than performing exponential
            // cross-group search that makes large experiments impractical.
            if (!groupPlaced) return false;
        }
        return true;
    }

    private static boolean placeReplicas(Dataset dataset, Strategy strategy, List<Integer> replicas,
                                         int index, int primaryPm, int cursor, State state,
                                         int[] lastReplicaPm, Search search) {
        if (index == replicas.size()) return true;
        if (++search.nodes > search.budget) return false;

        int replicaId = replicas.get(index);
        for (int candidatePm : orderedCandidates(dataset, replicaId, strategy, cursor, state)) {
            if (candidatePm == primaryPm || !ConstraintValidator.hardwareAtLeast(
                    dataset.pm(candidatePm), dataset.pm(primaryPm))) continue;
            if (!hasCapacity(dataset, replicaId, candidatePm, state)) continue;
            assign(dataset, replicaId, candidatePm, state);
            int previousLast = lastReplicaPm[0];
            lastReplicaPm[0] = candidatePm;
            int nextCursor = strategy == Strategy.NEXT_FIT
                    ? (candidatePm + 1) % dataset.numberOfPms() : cursor;
            if (placeReplicas(dataset, strategy, replicas, index + 1, primaryPm,
                    nextCursor, state, lastReplicaPm, search)) return true;
            lastReplicaPm[0] = previousLast;
            unassign(dataset, replicaId, candidatePm, state);
            if (search.nodes > search.budget) return false;
        }
        return false;
    }

    private static List<Integer> orderedCandidates(Dataset dataset, int vmId, Strategy strategy,
                                                    int cursor, State state) {
        int pmCount = dataset.numberOfPms();
        int start = strategy == Strategy.NEXT_FIT ? Math.floorMod(cursor, pmCount) : 0;
        List<Integer> candidates = new ArrayList<>(pmCount);
        for (int offset = 0; offset < pmCount; offset++) candidates.add((start + offset) % pmCount);
        if (strategy == Strategy.BEST_FIT) {
            candidates.sort(Comparator
                    .comparingDouble((Integer pmId) -> residualCapacityScore(dataset, vmId, pmId, state))
                    .thenComparingInt(Integer::intValue));
        }
        return candidates;
    }

    private static double residualCapacityScore(Dataset dataset, int vmId, int pmId, State state) {
        if (!hasCapacity(dataset, vmId, pmId, state)) return Double.POSITIVE_INFINITY;
        PhysicalMachine pm = dataset.pm(pmId);
        VirtualMachine vm = dataset.vm(vmId);
        double ramRemaining = (pm.ramCapacityMiB() - state.ramUsed[pmId] - vm.ramRequiredMiB())
                / (double) pm.ramCapacityMiB();
        double cpuRemaining = (pm.cpuCapacityCores() - state.cpuUsed[pmId] - vm.cpuRequiredCores())
                / (double) pm.cpuCapacityCores();
        return ramRemaining + cpuRemaining;
    }

    private static boolean hasCapacity(Dataset dataset, int vmId, int pmId, State state) {
        VirtualMachine vm = dataset.vm(vmId);
        PhysicalMachine pm = dataset.pm(pmId);
        return state.ramUsed[pmId] + vm.ramRequiredMiB() <= pm.ramCapacityMiB()
                && state.cpuUsed[pmId] + vm.cpuRequiredCores() <= pm.cpuCapacityCores();
    }

    private static void assign(Dataset dataset, int vmId, int pmId, State state) {
        VirtualMachine vm = dataset.vm(vmId);
        state.hosts[vmId] = pmId;
        state.ramUsed[pmId] += vm.ramRequiredMiB();
        state.cpuUsed[pmId] += vm.cpuRequiredCores();
    }

    private static void unassign(Dataset dataset, int vmId, int pmId, State state) {
        VirtualMachine vm = dataset.vm(vmId);
        state.hosts[vmId] = -1;
        state.ramUsed[pmId] -= vm.ramRequiredMiB();
        state.cpuUsed[pmId] -= vm.cpuRequiredCores();
    }

    private static final class State {
        private final int[] hosts;
        private final long[] ramUsed;
        private final int[] cpuUsed;
        private State(int[] hosts, long[] ramUsed, int[] cpuUsed) {
            this.hosts = hosts;
            this.ramUsed = ramUsed;
            this.cpuUsed = cpuUsed;
        }
    }

    private static final class Search {
        private final long budget;
        private long nodes;
        private Search(long budget) { this.budget = budget; }
    }
}
