package com.vmplacement.algorithm;

import com.vmplacement.model.PlacementSolution;
import com.vmplacement.objectives.ObjectiveValues;

/** An immutable snapshot of a non-dominated placement and its objective vector. */
public record SolutionResult(PlacementSolution solution, ObjectiveValues objectives) {
    public SolutionResult {
        solution = solution.copy();
    }

    @Override
    public PlacementSolution solution() {
        return solution.copy();
    }
}
