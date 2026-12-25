package com.vmplacement.objectives;

/** Objective values in the same order used by this project and NSGA-III. */
public record ObjectiveValues(
        double activePhysicalMachines,
        double totalReplicaDistance,
        double performanceDegradationCount
) {
    public double[] toArray() {
        return new double[]{
                activePhysicalMachines,
                totalReplicaDistance,
                performanceDegradationCount
        };
    }
}
