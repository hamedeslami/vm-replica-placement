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

/** Runs all six methods on one dataset and writes every reported solution to CSV. */
public final class ComparisonExperimentMain {
    private ComparisonExperimentMain() {}

    private record Row(String algorithm, int solutionIndex, ObjectiveValues objectives,
                       boolean feasible, double runtimeMs) {}

    public static void main(String[] args) throws IOException {
        int generations = arg(args, 0, 4_000);
        int population = arg(args, 1, 25);
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 42L;
        int primaryVms = arg(args, 3, 100);
        int physicalMachines = arg(args, 4, 150);
        double maxDistance = args.length > 5 ? Double.parseDouble(args[5]) : 100.0;
        Path csv = Path.of(args.length > 6 ? args[6] : "comparison-results.csv");

        Dataset dataset = DatasetGenerator.generate(new DatasetGenerator.Config(
                primaryVms, physicalMachines, 0.25, maxDistance, seed));
        ObjectiveEvaluator evaluator = new ObjectiveEvaluator();
        ConstraintValidator validator = new ConstraintValidator();
        List<Row> rows = new ArrayList<>();

        System.out.printf("Dataset: primary=%d, replicas=%d, totalVM=%d, PM=%d%n",
                dataset.numberOfPrimaryVms(), dataset.numberOfReplicas(),
                dataset.numberOfVms(), dataset.numberOfPms());
        System.out.printf("Evolutionary settings: population=%d, generations=%d, seed=%d%n",
                population, generations, seed);

        for (GreedyPlacementAlgorithms.Strategy strategy : GreedyPlacementAlgorithms.Strategy.values()) {
            long start = System.nanoTime();
            PlacementSolution solution = GreedyPlacementAlgorithms.solve(dataset, strategy);
            double elapsed = millis(start);
            add(rows, strategy.name(), 1, solution, elapsed, dataset, evaluator, validator);
        }

        long psoStart = System.nanoTime();
        PlacementSolution pso = MetaheuristicPlacementAlgorithms.pso(dataset, generations, population, seed);
        add(rows, "PSO", 1, pso, millis(psoStart), dataset, evaluator, validator);

        long moeadStart = System.nanoTime();
        PlacementSolution moead = MetaheuristicPlacementAlgorithms.moead(dataset, generations, population, seed);
        add(rows, "MOEA_D", 1, moead, millis(moeadStart), dataset, evaluator, validator);

        NSGA3Config config = new NSGA3Config(population, generations, 6, 0.9,
                1.0 / dataset.numberOfVms(), 20.0, 100, seed);
        long nsgaStart = System.nanoTime();
        var nsgaResult = new NSGA3Optimizer(dataset, config).optimize(completed -> {
            if (completed % 500 == 0 || completed == generations) {
                System.out.printf("NSGA-III progress: %d/%d%n", completed, generations);
            }
        });
        double nsgaElapsed = millis(nsgaStart);
        int index = 1;
        for (var solutionResult : nsgaResult.paretoFront()) {
            add(rows, "NSGA_III", index++, solutionResult.solution(),
                    nsgaElapsed, dataset, evaluator, validator);
        }

        writeCsv(csv, rows);
        System.out.println("\nComparison summary:");
        for (String algorithm : List.of("FIRST_FIT", "NEXT_FIT", "BEST_FIT", "PSO", "MOEA_D", "NSGA_III")) {
            List<Row> group = rows.stream().filter(r -> r.algorithm().equals(algorithm)).toList();
            if (group.isEmpty()) continue;
            long invalid = group.stream().filter(r -> !r.feasible()).count();
            System.out.printf("%-10s | solutions=%d | feasible=%d | runtime(sum/first reported)=%,.2f ms%n",
                    algorithm, group.size(), group.size() - invalid, group.get(0).runtimeMs());
            if (!algorithm.equals("NSGA_III")) printObjectives(group.get(0));
        }
        System.out.printf("NSGA-III generations completed: %d/%d%n",
                nsgaResult.generationsCompleted(), generations);
        System.out.println("CSV: " + csv.toAbsolutePath());
        System.out.println("NOTE: PSO/MOEA-D are documented discrete adaptations; this is not an exact reproduction of the authors' implementations.");
    }

    private static void add(List<Row> rows, String name, int index, PlacementSolution solution,
                            double runtimeMs, Dataset dataset, ObjectiveEvaluator evaluator,
                            ConstraintValidator validator) {
        boolean feasible = validator.isFeasible(dataset, solution);
        ObjectiveValues values = evaluator.evaluate(dataset, solution);
        rows.add(new Row(name, index, values, feasible, runtimeMs));
    }

    private static void printObjectives(Row row) {
        ObjectiveValues v = row.objectives();
        System.out.printf("  activePM=%.0f | replicaDistance=%.2f | degradation=%.0f | feasible=%s%n",
                v.activePhysicalMachines(), v.totalReplicaDistance(),
                v.performanceDegradationCount(), row.feasible());
    }

    private static void writeCsv(Path path, List<Row> rows) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path)) {
            writer.write("algorithm,solution_index,active_pms,replica_distance,degradation_count,feasible,runtime_ms\n");
            for (Row row : rows) {
                ObjectiveValues v = row.objectives();
                writer.write(String.format(java.util.Locale.ROOT, "%s,%d,%.0f,%.6f,%.0f,%s,%.3f%n",
                        row.algorithm(), row.solutionIndex(), v.activePhysicalMachines(),
                        v.totalReplicaDistance(), v.performanceDegradationCount(),
                        row.feasible(), row.runtimeMs()));
            }
        }
    }

    private static int arg(String[] args, int index, int fallback) {
        return args.length > index ? Integer.parseInt(args[index]) : fallback;
    }

    private static double millis(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }
}
