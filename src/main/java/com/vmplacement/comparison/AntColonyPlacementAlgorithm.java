package com.vmplacement.comparison;

import com.vmplacement.algorithm.SolutionResult;
import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.objectives.ObjectiveEvaluator;
import com.vmplacement.objectives.ObjectiveValues;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Discrete multi-objective ant-colony adaptation for VM replica placement.
 *
 * Ants construct feasible placements by selecting complete primary/replica
 * groups from colony members. Pheromone is associated with the donor choice
 * for each group. The external archive is maintained using Pareto dominance
 * over the two active objectives: active PM count and replica distance.
 */
public final class AntColonyPlacementAlgorithm {
    private static final double EVAPORATION_RATE = 0.20;
    private static final double INITIAL_PHEROMONE = 1.0;
    private static final double PHEROMONE_DEPOSIT = 1.0;

    private final ObjectiveEvaluator evaluator = new ObjectiveEvaluator();
    private final ConstraintValidator validator = new ConstraintValidator();

    public MetaheuristicPlacementResult optimize(
            Dataset dataset, int generations, int populationSize, long seed) {
        if (dataset == null || generations < 0 || populationSize < 2) {
            throw new IllegalArgumentException(
                    "ACO requires a dataset, generations >= 0 and populationSize >= 2");
        }

        Random random = new Random(seed);
        List<PlacementSolution> colony = new ArrayList<>(
                FeasiblePlacementInitializer.createPopulation(dataset, populationSize, seed));
        List<double[]> colonyObjectives = evaluateAll(dataset, colony);
        int groupCount = dataset.replicaMappings().size();
        double[][] pheromone = new double[groupCount][populationSize];
        for (double[] row : pheromone) Arrays.fill(row, INITIAL_PHEROMONE);

        int archiveCapacity = Math.max(50, populationSize * 4);
        List<SolutionResult> archive = new ArrayList<>();
        for (int i = 0; i < colony.size(); i++) {
            addToArchive(archive, colony.get(i), colonyObjectives.get(i), archiveCapacity);
        }

        int progressInterval = Math.max(1, generations / 10);
        for (int generation = 0; generation < generations; generation++) {
            List<PlacementSolution> nextColony = new ArrayList<>(populationSize);
            List<double[]> nextObjectives = new ArrayList<>(populationSize);
            int[][] selectedDonors = new int[populationSize][groupCount];

            for (int antIndex = 0; antIndex < populationSize; antIndex++) {
                int baseIndex = random.nextInt(colony.size());
                int[] donorChoices = selectedDonors[antIndex];
                PlacementSolution ant = FeasiblePlacementInitializer.createAntOffspring(
                        dataset, colony.get(baseIndex), colony, pheromone, donorChoices, random);
                if (!validator.isFeasible(dataset, ant)) {
                    throw new IllegalStateException(
                            "ACO generated an infeasible placement; group-level construction invariant failed");
                }
                nextColony.add(ant);
                nextObjectives.add(evaluator.evaluate(dataset, ant).toArray());
            }

            evaporate(pheromone);
            depositOnNondominatedAnts(nextObjectives, selectedDonors, pheromone);
            for (int i = 0; i < nextColony.size(); i++) {
                addToArchive(archive, nextColony.get(i), nextObjectives.get(i), archiveCapacity);
            }

            colony = nextColony;
            colonyObjectives = nextObjectives;
            if ((generation + 1) % progressInterval == 0 || generation + 1 == generations) {
                System.out.printf("ACO progress: %d/%d generations%n", generation + 1, generations);
            }
        }

        List<SolutionResult> front = List.copyOf(archive);
        int uniquePlacements = (int) colony.stream()
                .map(solution -> Arrays.toString(solution.toArray())).distinct().count();
        int uniqueObjectiveVectors = countUniqueObjectives(colonyObjectives);
        return new MetaheuristicPlacementResult(
                front, colony.size(), uniquePlacements, uniqueObjectiveVectors);
    }

    private List<double[]> evaluateAll(Dataset dataset, List<PlacementSolution> solutions) {
        List<double[]> values = new ArrayList<>(solutions.size());
        for (PlacementSolution solution : solutions) {
            if (!validator.isFeasible(dataset, solution)) {
                throw new IllegalStateException("ACO initializer returned an infeasible placement");
            }
            values.add(evaluator.evaluate(dataset, solution).toArray());
        }
        return values;
    }

    private static void evaporate(double[][] pheromone) {
        for (double[] row : pheromone) {
            for (int i = 0; i < row.length; i++) {
                row[i] = Math.max(1e-6, row[i] * (1.0 - EVAPORATION_RATE));
            }
        }
    }

    private static void depositOnNondominatedAnts(
            List<double[]> objectives, int[][] selectedDonors, double[][] pheromone) {
        List<Integer> nondominated = new ArrayList<>();
        for (int i = 0; i < objectives.size(); i++) {
            boolean dominated = false;
            for (int j = 0; j < objectives.size(); j++) {
                if (i != j && dominates(objectives.get(j), objectives.get(i))) {
                    dominated = true;
                    break;
                }
            }
            if (!dominated) nondominated.add(i);
        }
        if (nondominated.isEmpty()) return;

        double deposit = PHEROMONE_DEPOSIT / nondominated.size();
        for (int antIndex : nondominated) {
            for (int group = 0; group < selectedDonors[antIndex].length; group++) {
                int donor = selectedDonors[antIndex][group];
                pheromone[group][donor] += deposit;
            }
        }
    }

    private static void addToArchive(List<SolutionResult> archive, PlacementSolution solution,
                                     double[] objectives, int capacity) {
        for (SolutionResult existing : archive) {
            double[] current = existing.objectives().toArray();
            if (equivalentObjectives(current, objectives) || dominates(current, objectives)) return;
        }
        archive.removeIf(existing -> dominates(objectives, existing.objectives().toArray()));
        archive.add(new SolutionResult(solution.copy(),
                new ObjectiveValues(objectives[0], objectives[1], objectives[2])));
        while (archive.size() > capacity) {
            double[] crowding = crowdingDistances(archive);
            int leastCrowded = 0;
            for (int i = 1; i < crowding.length; i++) {
                if (crowding[i] < crowding[leastCrowded]) leastCrowded = i;
            }
            archive.remove(leastCrowded);
        }
    }

    static boolean dominates(double[] a, double[] b) {
        boolean strictlyBetter = false;
        for (int objective = 0; objective < 2; objective++) {
            if (a[objective] > b[objective] + 1e-9) return false;
            if (a[objective] < b[objective] - 1e-9) strictlyBetter = true;
        }
        return strictlyBetter;
    }

    private static boolean equivalentObjectives(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) <= 1e-9 && Math.abs(a[1] - b[1]) <= 1e-9;
    }

    private static double[] crowdingDistances(List<SolutionResult> front) {
        int size = front.size();
        double[] distances = new double[size];
        if (size <= 2) {
            Arrays.fill(distances, Double.POSITIVE_INFINITY);
            return distances;
        }
        for (int objective = 0; objective < 2; objective++) {
            final int dimension = objective;
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < size; i++) order.add(i);
            order.sort(Comparator.comparingDouble(i ->
                    front.get(i).objectives().toArray()[dimension]));
            double min = front.get(order.get(0)).objectives().toArray()[dimension];
            double max = front.get(order.get(size - 1)).objectives().toArray()[dimension];
            if (max - min <= 1e-12) continue;
            distances[order.get(0)] = Double.POSITIVE_INFINITY;
            distances[order.get(size - 1)] = Double.POSITIVE_INFINITY;
            for (int p = 1; p < size - 1; p++) {
                int index = order.get(p);
                if (!Double.isInfinite(distances[index])) {
                    double previous = front.get(order.get(p - 1)).objectives().toArray()[dimension];
                    double next = front.get(order.get(p + 1)).objectives().toArray()[dimension];
                    distances[index] += (next - previous) / (max - min);
                }
            }
        }
        return distances;
    }

    private static int countUniqueObjectives(List<double[]> objectives) {
        List<double[]> unique = new ArrayList<>();
        for (double[] candidate : objectives) {
            if (unique.stream().noneMatch(existing -> equivalentObjectives(existing, candidate))) {
                unique.add(candidate);
            }
        }
        return unique.size();
    }
}
