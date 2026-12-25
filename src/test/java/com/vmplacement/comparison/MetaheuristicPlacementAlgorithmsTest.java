package com.vmplacement.comparison;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MetaheuristicPlacementAlgorithmsTest {

    @Test
    void mopsoReturnsFeasibleScenario1Placement() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        PlacementSolution result = MetaheuristicPlacementAlgorithms.pso(dataset, 20, 20, 12345L);

        assertTrue(new ConstraintValidator().isFeasible(dataset, result));
        assertEquals(dataset.numberOfVms(), result.size());
    }

    @Test
    void mopsoIsDeterministicForSameSeedAndConfiguration() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        PlacementSolution first = MetaheuristicPlacementAlgorithms.pso(dataset, 15, 16, 77L);
        PlacementSolution second = MetaheuristicPlacementAlgorithms.pso(dataset, 15, 16, 77L);

        assertArrayEquals(first.toArray(), second.toArray());
    }

    @Test
    void mopsoCanReturnFeasibleInitialArchiveMemberWhenGenerationCountIsZero() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        PlacementSolution result = MetaheuristicPlacementAlgorithms.pso(dataset, 0, 8, 99L);

        assertTrue(new ConstraintValidator().isFeasible(dataset, result));
    }

    @Test
    void mopsoRejectsInvalidConfiguration() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        assertThrows(IllegalArgumentException.class,
                () -> MetaheuristicPlacementAlgorithms.pso(dataset, -1, 8, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> MetaheuristicPlacementAlgorithms.pso(dataset, 1, 1, 1L));
    }
}
