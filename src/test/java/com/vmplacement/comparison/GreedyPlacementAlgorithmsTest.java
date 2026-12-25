package com.vmplacement.comparison;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GreedyPlacementAlgorithmsTest {
    @Test
    void allGreedyStrategiesProduceFeasibleScenario1Placements() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 2026L));
        ConstraintValidator validator = new ConstraintValidator();

        for (GreedyPlacementAlgorithms.Strategy strategy : GreedyPlacementAlgorithms.Strategy.values()) {
            PlacementSolution solution = GreedyPlacementAlgorithms.solve(dataset, strategy);
            assertTrue(validator.isFeasible(dataset, solution), strategy.name());
            assertEquals(dataset.numberOfVms(), solution.size());
        }
    }
}
