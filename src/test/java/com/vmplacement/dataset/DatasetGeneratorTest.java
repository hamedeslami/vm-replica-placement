package com.vmplacement.dataset;

import com.vmplacement.model.Dataset;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DatasetGeneratorTest {

    @Test
    void generatesExpectedCountsAndSymmetricDistanceMatrix() {
        Dataset dataset = DatasetGenerator.generate(
                new DatasetGenerator.Config(100, 40, 0.25, 50, 1234L)
        );

        assertEquals(40, dataset.numberOfPms());
        assertEquals(100, dataset.numberOfPrimaryVms());
        assertEquals(25, dataset.numberOfReplicas());
        assertEquals(125, dataset.numberOfVms());

        for (int i = 0; i < dataset.numberOfPms(); i++) {
            assertEquals(0.0, dataset.distance(i, i));
            for (int j = 0; j < dataset.numberOfPms(); j++) {
                assertEquals(dataset.distance(i, j), dataset.distance(j, i));
                assertTrue(dataset.distance(i, j) >= 0);
                assertTrue(dataset.distance(i, j) <= 50);
            }
        }
    }

    @Test
    void rejectsScenario1DatasetWithoutAnyDistinctReplicaHostCandidate() {
        assertThrows(IllegalArgumentException.class, () -> DatasetGenerator.generate(
                new DatasetGenerator.Config(10, 1, 0.1, 50, 123L)));
    }

    @Test
    void generationIsDeterministicForSameSeed() {
        var config = new DatasetGenerator.Config(30, 15, 0.25, 80, 77L);
        Dataset first = DatasetGenerator.generate(config);
        Dataset second = DatasetGenerator.generate(config);

        assertEquals(first.numberOfVms(), second.numberOfVms());
        for (int i = 0; i < first.numberOfVms(); i++) {
            assertEquals(first.vm(i), second.vm(i));
        }
        for (int i = 0; i < first.numberOfPms(); i++) {
            for (int j = 0; j < first.numberOfPms(); j++) {
                assertEquals(first.distance(i, j), second.distance(i, j));
            }
        }
    }
}
