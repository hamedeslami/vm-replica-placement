package com.vmplacement.algorithm;

import java.util.List;

public record OptimizationResult(List<SolutionResult> paretoFront, int generationsCompleted) {
    public OptimizationResult {
        paretoFront = List.copyOf(paretoFront);
    }
}
