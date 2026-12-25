package com.vmplacement.benchmark;

import com.vmplacement.algorithm.NSGA3Math;

import java.util.*;

/**
 * Continuous NSGA-III benchmark harness. This deliberately uses real-valued
 * SBX and polynomial mutation, not the integer VM-placement operators.
 */
public final class Zdt1BenchmarkRunner {
    private static final double LOWER = 0.0;
    private static final double UPPER = 1.0;
    private final Zdt1Problem problem;
    private final int populationSize;
    private final int generations;
    private final int divisions;
    private final long seed;
    private final double crossoverProbability;
    private final double mutationProbability;
    private final double etaC;
    private final double etaM;
    private final Random random;
    private final List<double[]> references;

    public Zdt1BenchmarkRunner(int variables, int populationSize, int generations,
                               int divisions, long seed) {
        if (populationSize < 4 || generations < 1 || divisions < 1)
            throw new IllegalArgumentException("Invalid benchmark configuration");
        this.problem = new Zdt1Problem(variables);
        this.populationSize = populationSize;
        this.generations = generations;
        this.divisions = divisions;
        this.seed = seed;
        this.crossoverProbability = 0.9;
        this.mutationProbability = 1.0 / variables;
        this.etaC = 30.0;
        this.etaM = 20.0;
        this.random = new Random(seed);
        this.references = NSGA3Math.generateReferenceDirections(2, divisions);
    }

    public Zdt1BenchmarkResult run() {
        List<Individual> population = new ArrayList<>(populationSize);
        for (int i = 0; i < populationSize; i++) population.add(randomIndividual());

        for (int generation = 0; generation < generations; generation++) {
            Map<Individual, Integer> ranks = calculateRanks(population);
            List<Individual> offspring = new ArrayList<>(populationSize);
            while (offspring.size() < populationSize) {
                Individual p1 = tournament(population, ranks);
                Individual p2 = tournament(population, ranks);
                double[][] children = crossover(p1.x, p2.x);
                for (double[] child : children) {
                    mutate(child);
                    offspring.add(new Individual(child, problem.evaluate(child)));
                    if (offspring.size() == populationSize) break;
                }
            }
            List<Individual> combined = new ArrayList<>(populationSize * 2);
            combined.addAll(population);
            combined.addAll(offspring);
            population = environmentalSelection(combined);
        }

        List<Individual> finalPopulation = population;
        List<List<Integer>> fronts = NSGA3Math.nonDominatedSort(finalPopulation.stream().map(i -> i.f).toList());
        List<double[]> front = fronts.get(0).stream().map(i -> finalPopulation.get(i).f.clone()).toList();
        return new Zdt1BenchmarkResult(front, populationSize, generations,
                invertedGenerationalDistance(front, 1000), hypervolume2d(front, 1.1, 1.1));
    }

    private Individual randomIndividual() {
        double[] x = new double[problem.variables()];
        for (int i = 0; i < x.length; i++) x[i] = random.nextDouble();
        return new Individual(x, problem.evaluate(x));
    }

    private Individual tournament(
        List<Individual> population,
        Map<Individual, Integer> ranks
    ) {
        Individual a = population.get(random.nextInt(population.size()));
        Individual b = population.get(random.nextInt(population.size()));

        int rankA = ranks.get(a);
        int rankB = ranks.get(b);

        if (rankA < rankB) return a;
        if (rankB < rankA) return b;

        return random.nextBoolean() ? a : b;
    }

    private Map<Individual, Integer> calculateRanks(
            List<Individual> population
    ) {
        List<double[]> objectives = population.stream()
                .map(i -> i.f)
                .toList();

        List<List<Integer>> fronts =
                NSGA3Math.nonDominatedSort(objectives);

        Map<Individual, Integer> ranks = new IdentityHashMap<>();

        for (int rank = 0; rank < fronts.size(); rank++) {
            for (int index : fronts.get(rank)) {
                ranks.put(population.get(index), rank);
            }
        }

        return ranks;
    }

    private double[][] crossover(double[] p1, double[] p2) {
        double[] c1 = p1.clone(), c2 = p2.clone();
        if (random.nextDouble() > crossoverProbability) return new double[][]{c1, c2};
        for (int i = 0; i < p1.length; i++) {
            if (random.nextDouble() > 0.5 || Math.abs(p1[i] - p2[i]) < 1e-14) continue;
            double y1 = Math.min(p1[i], p2[i]);
            double y2 = Math.max(p1[i], p2[i]);
            double rand = random.nextDouble();
            double beta = 1.0 + 2.0 * (y1 - LOWER) / (y2 - y1);
            double alpha = 2.0 - Math.pow(beta, -(etaC + 1.0));
            double betaq = rand <= 1.0 / alpha
                    ? Math.pow(rand * alpha, 1.0 / (etaC + 1.0))
                    : Math.pow(1.0 / (2.0 - rand * alpha), 1.0 / (etaC + 1.0));
            double value1 = 0.5 * ((y1 + y2) - betaq * (y2 - y1));
            beta = 1.0 + 2.0 * (UPPER - y2) / (y2 - y1);
            alpha = 2.0 - Math.pow(beta, -(etaC + 1.0));
            betaq = rand <= 1.0 / alpha
                    ? Math.pow(rand * alpha, 1.0 / (etaC + 1.0))
                    : Math.pow(1.0 / (2.0 - rand * alpha), 1.0 / (etaC + 1.0));
            double value2 = 0.5 * ((y1 + y2) + betaq * (y2 - y1));
            value1 = clamp(value1); value2 = clamp(value2);
            if (random.nextBoolean()) { c1[i] = value2; c2[i] = value1; }
            else { c1[i] = value1; c2[i] = value2; }
        }
        return new double[][]{c1, c2};
    }

    private void mutate(double[] x) {
        for (int i = 0; i < x.length; i++) {
            if (random.nextDouble() > mutationProbability) continue;
            double y = x[i];
            double delta1 = (y - LOWER) / (UPPER - LOWER);
            double delta2 = (UPPER - y) / (UPPER - LOWER);
            double rnd = random.nextDouble();
            double mutPow = 1.0 / (etaM + 1.0);
            double deltaQ;
            if (rnd <= 0.5) {
                double xy = 1.0 - delta1;
                double val = 2.0 * rnd + (1.0 - 2.0 * rnd) * Math.pow(xy, etaM + 1.0);
                deltaQ = Math.pow(val, mutPow) - 1.0;
            } else {
                double xy = 1.0 - delta2;
                double val = 2.0 * (1.0 - rnd) + 2.0 * (rnd - 0.5) * Math.pow(xy, etaM + 1.0);
                deltaQ = 1.0 - Math.pow(val, mutPow);
            }
            x[i] = clamp(y + deltaQ * (UPPER - LOWER));
        }
    }

    private List<Individual> environmentalSelection(List<Individual> candidates) {
        List<List<Integer>> fronts = NSGA3Math.nonDominatedSort(candidates.stream().map(i -> i.f).toList());
        List<Individual> selected = new ArrayList<>(populationSize);
        int split = 0;
        for (; split < fronts.size(); split++) {
            List<Integer> front = fronts.get(split);
            if (selected.size() + front.size() <= populationSize) {
                for (int index : front) selected.add(candidates.get(index));
            } else break;
        }
        if (selected.size() == populationSize) return selected;

        List<Individual> lastFront = fronts.get(split).stream().map(candidates::get).toList();
        List<Individual> normalization = new ArrayList<>(selected);
        normalization.addAll(lastFront);
        double[] ideal = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] nadir = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (Individual i : normalization) for (int j = 0; j < 2; j++) {
            ideal[j] = Math.min(ideal[j], i.f[j]);
            nadir[j] = Math.max(nadir[j], i.f[j]);
        }
        double[][] extreme = new double[2][2];
        for (int axis = 0; axis < 2; axis++) {
            double bestAsf = Double.POSITIVE_INFINITY;
            for (Individual candidate : normalization) {
                double asf = Math.max((candidate.f[0] - ideal[0]) / (axis == 0 ? 1.0 : 1e-6),
                                      (candidate.f[1] - ideal[1]) / (axis == 1 ? 1.0 : 1e-6));
                if (asf < bestAsf) {
                    bestAsf = asf;
                    extreme[axis][0] = candidate.f[0] - ideal[0];
                    extreme[axis][1] = candidate.f[1] - ideal[1];
                }
            }
        }
        double determinant = extreme[0][0] * extreme[1][1] - extreme[0][1] * extreme[1][0];
        double[] intercepts = new double[2];
        boolean validIntercepts = Math.abs(determinant) > 1e-12;
        if (validIntercepts) {
            double a = (extreme[1][1] - extreme[0][1]) / determinant;
            double b = (extreme[0][0] - extreme[1][0]) / determinant;
            intercepts[0] = 1.0 / a;
            intercepts[1] = 1.0 / b;
            validIntercepts = Double.isFinite(intercepts[0]) && Double.isFinite(intercepts[1])
                    && intercepts[0] > 1e-12 && intercepts[1] > 1e-12;
        }
        if (!validIntercepts) {
            intercepts[0] = Math.max(1e-12, nadir[0] - ideal[0]);
            intercepts[1] = Math.max(1e-12, nadir[1] - ideal[1]);
        }
        int[] nicheCounts = new int[references.size()];
        List<NSGA3Math.NicheCandidate> nicheCandidates = new ArrayList<>();
        for (Individual i : selected) {
            Association a = associate(normalize(i.f, ideal, intercepts));
            nicheCounts[a.reference]++;
        }
        for (int i = 0; i < lastFront.size(); i++) {
            Association a = associate(normalize(lastFront.get(i).f, ideal, intercepts));
            nicheCandidates.add(new NSGA3Math.NicheCandidate(i, a.reference, a.distance));
        }
        int remaining = populationSize - selected.size();
        for (int index : NSGA3Math.selectByNiching(nicheCandidates, nicheCounts, remaining, random))
            selected.add(lastFront.get(index));
        return selected;
    }

    private double[] normalize(double[] f, double[] ideal, double[] intercepts) {
        return new double[]{(f[0] - ideal[0]) / intercepts[0],
                (f[1] - ideal[1]) / intercepts[1]};
    }

    private Association associate(double[] point) {
        int best = 0;
        double distance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < references.size(); i++) {
            double d = NSGA3Math.perpendicularDistance(point, references.get(i));
            if (d < distance) { distance = d; best = i; }
        }
        return new Association(best, distance);
    }

    private static double invertedGenerationalDistance(List<double[]> approximation, int samples) {
        double sum = 0.0;
        for (int i = 0; i < samples; i++) {
            double f1 = (double) i / (samples - 1);
            double[] truth = Zdt1Problem.paretoPoint(f1);
            double nearest = Double.POSITIVE_INFINITY;
            for (double[] point : approximation) {
                double d = Math.hypot(point[0] - truth[0], point[1] - truth[1]);
                nearest = Math.min(nearest, d);
            }
            sum += nearest;
        }
        return sum / samples;
    }

    /** Exact 2D minimization hypervolume for points in [0, reference] after removing dominated points. */
    static double hypervolume2d(List<double[]> points, double refX, double refY) {
        List<double[]> sorted = points.stream()
                .filter(p -> Double.isFinite(p[0]) && Double.isFinite(p[1]))
                .filter(p -> p[0] < refX && p[1] < refY)
                .sorted(
                        Comparator.comparingDouble((double[] p) -> p[0])
                                .thenComparingDouble(p -> p[1])
                )
                .toList();

        List<double[]> paretoPoints = new ArrayList<>();
        double bestY = refY;

        for (double[] point : sorted) {
            if (point[1] < bestY) {
                paretoPoints.add(point);
                bestY = point[1];
            }
        }

        double area = 0.0;

        for (int i = 0; i < paretoPoints.size(); i++) {
            double[] point = paretoPoints.get(i);

            double nextX = i + 1 < paretoPoints.size()
                    ? paretoPoints.get(i + 1)[0]
                    : refX;

            area += (nextX - point[0]) * (refY - point[1]);
        }

        return area;
    }

    private static double clamp(double value) { return Math.max(LOWER, Math.min(UPPER, value)); }
    private record Individual(double[] x, double[] f) {}
    private record Association(int reference, double distance) {}
}
