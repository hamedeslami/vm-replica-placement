package com.vmplacement.algorithm;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.model.*;
import com.vmplacement.objectives.ObjectiveValues;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NSGA3OptimizerTest {
    private Dataset dataset() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 3.0, 1),
                new PhysicalMachine(1, 8_000, 8, 2.0, 2),
                new PhysicalMachine(2, 8_000, 8, 3.5, 3),
                new PhysicalMachine(3, 8_000, 8, 2.5, 4),
                new PhysicalMachine(4, 8_000, 8, 3.2, 5),
                new PhysicalMachine(5, 8_000, 8, 2.8, 6)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 1_000, 2, 1),
                new VirtualMachine(1, 1_000, 2, 1),
                new VirtualMachine(2, 1_000, 2, 1),
                new VirtualMachine(3, 1_000, 2, 1)
        );
        return new Dataset(pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2)), new VmReplicaMapping(1, List.of(3))),
                new double[][]{
                        {0, 2, 5, 8, 3, 7},
                        {2, 0, 4, 6, 5, 3},
                        {5, 4, 0, 2, 6, 4},
                        {8, 6, 2, 0, 7, 5},
                        {3, 5, 6, 7, 0, 2},
                        {7, 3, 4, 5, 2, 0}
                });
    }


    @Test
    void removesDuplicateObjectiveVectorsFromReportedParetoFront() {
        ObjectiveValues objectives = new ObjectiveValues(3, 12.5, 0);
        List<SolutionResult> candidates = List.of(
                new SolutionResult(new PlacementSolution(new int[]{0, 1, 2, 3}), objectives),
                new SolutionResult(new PlacementSolution(new int[]{1, 0, 3, 2}), objectives),
                new SolutionResult(new PlacementSolution(new int[]{2, 3, 0, 1}), new ObjectiveValues(2, 15, 0))
        );

        List<SolutionResult> distinct = NSGA3Optimizer.distinctByObjectives(candidates);

        assertEquals(2, distinct.size());
        assertEquals(objectives, distinct.get(0).objectives());
        assertEquals(new ObjectiveValues(2, 15, 0), distinct.get(1).objectives());
    }

    @Test
    void usesTwoDimensionalReferenceDirectionsForStrictHardwareExperiment() {
        List<double[]> directions = NSGA3Math.generateReferenceDirections(2, 6);
        assertEquals(7, directions.size());
        assertTrue(directions.stream().allMatch(direction -> direction.length == 2));
    }

    @Test
    void returnsNonEmptyFeasibleParetoFront() {
        Dataset dataset = dataset();
        NSGA3Config config = new NSGA3Config(12, 8, 3, 0.9, 0.25, 20, 100, 1234L);
        List<Integer> completedGenerations = new java.util.ArrayList<>();
        NSGA3Optimizer optimizer = new NSGA3Optimizer(dataset, config);
        OptimizationResult result = optimizer.optimize(completedGenerations::add);

        assertEquals(8, completedGenerations.size());
        for (int generation = 0; generation < 8; generation++) {
            assertEquals(generation + 1, completedGenerations.get(generation));
        }
        NSGA3Optimizer.RepairDiagnostics diagnostics = optimizer.repairDiagnostics();
        assertEquals(12L * 8L, diagnostics.repairCalls());
        assertTrue(diagnostics.failedRepairs() >= diagnostics.fallbackPlacements());
        assertTrue(diagnostics.profileBuilds() <= 1);
        assertTrue(diagnostics.invalidVmsFlagged() >= 0);
        assertTrue(diagnostics.pmCandidatesExamined() >= 0);

        assertFalse(result.paretoFront().isEmpty());
        assertEquals(8, result.generationsCompleted());
        assertEquals(12, result.finalPopulationSize());
        assertTrue(result.uniqueFinalPlacements() >= 1 && result.uniqueFinalPlacements() <= 12);
        assertTrue(result.uniqueFinalObjectiveVectors() >= 1
                && result.uniqueFinalObjectiveVectors() <= result.uniqueFinalPlacements());
        ConstraintValidator validator = new ConstraintValidator();
        for (SolutionResult item : result.paretoFront()) {
            assertTrue(validator.isFeasible(dataset, item.solution()));
            assertEquals(3, item.objectives().toArray().length);
        }
        // No member of the returned first front may dominate another member.
        for (int i = 0; i < result.paretoFront().size(); i++) {
            for (int j = 0; j < result.paretoFront().size(); j++) {
                if (i == j) continue;
                assertFalse(NSGA3Math.dominates(
                        java.util.Arrays.copyOf(result.paretoFront().get(i).objectives().toArray(), 2),
                        java.util.Arrays.copyOf(result.paretoFront().get(j).objectives().toArray(), 2)),
                        "Returned front must be non-dominated in the two optimized objectives");
            }
        }
    }
}
