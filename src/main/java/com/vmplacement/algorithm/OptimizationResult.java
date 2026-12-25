package com.vmplacement.algorithm;

import java.util.List;

/** Final NSGA-III population and objective-space diversity diagnostics. */
public record OptimizationResult(
        List<SolutionResult> paretoFront,
        int generationsCompleted,
        int finalPopulationSize,
        int uniqueFinalPlacements,
        int uniqueFinalObjectiveVectors
) {
    public OptimizationResult {
        paretoFront = List.copyOf(paretoFront);
        if (generationsCompleted < 0 || finalPopulationSize < 0
                || uniqueFinalPlacements < 0 || uniqueFinalObjectiveVectors < 0
                || uniqueFinalPlacements > finalPopulationSize
                || uniqueFinalObjectiveVectors > finalPopulationSize) {
            throw new IllegalArgumentException("Invalid optimization diagnostics");
        }
    }

    /** Backward-compatible constructor for callers without population diagnostics. */
    public OptimizationResult(List<SolutionResult> paretoFront, int generationsCompleted) {
        this(paretoFront, generationsCompleted, paretoFront.size(), paretoFront.size(), paretoFront.size());
    }
}
