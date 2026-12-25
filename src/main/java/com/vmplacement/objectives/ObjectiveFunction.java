package com.vmplacement.objectives;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

/** A minimization objective used by the multiobjective optimizer. */
@FunctionalInterface
public interface ObjectiveFunction {
    double evaluate(Dataset dataset, PlacementSolution solution);
}
