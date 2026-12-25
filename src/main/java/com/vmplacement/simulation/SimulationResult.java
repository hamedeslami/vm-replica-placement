package com.vmplacement.simulation;

import java.util.List;

/** Summary of one CloudSim Plus run. */
public record SimulationResult(
        double simulationTimeSeconds,
        int submittedVmCount,
        int createdVmCount,
        int finishedCloudletCount,
        List<VmExecutionResult> vmResults
) {
    public SimulationResult {
        vmResults = List.copyOf(vmResults);
    }

    public record VmExecutionResult(
            int vmId,
            int expectedHostId,
            int actualHostId,
            long cloudletId,
            double startTime,
            double finishTime,
            double cpuTime
    ) {}
}
