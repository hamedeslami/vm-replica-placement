
package com.vmplacement;

import com.vmplacement.algorithm.NSGA3Config;
import com.vmplacement.algorithm.NSGA3Optimizer;
import com.vmplacement.algorithm.OptimizationResult;
import com.vmplacement.algorithm.SolutionResult;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.simulation.CloudSimRunner;
import com.vmplacement.simulation.SimulationResult;

import com.vmplacement.export.CsvExporter;
import java.io.IOException;
import java.nio.file.Path;


public final class CloudSimExperimentMain {

    private CloudSimExperimentMain() {}

        public static void main(String[] args) throws IOException {


        int primaryVms = 20;
        int physicalMachines = 10;
        double replicaRatio = 0.25;
        double maxDistance = 100.0;
        int generations = 10;
        int populationSize = 25;
        long seed = 2026L;

        System.out.println("Generating dataset...");

        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(
                        primaryVms,
                        physicalMachines,
                        replicaRatio,
                        maxDistance,
                        seed
                )
        );

        System.out.printf(
                "Dataset: Primary=%d, Replicas=%d, Total=%d, PMs=%d%n",
                dataset.numberOfPrimaryVms(),
                dataset.numberOfReplicas(),
                dataset.numberOfVms(),
                dataset.numberOfPms()
        );

        System.out.println("Running NSGA-III...");

        NSGA3Config config = new NSGA3Config(
                populationSize,
                generations,
                6,
                0.9,
                1.0 / dataset.numberOfVms(),
                20.0,
                100,
                seed
        );

        OptimizationResult optimizationResult =
                new NSGA3Optimizer(dataset, config).optimize();

        System.out.printf(
                "Pareto solutions: %d%n",
                optimizationResult.paretoFront().size()
        );

        if (optimizationResult.paretoFront().isEmpty()) {
            throw new IllegalStateException("NSGA-III returned an empty Pareto front");
        }

        // Initial experiment: choose the first Pareto solution.
        SolutionResult selected =
                optimizationResult.paretoFront().get(0);
        
                Path replicaCsvPath = Path.of(
                        "results",
                        "replica-placement-results.csv"
                );

                CsvExporter.exportReplicaPlacement(
                        dataset,
                        selected.solution(),
                        "NSGA-III",
                        replicaCsvPath
                );


        System.out.println("Selected objectives: " + selected.objectives());
        System.out.println("Starting CloudSim...");

        CloudSimRunner runner = new CloudSimRunner();

        SimulationResult result = runner.run(
                dataset,
                selected.solution()
        );

        System.out.println("\n========== CLOUDSIM RESULT ==========");
        System.out.println("Submitted VMs: " + result.submittedVmCount());
        System.out.println("Created VMs: " + result.createdVmCount());
        System.out.println("Finished Cloudlets: " + result.finishedCloudletCount());
        System.out.printf(
                "Simulation time: %.2f seconds%n",
                result.simulationTimeSeconds()
        );

        long placementMismatches = result.vmResults()
                .stream()
                .filter(vm -> vm.expectedHostId() != vm.actualHostId())
                .count();

        System.out.println("Placement mismatches: " + placementMismatches);

        System.out.println("=====================================");
    }
}
