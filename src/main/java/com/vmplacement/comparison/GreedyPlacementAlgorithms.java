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
 * The search is an iterative depth-first backtracking traversal over VM
 * assignments. It uses explicit per-depth frames, so neither the number of
 * primary groups nor the number of replicas consumes JVM call-stack space.
 * Search state is changed and undone in-place; full placement/capacity arrays
 * are never cloned for backtracking.
 */
public final class GreedyPlacementAlgorithms {
    private static final long DEFAULT_SEARCH_BUDGET = 1_000_000L;

    private GreedyPlacementAlgorithms() {}

    public enum Strategy { FIRST_FIT, NEXT_FIT, BEST_FIT }

    public static PlacementSolution solve(Dataset dataset, Strategy strategy) {
        if (dataset == null || strategy == null) {
            throw new IllegalArgumentException("Dataset and strategy are required");
        }

        int vmCount = dataset.numberOfVms();
        int pmCount = dataset.numberOfPms();
        int primaryCount = dataset.numberOfPrimaryVms();

        int[] hosts = new int[vmCount];
        Arrays.fill(hosts, -1);
        State state = new State(hosts, new long[pmCount], new int[pmCount]);

        List<Integer> primaryOrder = new ArrayList<>(primaryCount);
        for (int id = 0; id < primaryCount; id++) primaryOrder.add(id);
        primaryOrder.sort(Comparator
                .comparingInt((Integer id) -> dataset.replicasOf(id).size()).reversed()
                .thenComparing(Comparator.comparingLong(
                        (Integer id) -> dataset.vm(id).ramRequiredMiB()).reversed())
                .thenComparing(Comparator.comparingInt(
                        (Integer id) -> dataset.vm(id).cpuRequiredCores()).reversed())
                .thenComparingInt(Integer::intValue));

        int[] vmOrder = new int[vmCount];
        int[] primaryOfVm = new int[vmCount];
        int offset = 0;
        for (int primaryId : primaryOrder) {
            vmOrder[offset] = primaryId;
            primaryOfVm[offset++] = primaryId;
            for (int replicaId : dataset.replicasOf(primaryId)) {
                vmOrder[offset] = replicaId;
                primaryOfVm[offset++] = primaryId;
            }
        }
        if (offset != vmCount) {
            throw new IllegalStateException("Primary/replica groups do not cover the dataset VM set: "
                    + offset + " of " + vmCount);
        }

        Search search = new Search(DEFAULT_SEARCH_BUDGET);
        boolean placed = placeAllVmsIteratively(dataset, strategy, vmOrder, primaryOfVm, state, search);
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
     * Iterative DFS over the ordered primary/replica variables.
     *
     * Each depth owns its candidate cursor. On a dead end, the previous
     * assignment is undone and that depth resumes at its next candidate.
     * Descendant frames are reinitialized after every backtrack.
     */
    private static boolean placeAllVmsIteratively(Dataset dataset, Strategy strategy,
                                                   int[] vmOrder, int[] primaryOfVm,
                                                   State state, Search search) {
        int depthCount = vmOrder.length;
        int pmCount = dataset.numberOfPms();

        int[][] candidatesByDepth = new int[depthCount][];
        int[] nextCandidate = new int[depthCount];
        int[] nextFitCursor = new int[depthCount];
        boolean[] initialized = new boolean[depthCount];

        int depth = 0;
        while (depth >= 0) {
            if (depth == depthCount) return true;

            int vmId = vmOrder[depth];
            if (!initialized[depth]) {
                if (++search.nodes > search.budget) return false;
                candidatesByDepth[depth] = orderedCandidates(dataset, vmId, strategy,
                        nextFitCursor[depth], state);
                nextCandidate[depth] = 0;
                initialized[depth] = true;
            }

            boolean assigned = false;
            int[] candidates = candidatesByDepth[depth];
            while (nextCandidate[depth] < candidates.length) {
                int candidatePm = candidates[nextCandidate[depth]++];
                if (!isEligibleHost(dataset, vmId, primaryOfVm[depth], candidatePm, state)) continue;
                if (!hasCapacity(dataset, vmId, candidatePm, state)) continue;

                assign(dataset, vmId, candidatePm, state);
                int nextDepth = depth + 1;
                if (nextDepth < depthCount) {
                    nextFitCursor[nextDepth] = strategy == Strategy.NEXT_FIT
                            ? (candidatePm + 1) % pmCount : nextFitCursor[depth];
                    initialized[nextDepth] = false;
                    candidatesByDepth[nextDepth] = null;
                }
                depth = nextDepth;
                assigned = true;
                break;
            }

            if (assigned) continue;

            initialized[depth] = false;
            candidatesByDepth[depth] = null;
            if (depth == 0) return false;

            depth--;
            int previousVmId = vmOrder[depth];
            int previousPmId = state.hosts[previousVmId];
            if (previousPmId < 0) {
                throw new IllegalStateException("Backtracking reached an unassigned VM at depth " + depth);
            }
            unassign(dataset, previousVmId, previousPmId, state);
            // Keep the parent frame initialized with its advanced candidate index.
        }
        return false;
    }

    private static boolean isEligibleHost(Dataset dataset, int vmId, int primaryId,
                                          int candidatePm, State state) {
        if (vmId == primaryId) return true;

        int primaryPm = state.hosts[primaryId];
        if (primaryPm < 0 || candidatePm == primaryPm) return false;
        if (!ConstraintValidator.hardwareAtLeast(dataset.pm(candidatePm), dataset.pm(primaryPm))) {
            return false;
        }

        // Replicas belonging to the same primary must occupy distinct PMs.
        for (int siblingReplicaId : dataset.replicasOf(primaryId)) {
            if (siblingReplicaId != vmId && state.hosts[siblingReplicaId] == candidatePm) return false;
        }
        return true;
    }

    private static int[] orderedCandidates(Dataset dataset, int vmId, Strategy strategy,
                                           int cursor, State state) {
        int pmCount = dataset.numberOfPms();
        int start = strategy == Strategy.NEXT_FIT ? Math.floorMod(cursor, pmCount) : 0;
        Integer[] boxed = new Integer[pmCount];
        for (int offset = 0; offset < pmCount; offset++) boxed[offset] = (start + offset) % pmCount;

        if (strategy == Strategy.BEST_FIT) {
            Arrays.sort(boxed, Comparator
                    .comparingDouble((Integer pmId) -> residualCapacityScore(dataset, vmId, pmId, state))
                    .thenComparingInt(Integer::intValue));
        }

        int[] result = new int[pmCount];
        for (int i = 0; i < pmCount; i++) result[i] = boxed[i];
        return result;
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
