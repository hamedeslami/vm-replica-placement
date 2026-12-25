package com.vmplacement.comparison;

import com.vmplacement.algorithm.SolutionResult;
import java.util.List;

/** Immutable non-dominated result set and final-search diversity diagnostics. */
public record MetaheuristicPlacementResult(
        List<SolutionResult> paretoFront,
        int finalPopulationSize,
        int uniqueFinalPlacements,
        int uniqueFinalObjectiveVectors
) {
    public MetaheuristicPlacementResult {
        paretoFront = List.copyOf(paretoFront);
        if (finalPopulationSize < 0 || uniqueFinalPlacements < 0
                || uniqueFinalObjectiveVectors < 0
                || uniqueFinalPlacements > finalPopulationSize
                || uniqueFinalObjectiveVectors > finalPopulationSize) {
            throw new IllegalArgumentException("Invalid metaheuristic result diagnostics");
        }
    }
}
