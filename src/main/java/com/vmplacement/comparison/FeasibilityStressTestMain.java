package com.vmplacement.comparison;

import com.vmplacement.algorithm.NSGA3Config;
import com.vmplacement.algorithm.NSGA3Optimizer;
import com.vmplacement.algorithm.SolutionResult;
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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Multi-seed feasibility and reproducibility stress runner.
 *
 * Every accepted dataset is shared by all six algorithms. Each algorithm is
 * executed twice with the same seed and configuration. Repeatability compares
 * the complete reported solution set (chromosomes and objective vectors),
 * independently of solution ordering.
 */
public final class FeasibilityStressTestMain {
    private FeasibilityStressTestMain() {}

    private record Row(long seed, String algorithm, boolean datasetGenerated,
                       String status, int reportedSolutions, int feasibleSolutions,
                       boolean allReportedSolutionsFeasible, boolean reproducible,
                       double runtimeMs, double repeatRuntimeMs, String error) {}

    private record Run(List<PlacementSolution> solutions, double runtimeMs) {}

    public static void main(String[] args) throws IOException {
        long firstSeed = longArg(args, 0, 1L);
        int seedCount = intArg(args, 1, 100);
        int generations = intArg(args, 2, 100);
        int population = intArg(args, 3, 25);
        int primaryVms = intArg(args, 4, 20);
        int physicalMachines = intArg(args, 5, 30);
        double maxDistance = args.length > 6 ? Double.parseDouble(args[6]) : 100.0;
        Path csv = Path.of(args.length > 7 ? args[7] : "results/feasibility-multiseed.csv");

        if (seedCount < 1 || generations < 1 || population < 4 || primaryVms < 1
                || physicalMachines < 2 || !Double.isFinite(maxDistance) || maxDistance <= 0) {
            throw new IllegalArgumentException("Invalid multi-seed experiment configuration");
        }

        ConstraintValidator validator = new ConstraintValidator();
        List<Row> rows = new ArrayList<>();
        System.out.printf(Locale.ROOT,
                "Multi-seed feasibility + reproducibility: firstSeed=%d, seedCount=%d, generations=%d, population=%d, primaryVMs=%d, PMs=%d%n",
                firstSeed, seedCount, generations, population, primaryVms, physicalMachines);

        for (int offset = 0; offset < seedCount; offset++) {
            long seed = firstSeed + offset;
            Dataset dataset;
            try {
                dataset = DatasetGenerator.generate(new DatasetGenerator.Config(
                        primaryVms, physicalMachines, 0.25, maxDistance, seed));
            } catch (RuntimeException ex) {
                String reason = concise(ex);
                for (String algorithm : algorithms()) {
                    rows.add(new Row(seed, algorithm, false, "DATASET_REJECTED",
                            0, 0, false, false, 0.0, 0.0, reason));
                }
                System.out.printf("Seed %d: dataset rejected: %s%n", seed, reason);
                continue;
            }

            runRepeated(rows, dataset, seed, "FIRST_FIT", validator,
                    () -> List.of(GreedyPlacementAlgorithms.solve(dataset, GreedyPlacementAlgorithms.Strategy.FIRST_FIT)));
            runRepeated(rows, dataset, seed, "NEXT_FIT", validator,
                    () -> List.of(GreedyPlacementAlgorithms.solve(dataset, GreedyPlacementAlgorithms.Strategy.NEXT_FIT)));
            runRepeated(rows, dataset, seed, "BEST_FIT", validator,
                    () -> List.of(GreedyPlacementAlgorithms.solve(dataset, GreedyPlacementAlgorithms.Strategy.BEST_FIT)));
            runRepeated(rows, dataset, seed, "PSO", validator,
                    () -> MetaheuristicPlacementAlgorithms.psoResult(dataset, generations, population, seed)
                            .paretoFront().stream().map(SolutionResult::solution).toList());
            runRepeated(rows, dataset, seed, "MOEA_D", validator,
                    () -> MetaheuristicPlacementAlgorithms.moeadResult(dataset, generations, population, seed)
                            .paretoFront().stream().map(SolutionResult::solution).toList());
            runRepeated(rows, dataset, seed, "NSGA_III", validator, () -> {
                NSGA3Config config = new NSGA3Config(population, generations, 6, 0.9,
                        1.0 / dataset.numberOfVms(), 20.0, 100, seed);
                return new NSGA3Optimizer(dataset, config).optimize()
                        .paretoFront().stream().map(SolutionResult::solution).toList();
            });

            if ((offset + 1) % 10 == 0 || offset + 1 == seedCount) {
                System.out.printf("Completed seeds: %d/%d%n", offset + 1, seedCount);
            }
        }

        writeCsv(csv, rows);
        printSummary(rows, seedCount);
        System.out.println("CSV: " + csv.toAbsolutePath());
        System.out.println("Feasibility denominator: successfully generated datasets only.");
        System.out.println("Reproducibility requires exact equality of sorted chromosome + objective fingerprints.");
        System.out.println("Each algorithm is run twice; runtime_ms and repeat_runtime_ms are measured separately.");
    }

    private static void runRepeated(List<Row> rows, Dataset dataset, long seed, String algorithm,
                                    ConstraintValidator validator,
                                    Supplier<List<PlacementSolution>> execution) {
        Run first;
        try {
            first = execute(execution);
        } catch (RuntimeException ex) {
            rows.add(failed(seed, algorithm, "ALGORITHM_FAILURE", 0.0, 0.0, ex));
            return;
        }

        Run repeated;
        try {
            repeated = execute(execution);
        } catch (RuntimeException ex) {
            rows.add(failed(seed, algorithm, "REPEAT_FAILURE",
                    first.runtimeMs(), 0.0, ex));
            return;
        }

        List<PlacementSolution> firstSolutions = first.solutions();
        List<PlacementSolution> repeatedSolutions = repeated.solutions();
        int feasible = 0;
        for (PlacementSolution solution : firstSolutions) {
            if (validator.isFeasible(dataset, solution)) feasible++;
        }
        boolean allFeasible = !firstSolutions.isEmpty() && feasible == firstSolutions.size();
        boolean reproducible = !firstSolutions.isEmpty() && !repeatedSolutions.isEmpty()
                && fingerprint(dataset, firstSolutions).equals(fingerprint(dataset, repeatedSolutions));

        String status;
        if (firstSolutions.isEmpty() || repeatedSolutions.isEmpty()) status = "EMPTY_RESULT";
        else if (!allFeasible) status = "INFEASIBLE_RESULT";
        else if (!reproducible) status = "NON_REPRODUCIBLE";
        else status = "FEASIBLE_REPRODUCIBLE";

        rows.add(new Row(seed, algorithm, true, status, firstSolutions.size(), feasible,
                allFeasible, reproducible, first.runtimeMs(), repeated.runtimeMs(), ""));
    }

    private static Run execute(Supplier<List<PlacementSolution>> execution) {
        long start = System.nanoTime();
        List<PlacementSolution> solutions = List.copyOf(execution.get());
        return new Run(solutions, elapsed(start));
    }

    /**
     * Canonicalizes a front without depending on its iteration order.
     * Chromosome identity is included so equal objective vectors cannot hide
     * different placements.
     */
    static List<String> fingerprint(Dataset dataset, List<PlacementSolution> solutions) {
        ObjectiveEvaluator evaluator = new ObjectiveEvaluator();
        return solutions.stream().map(solution -> {
            ObjectiveValues values = evaluator.evaluate(dataset, solution);
            return Arrays.toString(solution.toArray()) + "|"
                    + Double.toHexString(values.activePhysicalMachines()) + "|"
                    + Double.toHexString(values.totalReplicaDistance()) + "|"
                    + Double.toHexString(values.performanceDegradationCount());
        }).sorted().toList();
    }

    private static Row failed(long seed, String algorithm, String status,
                              double runtime, double repeatRuntime, RuntimeException ex) {
        return new Row(seed, algorithm, true, status, 0, 0, false, false,
                runtime, repeatRuntime, concise(ex));
    }

    private static void writeCsv(Path path, List<Row> rows) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path)) {
            writer.write("seed,algorithm,dataset_generated,status,reported_solutions,feasible_solutions,"
                    + "all_reported_solutions_feasible,reproducible,runtime_ms,repeat_runtime_ms,error\n");
            for (Row row : rows) {
                writer.write(String.format(Locale.ROOT, "%d,%s,%s,%s,%d,%d,%s,%s,%.3f,%.3f,\"%s\"%n",
                        row.seed(), row.algorithm(), row.datasetGenerated(), row.status(),
                        row.reportedSolutions(), row.feasibleSolutions(),
                        row.allReportedSolutionsFeasible(), row.reproducible(),
                        row.runtimeMs(), row.repeatRuntimeMs(),
                        row.error().replace("\"", "\"\"")));
            }
        }
    }

    private static void printSummary(List<Row> rows, int requestedSeeds) {
        long generatedSeeds = rows.stream().filter(Row::datasetGenerated)
                .map(Row::seed).distinct().count();
        long rejectedSeeds = requestedSeeds - generatedSeeds;
        System.out.printf("%nDataset summary: generated=%d, rejected=%d, requested=%d%n",
                generatedSeeds, rejectedSeeds, requestedSeeds);
        for (String algorithm : algorithms()) {
            List<Row> group = rows.stream().filter(r -> r.algorithm().equals(algorithm))
                    .filter(Row::datasetGenerated).toList();
            long feasible = group.stream().filter(Row::allReportedSolutionsFeasible).count();
            long reproducible = group.stream().filter(Row::reproducible).count();
            long failures = group.stream().filter(r -> !r.status().equals("FEASIBLE_REPRODUCIBLE")).count();
            double feasibilityRate = group.isEmpty() ? 0.0 : 100.0 * feasible / group.size();
            double reproducibilityRate = group.isEmpty() ? 0.0 : 100.0 * reproducible / group.size();
            System.out.printf(Locale.ROOT,
                    "%-10s | attempted=%d | fullyFeasible=%d | reproducible=%d | failuresOrInvalid=%d | feasibilityRate=%.2f%% | reproducibilityRate=%.2f%%%n",
                    algorithm, group.size(), feasible, reproducible, failures,
                    feasibilityRate, reproducibilityRate);
        }
    }

    private static List<String> algorithms() {
        return List.of("FIRST_FIT", "NEXT_FIT", "BEST_FIT", "PSO", "MOEA_D", "NSGA_III");
    }

    private static String concise(RuntimeException ex) {
        String message = ex.getMessage();
        return ex.getClass().getSimpleName() + (message == null ? "" : ": " + message)
                .replace("\r", " ").replace("\n", " ");
    }

    private static double elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private static int intArg(String[] args, int index, int fallback) {
        return args.length > index ? Integer.parseInt(args[index]) : fallback;
    }

    private static long longArg(String[] args, int index, long fallback) {
        return args.length > index ? Long.parseLong(args[index]) : fallback;
    }
}
