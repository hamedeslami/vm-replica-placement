package com.vmplacement.comparison;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GreedyPlacementAlgorithmsTest {
    @Test
    void allGreedyStrategiesProduceDeterministicFeasibleScenario1Placements() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 2026L));
        ConstraintValidator validator = new ConstraintValidator();

        for (GreedyPlacementAlgorithms.Strategy strategy : GreedyPlacementAlgorithms.Strategy.values()) {
            PlacementSolution first = GreedyPlacementAlgorithms.solve(dataset, strategy);
            PlacementSolution second = GreedyPlacementAlgorithms.solve(dataset, strategy);

            assertTrue(validator.isFeasible(dataset, first), strategy.name());
            assertArrayEquals(first.toArray(), second.toArray(), strategy.name() + " must be deterministic");
            assertEquals(dataset.numberOfVms(), first.size());
        }
    }
}
