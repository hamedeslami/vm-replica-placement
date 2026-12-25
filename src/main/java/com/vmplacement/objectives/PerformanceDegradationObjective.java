package com.vmplacement.objectives;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

/**
 * Counts primary/replica pairs for which the replica host has a lower CPU
 * clock rate than the primary host. This is the paper's potential-degradation
 * proxy; it is not a runtime performance measurement.
 */
public final class PerformanceDegradationObjective implements ObjectiveFunction {
    @Override
    public double evaluate(Dataset dataset, PlacementSolution solution) {
        ObjectiveValidation.requireCompletePlacement(dataset, solution);

        int degradationCount = 0;
        for (var mapping : dataset.replicaMappings()) {
            int primaryHostId = solution.getHost(mapping.primaryVmId());
            double primaryClock = dataset.pm(primaryHostId).clockRateGHz();

            for (int replicaVmId : mapping.replicaVmIds()) {
                int replicaHostId = solution.getHost(replicaVmId);
                double replicaClock = dataset.pm(replicaHostId).clockRateGHz();
                if (replicaClock < primaryClock) {
                    degradationCount++;
                }
            }
        }
        return degradationCount;
    }
}
