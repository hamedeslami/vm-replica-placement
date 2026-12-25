package com.vmplacement.benchmark;

import java.util.List;

public record Zdt1BenchmarkResult(List<double[]> paretoFront, int populationSize, int generations,
                                  double igd, double hypervolume) {
    public Zdt1BenchmarkResult {
        paretoFront = paretoFront.stream().map(double[]::clone).toList();
    }
    @Override public List<double[]> paretoFront() {
        return paretoFront.stream().map(double[]::clone).toList();
    }
}
