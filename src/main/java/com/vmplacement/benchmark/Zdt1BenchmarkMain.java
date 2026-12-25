package com.vmplacement.benchmark;

public final class Zdt1BenchmarkMain {
    private Zdt1BenchmarkMain() {}

    public static void main(String[] args) {
        int variables = args.length > 0 ? Integer.parseInt(args[0]) : 30;
        int population = args.length > 1 ? Integer.parseInt(args[1]) : 100;
        int generations = args.length > 2 ? Integer.parseInt(args[2]) : 500;
        int divisions = args.length > 3 ? Integer.parseInt(args[3]) : 99;
        long seed = args.length > 4 ? Long.parseLong(args[4]) : 20261210L;

        Zdt1BenchmarkResult result = new Zdt1BenchmarkRunner(
                variables, population, generations, divisions, seed).run();
        System.out.println("Benchmark: ZDT1");
        System.out.println("Variables: " + variables);
        System.out.println("Population: " + result.populationSize());
        System.out.println("Generations: " + result.generations());
        System.out.println("Seed: " + seed);
        System.out.println("Pareto front size: " + result.paretoFront().size());
        System.out.printf(java.util.Locale.ROOT, "IGD: %.8f%n", result.igd());
        System.out.printf(java.util.Locale.ROOT, "Hypervolume (reference 1.1, 1.1): %.8f%n", result.hypervolume());
        System.out.println("Sample objective points (first 10):");
        result.paretoFront().stream().limit(10).forEach(p ->
                System.out.printf(java.util.Locale.ROOT, "  f1=%.6f, f2=%.6f%n", p[0], p[1]));
    }
}
