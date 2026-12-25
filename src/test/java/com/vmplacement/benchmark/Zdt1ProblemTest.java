package com.vmplacement.benchmark;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class Zdt1ProblemTest {
    @Test void evaluatesKnownZdt1Points() {
        Zdt1Problem problem = new Zdt1Problem(3);
        assertArrayEquals(new double[]{0.0, 1.0}, problem.evaluate(new double[]{0, 0, 0}), 1e-12);
        assertArrayEquals(new double[]{1.0, 0.0}, problem.evaluate(new double[]{1, 0, 0}), 1e-12);
        assertArrayEquals(new double[]{0.5, 1.0 - Math.sqrt(0.5)}, problem.evaluate(new double[]{0.5, 0, 0}), 1e-12);
    }

    @Test void rejectsOutOfBoundsVariables() {
        assertThrows(IllegalArgumentException.class,
                () -> new Zdt1Problem(2).evaluate(new double[]{0.2, 1.1}));
    }
}
