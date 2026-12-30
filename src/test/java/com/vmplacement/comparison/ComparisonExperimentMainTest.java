package com.vmplacement.comparison;

import com.vmplacement.objectives.ObjectiveValues;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ComparisonExperimentMainTest {
    @Test
    void allEvolutionaryAlgorithmsReportTheTwoObjectiveSelectionPolicy() {
        String expected = "PARETO_FRONT_MIN_MAX_NORMALIZED_SUM_2_OBJECTIVES";

        assertEquals(expected, ComparisonExperimentMain.selectionPolicy("PSO"));
        assertEquals(expected, ComparisonExperimentMain.selectionPolicy("MOEA_D"));
        assertEquals(expected, ComparisonExperimentMain.selectionPolicy("NSGA_III"));
        assertEquals("NOT_APPLICABLE_SINGLE_BASELINE",
                ComparisonExperimentMain.selectionPolicy("FIRST_FIT"));
    }

    @Test
    void balancedSelectionChoosesNormalizedCompromise() {
        List<ObjectiveValues> front = List.of(
                new ObjectiveValues(10, 300, 0),
                new ObjectiveValues(20, 100, 10),
                new ObjectiveValues(19, 101, 0)
        );

        // The third value deliberately conflicts with the two-objective compromise.
        assertEquals(2, ComparisonExperimentMain.selectBalancedIndex(front));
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

    @Test
    void comparisonCsvIncludesRepairDiagnosticsAndConsistentColumnCounts() throws Exception {
        Path csv = Files.createTempFile("vm-placement-comparison", ".csv");
        try {
            ComparisonExperimentMain.main(new String[]{
                    "2", "4", "2026", "20", "50", "100", csv.toString()
            });

            List<String> lines = Files.readAllLines(csv);
            assertTrue(lines.size() > 1);
            String[] header = lines.get(0).split(",", -1);
            assertTrue(List.of(header).contains("repair_attempts"));
            assertTrue(List.of(header).contains("repair_pm_candidates_examined"));
            assertTrue(List.of(header).contains("repair_profile_builds"));

            for (int line = 1; line < lines.size(); line++) {
                assertEquals(header.length, lines.get(line).split(",", -1).length,
                        "CSV column count mismatch on line " + (line + 1));
            }

            String nsgaRow = lines.stream()
                    .filter(value -> value.startsWith("NSGA_III,"))
                    .findFirst()
                    .orElseThrow();
            String[] values = nsgaRow.split(",", -1);
            assertEquals("2", values[15]);
            assertEquals("8", values[23]);
        } finally {
            Files.deleteIfExists(csv);
        }
    }
}
