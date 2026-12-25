package com.vmplacement.comparison;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

public interface ComparisonAlgorithm {
    String name();
    PlacementSolution solve(Dataset dataset, int generations, int populationSize, long seed);
}
