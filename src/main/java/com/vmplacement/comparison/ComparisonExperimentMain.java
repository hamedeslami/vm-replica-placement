package com.vmplacement.comparison;

import com.vmplacement.algorithm.NSGA3Config;
import com.vmplacement.algorithm.NSGA3Optimizer;
import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.objectives.ObjectiveEvaluator;
import com.vmplacement.objectives.ObjectiveValues;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Runs all six algorithms against one immutable dataset and exports a common
 * row schema. Greedy methods are one-pass baselines; metaheuristics report
 * their actual objective-evaluation budget separately.
 */
public final class ComparisonExperimentMain {
    private ComparisonExperimentMain() {}

    private record Row(
            String algorithm, String status, String solutionSetType, int solutionIndex, int reportedSetSize,
            int finalPopulationSize, int uniqueFinalPlacements, int uniqueFinalObjectiveVectors, boolean selected,
            ObjectiveValues objectives, boolean feasible, double runtimeMs,
            long objectiveEvaluations, int generations, int populationSize,
            long seed, int primaryVms, int replicas, int physicalMachines, double maxDistance,
            long repairAttempts, long repairFailures, long repairFallbacks,
            long repairInvalidVmsFlagged, long repairPmCandidatesExamined, long repairProfileBuilds
    ) {}

    public static void main(String[] args) throws IOException {
        // Keep ordinary runs small. The 4,000-generation experiment must be explicit.
        int generations = arg(args, 0, 100);
        int population = arg(args, 1, 25);
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 42L;
        int primaryVms = arg(args, 3, 100);
        int physicalMachines = arg(args, 4, 150);
        double maxDistance = args.length > 5 ? Double.parseDouble(args[5]) : 100.0;
        Path csv = Path.of(args.length > 6 ? args[6] : "comparison-results.csv");

        if (generations < 1 || population < 4 || primaryVms < 1 || physicalMachines < 2
                || !Double.isFinite(maxDistance) || maxDistance <= 0) {
            throw new IllegalArgumentException("Invalid experiment configuration");
        }

        Dataset dataset = DatasetGenerator.generate(new DatasetGenerator.Config(
                primaryVms, physicalMachines, 0.25, maxDistance, seed));
        ObjectiveEvaluator evaluator = new ObjectiveEvaluator();
        ConstraintValidator validator = new ConstraintValidator();
        List<Row> rows = new ArrayList<>();
        long evolutionaryEvaluations = (long) population * (generations + 1L);

        System.out.printf("Dataset: primary=%d, replicas=%d, totalVM=%d, PM=%d%n",
                dataset.numberOfPrimaryVms(), dataset.numberOfReplicas(),
                dataset.numberOfVms(), dataset.numberOfPms());
        System.out.printf("Evolutionary settings: population=%d, generations=%d, seed=%d%n",
                population, generations, seed);

        for (GreedyPlacementAlgorithms.Strategy strategy : GreedyPlacementAlgorithms.Strategy.values()) {
            System.out.printf("%nStarting %s...%n", strategy);
            long start = System.nanoTime();
            try {
                PlacementSolution solution = GreedyPlacementAlgorithms.solve(dataset, strategy);
                double elapsed = millis(start);
                addSingle(rows, strategy.name(), solution, elapsed, 0L, 0, 1,
                        seed, maxDistance, dataset, evaluator, validator);
                System.out.printf(Locale.ROOT, "%-10s | SUCCESS | runtime=%.2f ms%n",
                        strategy.name(), elapsed);
            } catch (IllegalStateException failure) {
                double elapsed = millis(start);
                rows.add(new Row(strategy.name(), "HEURISTIC_FAILED", "SINGLE_BASELINE", 0, 0,
                        0, 0, 0, false,
                        new ObjectiveValues(Double.NaN, Double.NaN, Double.NaN), false, elapsed,
                        0L, 0, 1, seed, primaryVms, dataset.numberOfReplicas(),
                        physicalMachines, maxDistance, 0, 0, 0, 0, 0, 0));
                System.out.printf(Locale.ROOT, "%-10s | FAILED | runtime=%.2f ms | %s%n",
                        strategy.name(), elapsed, failure.getMessage());
            }
        }

        System.out.println("\nStarting PSO...");
        long psoStart = System.nanoTime();
        MetaheuristicPlacementResult psoResult = MetaheuristicPlacementAlgorithms.psoResult(dataset, generations, population, seed);
        double psoElapsed = millis(psoStart);
        System.out.printf(Locale.ROOT, "PSO completed | runtime=%.2f ms | front=%d%n",
                psoElapsed, psoResult.paretoFront().size());
        addParetoRows(rows, "PSO", psoResult.paretoFront(), psoResult.finalPopulationSize(),
                psoResult.uniqueFinalPlacements(), psoResult.uniqueFinalObjectiveVectors(), psoElapsed,
                evolutionaryEvaluations, generations, population, seed, maxDistance, dataset, validator);

        int moeadPopulation = MetaheuristicPlacementAlgorithms.simplexWeights(population).length;
        long moeadEvaluations = (long) moeadPopulation * (generations + 1L);
        System.out.println("\nStarting MOEA/D...");
        long moeadStart = System.nanoTime();
        MetaheuristicPlacementResult moeadResult = MetaheuristicPlacementAlgorithms.moeadResult(dataset, generations, population, seed);
        double moeadElapsed = millis(moeadStart);
        System.out.printf(Locale.ROOT, "MOEA/D completed | runtime=%.2f ms | front=%d%n",
                moeadElapsed, moeadResult.paretoFront().size());
        addParetoRows(rows, "MOEA_D", moeadResult.paretoFront(), moeadResult.finalPopulationSize(),
                moeadResult.uniqueFinalPlacements(), moeadResult.uniqueFinalObjectiveVectors(), moeadElapsed,
                moeadEvaluations, generations, moeadPopulation, seed, maxDistance, dataset, validator);

        System.out.println("\nStarting NSGA-III (2 active objectives: active PMs, replica distance)...");
        NSGA3Config config = new NSGA3Config(population, generations, 6, 0.9,
                1.0 / dataset.numberOfVms(), 20.0, 100, seed);
        NSGA3Optimizer nsgaOptimizer = new NSGA3Optimizer(dataset, config);
        long nsgaStart = System.nanoTime();
        var nsgaResult = nsgaOptimizer.optimize(completed -> {
            int progressInterval = Math.max(1, generations / 10);
            if (completed % progressInterval == 0 || completed == generations) {
                System.out.printf("NSGA-III progress: %d/%d generations%n", completed, generations);
            }
        });
        double nsgaElapsed = millis(nsgaStart);
        NSGA3Optimizer.RepairDiagnostics repairDiagnostics = nsgaOptimizer.repairDiagnostics();
        System.out.printf(Locale.ROOT,
                "NSGA-III repair diagnostics: attempts=%d | failed=%d | fallback=%d | invalidVMs-flagged=%d | "
                        + "PM-candidates-examined=%d | profile-cache-builds=%d%n",
                repairDiagnostics.repairCalls(), repairDiagnostics.failedRepairs(),
                repairDiagnostics.fallbackPlacements(), repairDiagnostics.invalidVmsFlagged(),
                repairDiagnostics.pmCandidatesExamined(), repairDiagnostics.profileBuilds());
        List<com.vmplacement.algorithm.SolutionResult> reportedFront = nsgaResult.paretoFront();
        List<ObjectiveValues> frontObjectives = reportedFront.stream()
                .map(result -> result.objectives()).toList();
        int selectedIndex = selectBalancedIndex(frontObjectives);
        int frontSize = reportedFront.size();
        int index = 1;
        for (var solutionResult : reportedFront) {
            PlacementSolution solution = solutionResult.solution();
            boolean feasible = validator.isFeasible(dataset, solution);
            rows.add(new Row("NSGA_III", "SUCCESS", "PARETO_FRONT", index, frontSize,
                    nsgaResult.finalPopulationSize(), nsgaResult.uniqueFinalPlacements(),
                    nsgaResult.uniqueFinalObjectiveVectors(), index - 1 == selectedIndex,
                    solutionResult.objectives(), feasible, nsgaElapsed, evolutionaryEvaluations,
                    generations, population, seed, primaryVms, dataset.numberOfReplicas(),
                    physicalMachines, maxDistance,
                    repairDiagnostics.repairCalls(), repairDiagnostics.failedRepairs(),
                    repairDiagnostics.fallbackPlacements(), repairDiagnostics.invalidVmsFlagged(),
                    repairDiagnostics.pmCandidatesExamined(), repairDiagnostics.profileBuilds()));
            index++;
        }

        System.out.println("\nStarting ACO...");
        long acoStart = System.nanoTime();
        MetaheuristicPlacementResult acoResult =
                new AntColonyPlacementAlgorithm().optimize(dataset, generations, population, seed);
        double acoElapsed = millis(acoStart);
        System.out.printf(Locale.ROOT, "ACO completed | runtime=%.2f ms | front=%d%n",
                acoElapsed, acoResult.paretoFront().size());
        addParetoRows(rows, "ACO", acoResult.paretoFront(), acoResult.finalPopulationSize(),
                acoResult.uniqueFinalPlacements(), acoResult.uniqueFinalObjectiveVectors(), acoElapsed,
                evolutionaryEvaluations, generations, population, seed, maxDistance, dataset, validator);

        writeCsv(csv, rows);
        System.out.println("\nComparison summary (runtime is total algorithm runtime):");
        for (String algorithm : List.of("FIRST_FIT", "NEXT_FIT", "BEST_FIT", "PSO", "MOEA_D", "NSGA_III", "ACO")) {
            List<Row> group = rows.stream().filter(r -> r.algorithm().equals(algorithm)).toList();
            if (group.isEmpty()) continue;
            long feasible = group.stream().filter(Row::feasible).count();
            Row first = group.get(0);
            if (first.status().equals("HEURISTIC_FAILED")) {
                System.out.printf(Locale.ROOT, "%-10s | FAILED | heuristic could not construct a complete placement | runtime=%.2f ms%n",
                        algorithm, first.runtimeMs());
            } else {
                System.out.printf(Locale.ROOT,
                        "%-10s | solutions=%d | feasible=%d | objectiveEvaluations=%d | runtime=%.2f ms%n",
                        algorithm, group.size(), feasible, first.objectiveEvaluations(), first.runtimeMs());
                group.stream().filter(Row::selected).findFirst().ifPresent(ComparisonExperimentMain::printObjectives);
            }
        }
        System.out.printf("NSGA-III generations completed: %d/%d%n",
                nsgaResult.generationsCompleted(), generations);
        System.out.printf(Locale.ROOT,
                "MOPSO diversity: finalPopulation=%d, uniquePlacements=%d, uniqueObjectiveVectors=%d, archiveSize=%d%n",
                psoResult.finalPopulationSize(), psoResult.uniqueFinalPlacements(),
                psoResult.uniqueFinalObjectiveVectors(), psoResult.paretoFront().size());
        System.out.printf(Locale.ROOT,
                "MOEA/D diversity: finalPopulation=%d, uniquePlacements=%d, uniqueObjectiveVectors=%d, paretoSize=%d%n",
                moeadResult.finalPopulationSize(), moeadResult.uniqueFinalPlacements(),
                moeadResult.uniqueFinalObjectiveVectors(), moeadResult.paretoFront().size());
        System.out.printf(Locale.ROOT,
                "NSGA-III diversity: finalPopulation=%d, uniquePlacements=%d, uniqueObjectiveVectors=%d, paretoSize=%d%n",
                nsgaResult.finalPopulationSize(), nsgaResult.uniqueFinalPlacements(),
                nsgaResult.uniqueFinalObjectiveVectors(), nsgaResult.paretoFront().size());
        System.out.printf(Locale.ROOT,
                "ACO diversity: finalPopulation=%d, uniquePlacements=%d, uniqueObjectiveVectors=%d, paretoSize=%d%n",
                acoResult.finalPopulationSize(), acoResult.uniqueFinalPlacements(),
                acoResult.uniqueFinalObjectiveVectors(), acoResult.paretoFront().size());
        System.out.println("Selection policy: PSO, MOEA/D, NSGA-III and ACO use MIN_MAX_NORMALIZED_SUM over the two varying objectives (active PMs and replica distance); degradation is a feasibility diagnostic.");
        System.out.println("CSV: " + csv.toAbsolutePath());
        System.out.println("NOTE: Greedy methods are one-pass baselines, not equal-budget evolutionary runs.");
        System.out.println("NOTE: PSO/MOEA-D are discrete adaptations; they are not exact reproductions of the authors' implementations.");
    }

    private static void addParetoRows(List<Row> rows, String algorithm,
                                      List<com.vmplacement.algorithm.SolutionResult> front,
                                      int finalPopulationSize, int uniquePlacements, int uniqueObjectiveVectors,
                                      double runtimeMs, long evaluations, int generations, int population,
                                      long seed, double maxDistance, Dataset dataset, ConstraintValidator validator) {
        if (front.isEmpty()) throw new IllegalStateException(algorithm + " produced an empty Pareto front");
        List<ObjectiveValues> values = front.stream().map(com.vmplacement.algorithm.SolutionResult::objectives).toList();
        int selectedIndex = selectBalancedIndex(values);
        for (int i = 0; i < front.size(); i++) {
            var result = front.get(i);
            PlacementSolution solution = result.solution();
            rows.add(new Row(algorithm, "SUCCESS", "PARETO_FRONT", i + 1, front.size(),
                    finalPopulationSize, uniquePlacements, uniqueObjectiveVectors, i == selectedIndex,
                    result.objectives(), validator.isFeasible(dataset, solution), runtimeMs, evaluations,
                    generations, population, seed, dataset.numberOfPrimaryVms(), dataset.numberOfReplicas(),
                    dataset.numberOfPms(), maxDistance, 0, 0, 0, 0, 0, 0));
        }
    }

    static int selectBalancedIndex(List<ObjectiveValues> values) {
        if (values == null || values.isEmpty()) throw new IllegalArgumentException("Objective list must not be empty");
        // Degradation is a hard-constraint diagnostic under strict hardware
        // superiority, not an optimization objective. Select on the two varying
        // objectives only; keep the third value in the CSV for validation.
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (ObjectiveValues value : values) {
            double[] objectives = value.toArray();
            for (int k = 0; k < 2; k++) {
                min[k] = Math.min(min[k], objectives[k]);
                max[k] = Math.max(max[k], objectives[k]);
            }
        }
        int best = 0;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < values.size(); i++) {
            double[] objectives = values.get(i).toArray();
            double score = 0;
            for (int k = 0; k < 2; k++) {
                double range = max[k] - min[k];
                if (range > 1e-12) score += (objectives[k] - min[k]) / range;
            }
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private static void addSingle(List<Row> rows, String name, PlacementSolution solution,
                                  double runtimeMs, long evaluations, int generations, int population,
                                  long seed, double maxDistance, Dataset dataset, ObjectiveEvaluator evaluator,
                                  ConstraintValidator validator) {
        String solutionSetType = name.equals("PSO") ? "SINGLE_COMPROMISE_FROM_ARCHIVE"
                : name.equals("MOEA_D") ? "SINGLE_COMPROMISE_FROM_POPULATION"
                : "SINGLE_BASELINE";
        rows.add(new Row(name, "SUCCESS", solutionSetType, 1, 1, 0, 0, 0, true, evaluator.evaluate(dataset, solution),
                validator.isFeasible(dataset, solution), runtimeMs, evaluations, generations,
                population, seed, dataset.numberOfPrimaryVms(), dataset.numberOfReplicas(),
                dataset.numberOfPms(), maxDistance, 0, 0, 0, 0, 0, 0));
    }

    private static void printObjectives(Row row) {
        ObjectiveValues v = row.objectives();
        System.out.printf(Locale.ROOT,
                "  selected: activePM=%.0f | replicaDistance=%.6f | degradation=%.0f | feasible=%s%n",
                v.activePhysicalMachines(), v.totalReplicaDistance(),
                v.performanceDegradationCount(), row.feasible());
    }

    private static void writeCsv(Path path, List<Row> rows) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path)) {
            writer.write("algorithm,status,solution_set_type,solution_index,reported_set_size,final_population_size,unique_final_placements,"
                    + "unique_final_objective_vectors,selected,active_pms,replica_distance,"
                    + "degradation_count,feasible,runtime_ms,objective_evaluations,generations,"
                    + "population_size,seed,primary_vms,replicas,physical_machines,max_distance,selection_policy,"
                    + "repair_attempts,repair_failures,repair_fallbacks,repair_invalid_vms_flagged,"
                    + "repair_pm_candidates_examined,repair_profile_builds\n");
            for (Row row : rows) {
                ObjectiveValues v = row.objectives();
                writer.write(String.format(Locale.ROOT,
                        "%s,%s,%s,%d,%d,%d,%d,%d,%s,%.0f,%.6f,%.0f,%s,%.3f,%d,%d,%d,%d,%d,%d,%d,%s,%s,%d,%d,%d,%d,%d,%d%n",
                        row.algorithm(), row.status(), row.solutionSetType(), row.solutionIndex(), row.reportedSetSize(),
                        row.finalPopulationSize(), row.uniqueFinalPlacements(), row.uniqueFinalObjectiveVectors(), row.selected(),
                        v.activePhysicalMachines(), v.totalReplicaDistance(),
                        v.performanceDegradationCount(), row.feasible(), row.runtimeMs(),
                        row.objectiveEvaluations(), row.generations(), row.populationSize(),
                        row.seed(), row.primaryVms(), row.replicas(), row.physicalMachines(),
                        Double.isNaN(row.maxDistance()) ? "" : Double.toString(row.maxDistance()),
                        selectionPolicy(row.algorithm()),
                        row.repairAttempts(), row.repairFailures(), row.repairFallbacks(),
                        row.repairInvalidVmsFlagged(), row.repairPmCandidatesExamined(),
                        row.repairProfileBuilds()));
            }
        }
    }

    static String selectionPolicy(String algorithm) {
        return switch (algorithm) {
            case "PSO", "MOEA_D", "NSGA_III", "ACO" -> "PARETO_FRONT_MIN_MAX_NORMALIZED_SUM_2_OBJECTIVES";
            default -> "NOT_APPLICABLE_SINGLE_BASELINE";
        };
    }

    private static int arg(String[] args, int index, int fallback) {
        return args.length > index ? Integer.parseInt(args[index]) : fallback;
    }

    private static double millis(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }
}
