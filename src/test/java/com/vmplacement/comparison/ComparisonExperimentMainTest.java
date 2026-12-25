package com.vmplacement.comparison;

import com.vmplacement.objectives.ObjectiveValues;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ComparisonExperimentMainTest {
    @Test
    void balancedSelectionChoosesNormalizedCompromise() {
        List<ObjectiveValues> front = List.of(
                new ObjectiveValues(10, 300, 10),
                new ObjectiveValues(20, 100, 0),
                new ObjectiveValues(15, 200, 5)
        );

        assertEquals(1, ComparisonExperimentMain.selectBalancedIndex(front));
    }

    @Test
    void balancedSelectionIgnoresObjectivesWithZeroRange() {
        List<ObjectiveValues> front = List.of(
                new ObjectiveValues(10, 100, 0),
                new ObjectiveValues(20, 100, 0),
                new ObjectiveValues(15, 100, 0)
        );

        assertEquals(0, ComparisonExperimentMain.selectBalancedIndex(front));
    }

    @Test
    void balancedSelectionRejectsEmptyFront() {
        assertThrows(IllegalArgumentException.class,
                () -> ComparisonExperimentMain.selectBalancedIndex(List.of()));
    }
}
