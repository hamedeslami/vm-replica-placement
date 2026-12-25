package com.vmplacement;

import com.vmplacement.constraints.*;
import com.vmplacement.algorithm.*;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.*;
import com.vmplacement.objectives.ObjectiveEvaluator;
import com.vmplacement.objectives.ObjectiveValues;

import java.util.Arrays;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(
                        20,       // M: primary VMs
                        50,       // N: PMs
                        0.25,     // R / M
                        100.0,    // Explicit distance upper bound; not specified by the paper
                        42L       // reproducible seed
                )
        );

        int[] genes = new int[dataset.numberOfVms()];
        Arrays.fill(genes, 0); // intentionally infeasible starting point
        PlacementSolution initial = new PlacementSolution(genes);

        ConstraintValidator validator = new ConstraintValidator();
        System.out.println("Initial feasible: " + validator.isFeasible(dataset, initial));
        System.out.println("Initial violations: " + validator.validate(dataset, initial).size());

        SolutionRepair repair = new SolutionRepair(validator);
        PlacementSolution result = repair.repair(dataset, initial);

        System.out.println("Repaired feasible: " + validator.isFeasible(dataset, result));
        System.out.println("M=" + dataset.numberOfPrimaryVms()
                + ", R=" + dataset.numberOfReplicas()
                + ", T=" + dataset.numberOfVms()
                + ", N=" + dataset.numberOfPms());
        System.out.println("Placement: " + result);

        ObjectiveValues objectives = new ObjectiveEvaluator().evaluate(dataset, result);
        System.out.println("Objectives (minimize):");
        System.out.println("  Active PMs: " + objectives.activePhysicalMachines());
        System.out.println("  Replica distance: " + objectives.totalReplicaDistance());
        System.out.println("  Performance degradation count: " + objectives.performanceDegradationCount());

        System.out.println("\nRunning NSGA-III...");
        NSGA3Config config = new NSGA3Config(
                25, 4000, 6, 0.9,
                1.0 / dataset.numberOfVms(), 20.0,
                100, 2026L
        );
        OptimizationResult optimization = new NSGA3Optimizer(dataset, config).optimize();
        System.out.println("Generations completed: " + optimization.generationsCompleted());
        System.out.println("Non-dominated solutions: " + optimization.paretoFront().size());
        for (int i = 0; i < Math.min(5, optimization.paretoFront().size()); i++) {
            SolutionResult item = optimization.paretoFront().get(i);
            System.out.println("  " + (i + 1) + ") " + item.objectives()
                    + " | placement=" + item.solution());
        }
    }
}
