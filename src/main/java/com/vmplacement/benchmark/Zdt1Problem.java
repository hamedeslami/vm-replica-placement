package com.vmplacement.benchmark;

/** Standard continuous ZDT1 benchmark (30 decision variables by default). */
public final class Zdt1Problem {
    private final int variables;

    public Zdt1Problem(int variables) {
        if (variables < 2) throw new IllegalArgumentException("ZDT1 requires at least two variables");
        this.variables = variables;
    }

    public int variables() { return variables; }

    public double[] evaluate(double[] x) {
        if (x == null || x.length != variables) throw new IllegalArgumentException("Wrong decision-vector length");
        for (double value : x) {
            if (!Double.isFinite(value) || value < 0.0 || value > 1.0)
                throw new IllegalArgumentException("ZDT1 variables must be finite and in [0,1]");
        }
        double f1 = x[0];
        double sum = 0.0;
        for (int i = 1; i < x.length; i++) sum += x[i];
        double g = 1.0 + 9.0 * sum / (variables - 1);
        double f2 = g * (1.0 - Math.sqrt(f1 / g));
        return new double[]{f1, f2};
    }

    /** Exact Pareto front: f2 = 1 - sqrt(f1), for f1 in [0,1]. */
    public static double[] paretoPoint(double f1) {
        if (!Double.isFinite(f1) || f1 < 0 || f1 > 1) throw new IllegalArgumentException("f1 must be in [0,1]");
        return new double[]{f1, 1.0 - Math.sqrt(f1)};
    }
}
