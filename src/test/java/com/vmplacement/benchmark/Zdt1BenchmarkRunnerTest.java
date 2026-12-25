package com.vmplacement.benchmark;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Zdt1BenchmarkRunnerTest {
    @Test
    void deterministicAndProducesValidNonDominatedApproximation() {
        Zdt1BenchmarkResult a =
            new Zdt1BenchmarkRunner(10, 40, 60, 39, 1234L).run();

        Zdt1BenchmarkResult b =
            new Zdt1BenchmarkRunner(10, 40, 60, 39, 1234L).run();

            System.out.printf(
    "IGD: %.8f | Hypervolume: %.8f | Pareto size: %d%n",
    a.igd(),
    a.hypervolume(),
    a.paretoFront().size()
);

        assertEquals(a.paretoFront().size(), b.paretoFront().size());
        assertEquals(a.igd(), b.igd(), 1e-12);
        assertEquals(a.hypervolume(), b.hypervolume(), 1e-12);

        assertTrue(a.igd() >= 0 && Double.isFinite(a.igd()));
        assertTrue(a.hypervolume() >= 0 && Double.isFinite(a.hypervolume()));

        for (double[] point : a.paretoFront()) {
            assertEquals(2, point.length);
            assertTrue(Double.isFinite(point[0]));
            assertTrue(Double.isFinite(point[1]));

            assertTrue(point[0] >= 0 && point[0] <= 1);
            assertTrue(point[1] >= 0 && point[1] <= 10);
        }
    }

    @Test
    void hypervolume2dCalculatesCorrectAreaAndIgnoresDominatedPoints() {
        List<double[]> points = List.of(
            new double[]{0.2, 0.8},
            new double[]{0.5, 0.4},
            new double[]{0.3, 0.9} // dominated
        );

        double result = Zdt1BenchmarkRunner.hypervolume2d(
            points,
            1.0,
            1.0
        );

        assertEquals(0.36, result, 1e-12);
    }

    @Test
    void longerRunReportsConvergenceMetrics() {
        Zdt1BenchmarkResult result =
            new Zdt1BenchmarkRunner(10, 100, 500, 99, 1234L).run();

        System.out.printf(
            "Long Run | IGD: %.8f | Hypervolume: %.8f | Pareto size: %d%n",
            result.igd(),
            result.hypervolume(),
            result.paretoFront().size()
        );

        assertTrue(Double.isFinite(result.igd()));
        assertTrue(Double.isFinite(result.hypervolume()));
    }
}
