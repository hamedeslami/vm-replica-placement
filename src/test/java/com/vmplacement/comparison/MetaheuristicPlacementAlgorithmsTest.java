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


    @Test
    void mopsoDominanceUsesAllThreeMinimizationObjectives() {
        assertEquals(-1, MetaheuristicPlacementAlgorithms.dominance(
                new double[]{2, 4, 1}, new double[]{3, 4, 2}));
        assertEquals(1, MetaheuristicPlacementAlgorithms.dominance(
                new double[]{3, 4, 2}, new double[]{2, 4, 1}));
        assertEquals(0, MetaheuristicPlacementAlgorithms.dominance(
                new double[]{1, 5, 2}, new double[]{2, 4, 2}));
    }

    @Test
    void mopsoArchiveRejectsDominatedAndObjectiveDuplicateEntries() {
        var archive = new java.util.ArrayList<MetaheuristicPlacementAlgorithms.ArchiveEntry>();
        var first = new PlacementSolution(new int[]{0, 1});
        var dominated = new PlacementSolution(new int[]{1, 1});
        var objectiveDuplicate = new PlacementSolution(new int[]{2, 1});

        MetaheuristicPlacementAlgorithms.addToArchive(archive, first, new double[]{1, 2, 3}, 10);
        MetaheuristicPlacementAlgorithms.addToArchive(archive, dominated, new double[]{2, 3, 4}, 10);
        MetaheuristicPlacementAlgorithms.addToArchive(archive, objectiveDuplicate, new double[]{1, 2, 3}, 10);

        assertEquals(1, archive.size());
        assertArrayEquals(new int[]{0, 1}, archive.get(0).solution().toArray());
    }

    @Test
    void mopsoArchiveRemovesPreviouslyStoredDominatedEntries() {
        var archive = new java.util.ArrayList<MetaheuristicPlacementAlgorithms.ArchiveEntry>();
        MetaheuristicPlacementAlgorithms.addToArchive(archive,
                new PlacementSolution(new int[]{0, 0}), new double[]{3, 3, 3}, 10);
        MetaheuristicPlacementAlgorithms.addToArchive(archive,
                new PlacementSolution(new int[]{1, 1}), new double[]{2, 2, 2}, 10);

        assertEquals(1, archive.size());
        assertArrayEquals(new double[]{2, 2, 2}, archive.get(0).objectives());
    }

    @Test
    void mopsoArchiveRespectsCapacityAndCrowdingPreservesBoundaryPoints() {
        var archive = new java.util.ArrayList<MetaheuristicPlacementAlgorithms.ArchiveEntry>();
        double[][] points = {
                {0, 4, 4}, {1, 3, 3}, {2, 2, 2}, {3, 1, 1}, {4, 0, 0}
        };
        for (int i = 0; i < points.length; i++) {
            MetaheuristicPlacementAlgorithms.addToArchive(
                    archive, new PlacementSolution(new int[]{i, 0}), points[i], 3);
        }

        assertEquals(3, archive.size());
        double[] distances = MetaheuristicPlacementAlgorithms.crowdingDistances(archive);
        assertTrue(java.util.Arrays.stream(distances).anyMatch(Double::isInfinite));
    }

    @Test
    void mopsoLeaderSelectionFavorsCrowdednessBoundaries() {
        var archive = new java.util.ArrayList<MetaheuristicPlacementAlgorithms.ArchiveEntry>();
        double[][] points = {{0, 4, 4}, {1, 3, 3}, {2, 2, 2}, {3, 1, 1}, {4, 0, 0}};
        for (int i = 0; i < points.length; i++) {
            archive.add(new MetaheuristicPlacementAlgorithms.ArchiveEntry(
                    new PlacementSolution(new int[]{i, 0}), points[i]));
        }

        var random = new java.util.Random(123L);
        int boundarySelections = 0;
        for (int i = 0; i < 200; i++) {
            int[] selected = MetaheuristicPlacementAlgorithms.selectLeader(archive, random)
                    .solution().toArray();
            if (selected[0] == 0 || selected[0] == 4) boundarySelections++;
        }
        assertTrue(boundarySelections > 100,
                "Crowding-distance tournament should favor objective-space boundary solutions");
    }

    @Test
    void mopsoPersonalBestUpdateRespectsParetoDominance() {
        assertTrue(MetaheuristicPlacementAlgorithms.shouldUpdatePersonalBest(-1, new java.util.Random(1)));
        assertFalse(MetaheuristicPlacementAlgorithms.shouldUpdatePersonalBest(1, new java.util.Random(1)));

        var expectedRandom = new java.util.Random(42);
        var actualRandom = new java.util.Random(42);
        assertEquals(expectedRandom.nextBoolean(),
                MetaheuristicPlacementAlgorithms.shouldUpdatePersonalBest(0, actualRandom));
    }


    @Test
    void moeadGeneratesThreeObjectiveSimplexWeights() {
        double[][] weights = MetaheuristicPlacementAlgorithms.simplexWeights(25);

        assertEquals(28, weights.length);
        for (double[] weight : weights) {
            assertEquals(1.0, weight[0] + weight[1] + weight[2], 1e-12);
            for (double component : weight) {
                assertTrue(component >= 0.0 && component <= 1.0);
            }
        }
        assertTrue(java.util.Arrays.stream(weights).anyMatch(w -> w[0] == 1.0));
        assertTrue(java.util.Arrays.stream(weights).anyMatch(w -> w[1] == 1.0));
        assertTrue(java.util.Arrays.stream(weights).anyMatch(w -> w[2] == 1.0));
    }

    @Test
    void moeadBuildsEuclideanNeighborhoodsIncludingSelf() {
        double[][] weights = MetaheuristicPlacementAlgorithms.simplexWeights(10);
        int[][] neighborhoods = MetaheuristicPlacementAlgorithms.buildNeighborhoods(weights, 4);

        assertEquals(weights.length, neighborhoods.length);
        for (int i = 0; i < neighborhoods.length; i++) {
            assertEquals(4, neighborhoods[i].length);
            assertEquals(i, neighborhoods[i][0]);
            assertEquals(4, java.util.Arrays.stream(neighborhoods[i]).distinct().count());
        }
    }

    @Test
    void moeadTchebycheffUsesAllObjectivesAndNormalization() {
        double[] ideal = {10, 100, 0};
        double[] nadir = {20, 300, 10};
        double[] weights = {0.5, 0.25, 0.25};

        double scoreA = MetaheuristicPlacementAlgorithms.tchebycheff(
                new double[]{15, 150, 5}, weights, ideal, nadir);
        double scoreB = MetaheuristicPlacementAlgorithms.tchebycheff(
                new double[]{15, 150, 10}, weights, ideal, nadir);

        assertTrue(scoreB > scoreA);
    }

    @Test
    void moeadReturnsFeasibleScenario1Placement() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        PlacementSolution result = MetaheuristicPlacementAlgorithms.moead(dataset, 12, 25, 9876L);

        assertTrue(new ConstraintValidator().isFeasible(dataset, result));
        assertEquals(dataset.numberOfVms(), result.size());
    }

    @Test
    void moeadIsDeterministicForSameSeedAndConfiguration() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        PlacementSolution first = MetaheuristicPlacementAlgorithms.moead(dataset, 8, 12, 456L);
        PlacementSolution second = MetaheuristicPlacementAlgorithms.moead(dataset, 8, 12, 456L);

        assertArrayEquals(first.toArray(), second.toArray());
    }

    @Test
    void moeadRejectsInvalidConfiguration() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(20, 50, 0.25, 100.0, 20261225L));

        assertThrows(IllegalArgumentException.class,
                () -> MetaheuristicPlacementAlgorithms.moead(dataset, -1, 10, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> MetaheuristicPlacementAlgorithms.moead(dataset, 1, 2, 1L));
    }

}
