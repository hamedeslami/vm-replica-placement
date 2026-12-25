package com.vmplacement.algorithm;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class NSGA3MathTest {
    @Test void dominanceRequiresNoWorseInEveryObjectiveAndStrictlyBetterInOne() {
        assertTrue(NSGA3Math.dominates(new double[]{1, 2, 3}, new double[]{1, 3, 3}));
        assertFalse(NSGA3Math.dominates(new double[]{1, 2, 3}, new double[]{1, 2, 3}));
        assertFalse(NSGA3Math.dominates(new double[]{1, 4, 2}, new double[]{2, 3, 2}));
    }

    @Test void nonDominatedSortingProducesExpectedFrontsAndKeepsDuplicatesTogether() {
        List<double[]> points = List.of(
                new double[]{1, 4}, // front 0
                new double[]{2, 3}, // front 0
                new double[]{3, 4}, // front 1
                new double[]{4, 5}, // front 2
                new double[]{1, 4}  // duplicate of point 0, front 0
        );
        List<List<Integer>> fronts = NSGA3Math.nonDominatedSort(points);
        assertEquals(List.of(0, 1, 4), fronts.get(0));
        assertEquals(List.of(2), fronts.get(1));
        assertEquals(List.of(3), fronts.get(2));
    }

    @Test void referenceDirectionsAreOnSimplexAndHaveExpectedCount() {
        List<double[]> directions = NSGA3Math.generateReferenceDirections(3, 2);
        assertEquals(6, directions.size()); // C(H+M-1, M-1) = C(4,2)
        for (double[] d : directions) {
            assertEquals(1.0, Arrays.stream(d).sum(), 1e-12);
            for (double x : d) assertTrue(x >= 0 && x <= 1);
        }
    }

    @Test void perpendicularDistanceMatchesHandCalculation() {
        // Distance from (1,1) to the ray x-axis is exactly 1.
        assertEquals(1.0, NSGA3Math.perpendicularDistance(new double[]{1, 1}, new double[]{1, 0}), 1e-12);
    }

    @Test void nichingChoosesNearestWhenNicheIsEmptyAndBalancesCounts() {
        int[] counts = {0, 1};
        List<NSGA3Math.NicheCandidate> candidates = List.of(
                new NSGA3Math.NicheCandidate(10, 0, 0.8),
                new NSGA3Math.NicheCandidate(11, 0, 0.2),
                new NSGA3Math.NicheCandidate(12, 1, 0.1)
        );
        List<Integer> chosen = NSGA3Math.selectByNiching(candidates, counts, 2, new Random(7));
        assertEquals(2, chosen.size());
        assertTrue(chosen.contains(11)); // nearest in initially empty niche 0
        assertEquals(0, counts[0]); // caller's counts are not mutated
        assertEquals(1, counts[1]);
    }

    @Test void rejectsNonFiniteObjectivesAndInvalidReferenceDirections() {
        assertThrows(IllegalArgumentException.class,
                () -> NSGA3Math.dominates(new double[]{Double.NaN}, new double[]{1}));
        assertThrows(IllegalArgumentException.class,
                () -> NSGA3Math.perpendicularDistance(new double[]{1, 2}, new double[]{0, 0}));
    }
}
