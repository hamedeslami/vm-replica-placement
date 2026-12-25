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
 * Group-aware constructive baselines for the strict replica hardware rule.
 *
 * A primary and all of its replicas are placed as one atomic group because
 * replica eligibility depends on the primary's host. The algorithm never
 * backtracks across already committed groups. It may try alternate hosts
 * within the current group, then either commits the whole group or reports
 * that this heuristic could not construct a complete placement.
 */
public final class GreedyPlacementAlgorithms {
    private GreedyPlacementAlgorithms() {}

    public enum Strategy { FIRST_FIT, NEXT_FIT, BEST_FIT }

    public static PlacementSolution solve(Dataset dataset, Strategy strategy) {
        if (dataset == null || strategy == null) {
            throw new IllegalArgumentException("Dataset and strategy are required");
        }

        int vmCount = dataset.numberOfVms();
        int pmCount = dataset.numberOfPms();
        int[] hosts = new int[vmCount];
        Arrays.fill(hosts, -1);
        State state = new State(hosts, new long[pmCount], new int[pmCount]);

        List<Integer> primaryOrder = new ArrayList<>(dataset.numberOfPrimaryVms());
        for (int id = 0; id < dataset.numberOfPrimaryVms(); id++) primaryOrder.add(id);
        primaryOrder.sort(Comparator
                .comparingInt((Integer id) -> dataset.replicasOf(id).size()).reversed()
                .thenComparing(Comparator.comparingLong(
                        (Integer id) -> dataset.vm(id).ramRequiredMiB()).reversed())
                .thenComparing(Comparator.comparingInt(
                        (Integer id) -> dataset.vm(id).cpuRequiredCores()).reversed())
                .thenComparingInt(Integer::intValue));

        int nextFitCursor = 0;
        int processedGroups = 0;
        for (int primaryId : primaryOrder) {
            List<Integer> replicas = dataset.replicasOf(primaryId);
            int[] groupVmIds = new int[replicas.size() + 1];
            groupVmIds[0] = primaryId;
            for (int i = 0; i < replicas.size(); i++) groupVmIds[i + 1] = replicas.get(i);

            boolean committed = false;
            int[] groupHosts = new int[groupVmIds.length];
            for (int primaryPm : orderedCandidates(dataset, primaryId, strategy, nextFitCursor, state)) {
                if (!hasCapacity(dataset, primaryId, primaryPm, state)) continue;

                assign(dataset, primaryId, primaryPm, state);
                groupHosts[0] = primaryPm;
                if (placeReplicas(dataset, strategy, groupVmIds, 1, primaryPm,
                        strategy == Strategy.NEXT_FIT ? (primaryPm + 1) % pmCount : nextFitCursor,
                        state, groupHosts)) {
                    committed = true;
                    break;
                }

                // Atomic rollback: no VM from this group remains assigned.
                for (int i = 0; i < groupVmIds.length; i++) {
                    int assignedPm = state.hosts[groupVmIds[i]];
                    if (assignedPm >= 0) unassign(dataset, groupVmIds[i], assignedPm, state);
                }
            }

            if (!committed) {
                throw new IllegalStateException(strategy
                        + " constructive heuristic could not place primary group " + primaryId
                        + " under the strict replica hardware rule. This is a heuristic failure, not proof that the dataset is infeasible.");
            }

            int lastHost = groupHosts[groupHosts.length - 1];
            if (strategy == Strategy.NEXT_FIT) nextFitCursor = (lastHost + 1) % pmCount;
            processedGroups++;
            if (processedGroups % 500 == 0 || processedGroups == primaryOrder.size()) {
                System.out.printf("%s progress: %d/%d primary groups%n",
                        strategy, processedGroups, primaryOrder.size());
            }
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
     * The only bounded recursion is within one replica group (at most two
     * replicas in the current dataset model); it does not scale with VM count.
     */
    private static boolean placeReplicas(Dataset dataset, Strategy strategy, int[] groupVmIds,
                                         int groupIndex, int primaryPm, int cursor,
                                         State state, int[] groupHosts) {
        if (groupIndex == groupVmIds.length) return true;

        int replicaId = groupVmIds[groupIndex];
        int pmCount = dataset.numberOfPms();
        for (int candidatePm : orderedCandidates(dataset, replicaId, strategy, cursor, state)) {
            if (candidatePm == primaryPm) continue;
            if (!ConstraintValidator.hardwareStrictlyStronger(dataset.pm(candidatePm), dataset.pm(primaryPm))) continue;
            if (!hasCapacity(dataset, replicaId, candidatePm, state)) continue;

            boolean siblingCollision = false;
            for (int i = 1; i < groupIndex; i++) {
                if (groupHosts[i] == candidatePm) {
                    siblingCollision = true;
                    break;
                }
            }
            if (siblingCollision) continue;

            assign(dataset, replicaId, candidatePm, state);
            groupHosts[groupIndex] = candidatePm;
            int nextCursor = strategy == Strategy.NEXT_FIT
                    ? (candidatePm + 1) % pmCount : cursor;
            if (placeReplicas(dataset, strategy, groupVmIds, groupIndex + 1,
                    primaryPm, nextCursor, state, groupHosts)) return true;
            unassign(dataset, replicaId, candidatePm, state);
        }
        return false;
    }

    private static int[] orderedCandidates(Dataset dataset, int vmId, Strategy strategy,
                                           int cursor, State state) {
        int pmCount = dataset.numberOfPms();
        int start = strategy == Strategy.NEXT_FIT ? Math.floorMod(cursor, pmCount) : 0;
        int[] order = new int[pmCount];
        for (int i = 0; i < pmCount; i++) order[i] = (start + i) % pmCount;

        // Preserve BEST_FIT semantics while avoiding Integer boxing and comparator
        // allocation for every VM. Primitive quicksort orders by the same score,
        // with PM id as the deterministic tie-breaker.
        if (strategy == Strategy.BEST_FIT) {
            double[] scores = new double[pmCount];
            for (int i = 0; i < pmCount; i++) {
                scores[i] = residualCapacityScore(dataset, vmId, order[i], state);
            }
            sortByScore(order, scores, 0, pmCount - 1);
        }
        return order;
    }

    private static void sortByScore(int[] ids, double[] scores, int low, int high) {
        int i = low;
        int j = high;
        double pivotScore = scores[(low + high) >>> 1];
        int pivotId = ids[(low + high) >>> 1];
        while (i <= j) {
            while (compare(scores[i], ids[i], pivotScore, pivotId) < 0) i++;
            while (compare(scores[j], ids[j], pivotScore, pivotId) > 0) j--;
            if (i <= j) {
                double score = scores[i];
                scores[i] = scores[j];
                scores[j] = score;
                int id = ids[i];
                ids[i] = ids[j];
                ids[j] = id;
                i++;
                j--;
            }
        }
        if (low < j) sortByScore(ids, scores, low, j);
        if (i < high) sortByScore(ids, scores, i, high);
    }

    private static int compare(double scoreA, int idA, double scoreB, int idB) {
        int scoreComparison = Double.compare(scoreA, scoreB);
        return scoreComparison != 0 ? scoreComparison : Integer.compare(idA, idB);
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
}
