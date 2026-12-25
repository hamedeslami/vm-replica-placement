package com.vmplacement.comparison;

import com.vmplacement.algorithm.NSGA3Config;
import com.vmplacement.algorithm.NSGA3Optimizer;
import com.vmplacement.algorithm.SolutionResult;
import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Multi-seed feasibility and reproducibility stress runner.
 *
 * Every accepted dataset is shared by all six algorithms. Dataset-generation
 * rejections are recorded separately from algorithm failures. Metaheuristics
 * are judged on every solution they report, not only their selected compromise.
 */
public final class FeasibilityStressTestMain {
    private FeasibilityStressTestMain() {}

    private record Row(long seed, String algorithm, boolean datasetGenerated,
                       String status, int reportedSolutions, int feasibleSolutions,
                       boolean allReportedSolutionsFeasible, double runtimeMs, String error) {}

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
                "Multi-seed feasibility: firstSeed=%d, seedCount=%d, generations=%d, population=%d, primaryVMs=%d, PMs=%d%n",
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
                            0, 0, false, 0.0, reason));
                }
                System.out.printf("Seed %d: dataset rejected: %s%n", seed, reason);
                continue;
            }

            runGreedy(rows, dataset, seed, GreedyPlacementAlgorithms.Strategy.FIRST_FIT, validator);
            runGreedy(rows, dataset, seed, GreedyPlacementAlgorithms.Strategy.NEXT_FIT, validator);
            runGreedy(rows, dataset, seed, GreedyPlacementAlgorithms.Strategy.BEST_FIT, validator);
            runPso(rows, dataset, seed, generations, population, validator);
            runMoead(rows, dataset, seed, generations, population, validator);
            runNsga3(rows, dataset, seed, generations, population, validator);

            if ((offset + 1) % 10 == 0 || offset + 1 == seedCount) {
                System.out.printf("Completed seeds: %d/%d%n", offset + 1, seedCount);
            }
        }

        writeCsv(csv, rows);
        printSummary(rows, seedCount);
        System.out.println("CSV: " + csv.toAbsolutePath());
        System.out.println("Feasibility rate denominator: successfully generated datasets only.");
        System.out.println("A metaheuristic run is feasible only if every solution in its reported front is feasible.");
    }

    private static void runGreedy(List<Row> rows, Dataset dataset, long seed,
                                  GreedyPlacementAlgorithms.Strategy strategy,
                                  ConstraintValidator validator) {
        long start = System.nanoTime();
        try {
            PlacementSolution solution = GreedyPlacementAlgorithms.solve(dataset, strategy);
            addResult(rows, seed, strategy.name(), List.of(solution), elapsed(start), validator, dataset);
        } catch (RuntimeException ex) {
            rows.add(failed(seed, strategy.name(), elapsed(start), ex));
        }
    }

    private static void runPso(List<Row> rows, Dataset dataset, long seed, int generations,
                               int population, ConstraintValidator validator) {
        long start = System.nanoTime();
        try {
            MetaheuristicPlacementResult result =
                    MetaheuristicPlacementAlgorithms.psoResult(dataset, generations, population, seed);
            addResult(rows, seed, "PSO",
                    result.paretoFront().stream().map(SolutionResult::solution).toList(),
                    elapsed(start), validator, dataset);
        } catch (RuntimeException ex) {
            rows.add(failed(seed, "PSO", elapsed(start), ex));
        }
    }

    private static void runMoead(List<Row> rows, Dataset dataset, long seed, int generations,
                                 int population, ConstraintValidator validator) {
        long start = System.nanoTime();
        try {
            MetaheuristicPlacementResult result =
                    MetaheuristicPlacementAlgorithms.moeadResult(dataset, generations, population, seed);
            addResult(rows, seed, "MOEA_D",
                    result.paretoFront().stream().map(SolutionResult::solution).toList(),
                    elapsed(start), validator, dataset);
        } catch (RuntimeException ex) {
            rows.add(failed(seed, "MOEA_D", elapsed(start), ex));
        }
    }

    private static void runNsga3(List<Row> rows, Dataset dataset, long seed, int generations,
                                 int population, ConstraintValidator validator) {
        long start = System.nanoTime();
        try {
            NSGA3Config config = new NSGA3Config(population, generations, 6, 0.9,
                    1.0 / dataset.numberOfVms(), 20.0, 100, seed);
            List<PlacementSolution> front = new NSGA3Optimizer(dataset, config).optimize()
                    .paretoFront().stream().map(SolutionResult::solution).toList();
            addResult(rows, seed, "NSGA_III", front, elapsed(start), validator, dataset);
        } catch (RuntimeException ex) {
            rows.add(failed(seed, "NSGA_III", elapsed(start), ex));
        }
    }

    private static void addResult(List<Row> rows, long seed, String algorithm,
                                  List<PlacementSolution> solutions, double runtime,
                                  ConstraintValidator validator, Dataset dataset) {
        int feasible = 0;
        for (PlacementSolution solution : solutions) {
            if (validator.isFeasible(dataset, solution)) feasible++;
        }
        boolean allFeasible = !solutions.isEmpty() && feasible == solutions.size();
        rows.add(new Row(seed, algorithm, true,
                solutions.isEmpty() ? "EMPTY_RESULT" : allFeasible ? "FEASIBLE" : "INFEASIBLE_RESULT",
                solutions.size(), feasible, allFeasible, runtime, ""));
    }

    private static Row failed(long seed, String algorithm, double runtime, RuntimeException ex) {
        return new Row(seed, algorithm, true, "ALGORITHM_FAILURE",
                0, 0, false, runtime, concise(ex));
    }

    private static void writeCsv(Path path, List<Row> rows) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path)) {
            writer.write("seed,algorithm,dataset_generated,status,reported_solutions,feasible_solutions,"
                    + "all_reported_solutions_feasible,runtime_ms,error\n");
            for (Row row : rows) {
                writer.write(String.format(Locale.ROOT, "%d,%s,%s,%s,%d,%d,%s,%.3f,\"%s\"%n",
                        row.seed(), row.algorithm(), row.datasetGenerated(), row.status(),
                        row.reportedSolutions(), row.feasibleSolutions(),
                        row.allReportedSolutionsFeasible(), row.runtimeMs(),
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
            long failures = group.stream().filter(r -> !r.status().equals("FEASIBLE")).count();
            double rate = group.isEmpty() ? 0.0 : 100.0 * feasible / group.size();
            System.out.printf(Locale.ROOT,
                    "%-10s | attempted=%d | fullyFeasible=%d | failuresOrInvalid=%d | feasibilityRate=%.2f%%%n",
                    algorithm, group.size(), feasible, failures, rate);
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
