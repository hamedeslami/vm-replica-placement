package com.vmplacement.simulation;

import com.vmplacement.algorithm.NSGA3Config;
import com.vmplacement.algorithm.NSGA3Optimizer;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

/** Small end-to-end example: NSGA-III placement followed by CloudSim execution. */
public final class CloudSimDemoMain {
    private CloudSimDemoMain() {}

    public static void main(String[] args) {
        Dataset dataset = DatasetGenerator.generate(new DatasetGenerator.Config(
                8, 12, 0.25, 100.0, 42L));

        NSGA3Config config = new NSGA3Config(
                25, 20, 6, 0.9, 1.0 / dataset.numberOfVms(), 20.0, 100, 42L);
        PlacementSolution placement = new NSGA3Optimizer(dataset, config)
                .optimize().paretoFront().getFirst().solution();

        SimulationResult result = new CloudSimRunner().run(dataset, placement, 10_000);
        System.out.println("CloudSim Plus run completed");
        System.out.printf("Simulation time: %.2f seconds%n", result.simulationTimeSeconds());
        System.out.printf("VMs created: %d / %d%n", result.createdVmCount(), result.submittedVmCount());
        System.out.printf("Cloudlets finished: %d%n", result.finishedCloudletCount());
        result.vmResults().forEach(row -> System.out.printf(
                "VM %d | expected Host %d | actual Host %d | start %.2f | finish %.2f%n",
                row.vmId(), row.expectedHostId(), row.actualHostId(),
                row.startTime(), row.finishTime()));
    }
}
