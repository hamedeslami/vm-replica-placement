package com.vmplacement;

import com.vmplacement.algorithm.NSGA3Config;
import com.vmplacement.algorithm.NSGA3Optimizer;
import com.vmplacement.algorithm.OptimizationResult;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;

/** Runs the paper-scale heterogeneous dataset with the paper's 4,000-generation setting. */
public final class PaperScaleExperimentMain {
    private PaperScaleExperimentMain() {}

    public static void main(String[] args) {
        final int primaryVms = 7_500;
        final int physicalMachines = 4_000;
        final double replicaRatio = 0.25;
        final double maxDistance = 100.0; // Explicit assumption: paper does not state the distance range.
        final int populationSize = 25;
        final int generations = args.length > 0 ? Integer.parseInt(args[0]) : 4_000;
        final long seed = 2026L;

        long started = System.nanoTime();
        System.out.println("Generating paper-scale dataset...");
        Dataset dataset = DatasetGenerator.generate(new DatasetGenerator.Config(
                primaryVms, physicalMachines, replicaRatio, maxDistance, seed));
        long datasetReady = System.nanoTime();

        System.out.printf("Dataset ready: M=%d, R=%d, T=%d, N=%d%n",
                dataset.numberOfPrimaryVms(), dataset.numberOfReplicas(),
                dataset.numberOfVms(), dataset.numberOfPms());
        System.out.printf("Dataset generation: %.2f s%n", seconds(started, datasetReady));
        System.out.println("Running NSGA-III: population=25, generations=" + generations + "...");

        NSGA3Config config = new NSGA3Config(
                populationSize, generations, 6, 0.9,
                1.0 / dataset.numberOfVms(), 20.0, 100, seed);
        long optimizationStarted = System.nanoTime();
        OptimizationResult result = new NSGA3Optimizer(dataset, config).optimize(completed -> {
            if (completed % 100 == 0 || completed == generations) {
                System.out.printf("Progress: %d/%d generations (%.1f s elapsed)%n",
                        completed, generations, seconds(optimizationStarted, System.nanoTime()));
            }
        });
        long finished = System.nanoTime();

        System.out.printf("Generations completed: %d/%d%n", result.generationsCompleted(), generations);
        System.out.printf("First-front solutions: %d%n", result.paretoFront().size());
        System.out.printf("Optimization time: %.2f s%n", seconds(datasetReady, finished));
        System.out.printf("Total time: %.2f s%n", seconds(started, finished));
        System.out.println("First-front objective vectors (active PMs, replica distance, degradation count):");
        result.paretoFront().stream().limit(10).forEach(item -> System.out.println("  " + item.objectives()));
        System.out.println("ASSUMPTIONS: maxDistance=100; PM clock rates are generator-defined and must be verified against the paper data.");
    }

    private static double seconds(long from, long to) {
        return (to - from) / 1_000_000_000.0;
    }
}
