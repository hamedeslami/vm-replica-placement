package com.vmplacement.objectives;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

/** Minimizes the sum of host-to-host distances for every primary/replica pair. */
public final class ReplicaDistanceObjective implements ObjectiveFunction {
    @Override
    public double evaluate(Dataset dataset, PlacementSolution solution) {
        ObjectiveValidation.requireCompletePlacement(dataset, solution);

        double totalDistance = 0.0;
        for (var mapping : dataset.replicaMappings()) {
            int primaryHost = solution.getHost(mapping.primaryVmId());
            for (int replicaVmId : mapping.replicaVmIds()) {
                int replicaHost = solution.getHost(replicaVmId);
                totalDistance += dataset.distance(primaryHost, replicaHost);
            }
        }
        return totalDistance;
    }
}
