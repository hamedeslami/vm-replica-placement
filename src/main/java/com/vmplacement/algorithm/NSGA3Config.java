package com.vmplacement.algorithm;

/** Explicit algorithm parameters. Values not specified by the paper are configurable. */
public record NSGA3Config(
        int populationSize,
        int generations,
        int referenceDivisions,
        double crossoverProbability,
        double mutationProbability,
        double mutationDistributionIndex,
        int initializationAttempts,
        long seed
) {
    public NSGA3Config {
        if (populationSize < 4) throw new IllegalArgumentException("Population size must be >= 4");
        if (generations < 1) throw new IllegalArgumentException("Generations must be >= 1");
        if (referenceDivisions < 1) throw new IllegalArgumentException("Reference divisions must be >= 1");
        if (crossoverProbability < 0 || crossoverProbability > 1) throw new IllegalArgumentException("Crossover probability must be in [0,1]");
        if (mutationProbability < 0 || mutationProbability > 1) throw new IllegalArgumentException("Mutation probability must be in [0,1]");
        if (mutationDistributionIndex <= 0) throw new IllegalArgumentException("Mutation distribution index must be > 0");
        if (initializationAttempts < 1) throw new IllegalArgumentException("Initialization attempts must be >= 1");
    }

    public static NSGA3Config defaults(int chromosomeLength, long seed) {
        return new NSGA3Config(25, 100, 6, 0.9,
                1.0 / chromosomeLength, 20.0, 100, seed);
    }
}
