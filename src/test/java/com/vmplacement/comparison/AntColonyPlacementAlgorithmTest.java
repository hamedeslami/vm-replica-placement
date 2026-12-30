package com.vmplacement.comparison;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AntColonyPlacementAlgorithmTest {

    @Test
    void acoReturnsFeasibleNondominatedFrontAndIsDeterministic() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261230L));
        AntColonyPlacementAlgorithm algorithm = new AntColonyPlacementAlgorithm();

        MetaheuristicPlacementResult first = algorithm.optimize(dataset, 12, 8, 31415L);
        MetaheuristicPlacementResult second = algorithm.optimize(dataset, 12, 8, 31415L);
        ConstraintValidator validator = new ConstraintValidator();

        assertFalse(first.paretoFront().isEmpty());
        assertEquals(8, first.finalPopulationSize());
        assertTrue(first.uniqueFinalPlacements() >= 1);
        assertTrue(first.uniqueFinalPlacements() <= 8);
        assertEquals(first.paretoFront().size(), second.paretoFront().size());

        for (int i = 0; i < first.paretoFront().size(); i++) {
            var result = first.paretoFront().get(i);
            assertTrue(validator.isFeasible(dataset, result.solution()));
            assertArrayEquals(result.solution().toArray(),
                    second.paretoFront().get(i).solution().toArray());
            for (int j = 0; j < first.paretoFront().size(); j++) {
                if (i == j) continue;
                assertFalse(AntColonyPlacementAlgorithm.dominates(
                        first.paretoFront().get(j).objectives().toArray(),
                        result.objectives().toArray()),
                        "ACO archive must be non-dominated on active objectives");
            }
        }
    }

    @Test
    void acoSupportsZeroGenerationsUsingFeasibleInitialColony() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261230L));

        MetaheuristicPlacementResult result =
                new AntColonyPlacementAlgorithm().optimize(dataset, 0, 6, 2718L);

        assertEquals(6, result.finalPopulationSize());
        assertFalse(result.paretoFront().isEmpty());
        for (var entry : result.paretoFront()) {
            assertTrue(new ConstraintValidator().isFeasible(dataset, entry.solution()));
        }
    }

    @Test
    void acoRejectsInvalidConfiguration() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261230L));
        AntColonyPlacementAlgorithm algorithm = new AntColonyPlacementAlgorithm();

        assertThrows(IllegalArgumentException.class,
                () -> algorithm.optimize(dataset, -1, 8, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> algorithm.optimize(dataset, 1, 1, 1L));
    }
}
