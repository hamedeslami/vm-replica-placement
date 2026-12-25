package com.vmplacement.objectives;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

/** Evaluates the three objectives independently; no weighted aggregation is performed. */
public final class ObjectiveEvaluator {
    private final ActivePmObjective activePm = new ActivePmObjective();
    private final ReplicaDistanceObjective distance = new ReplicaDistanceObjective();
    private final PerformanceDegradationObjective degradation = new PerformanceDegradationObjective();

    public ObjectiveValues evaluate(Dataset dataset, PlacementSolution solution) {
        return new ObjectiveValues(
                activePm.evaluate(dataset, solution),
                distance.evaluate(dataset, solution),
                degradation.evaluate(dataset, solution)
        );
    }
}
