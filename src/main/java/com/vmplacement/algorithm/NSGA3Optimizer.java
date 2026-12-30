package com.vmplacement.algorithm;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.constraints.SolutionRepair;
import com.vmplacement.comparison.FeasiblePlacementInitializer;
import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.objectives.ObjectiveEvaluator;
import com.vmplacement.objectives.ObjectiveValues;

import java.util.*;
import java.util.function.IntConsumer;

/**
 * A dependency-free NSGA-III implementation for integer VM-to-PM chromosomes.
 * It uses reference-point niching for environmental selection and the operators
 * requested by the paper: random integer sampling, half-uniform crossover, and
 * polynomial mutation (rounded back to an integer PM id).
 */
public final class NSGA3Optimizer {
    private final Dataset dataset;
    private final NSGA3Config config;
    private final Random random;
    private final ConstraintValidator validator = new ConstraintValidator();
    private final SolutionRepair repair = new SolutionRepair(validator);
    private final ObjectiveEvaluator evaluator = new ObjectiveEvaluator();
    private final List<double[]> referenceDirections;
    private PlacementSolution feasibleFallback;
    private long fallbackUses;

    public record RepairDiagnostics(
            long repairCalls,
            long failedRepairs,
            long fallbackPlacements,
            long invalidVmsFlagged,
            long pmCandidatesExamined,
            long profileBuilds
    ) {}

    public NSGA3Optimizer(Dataset dataset, NSGA3Config config) {
        this.dataset = Objects.requireNonNull(dataset);
        this.config = Objects.requireNonNull(config);
        this.random = new Random(config.seed());
        this.referenceDirections = NSGA3Math.generateReferenceDirections(2, config.referenceDivisions());
    }

    public OptimizationResult optimize() {
        return optimize(generation -> { });
    }

    /** Returns cumulative repair work after or during an optimization run. */
    public RepairDiagnostics repairDiagnostics() {
        SolutionRepair.RepairStatistics statistics = repair.statistics();
        return new RepairDiagnostics(
                statistics.repairCalls(),
                statistics.failedRepairs(),
                fallbackUses,
                statistics.invalidVmsFlagged(),
                statistics.pmCandidatesExamined(),
                statistics.profileBuilds()
        );
    }

    /** Runs optimization and reports completed generations through the supplied callback. */
    public OptimizationResult optimize(IntConsumer generationProgress) {
        Objects.requireNonNull(generationProgress);
        List<Individual> population = initializePopulation();
        for (int generation = 0; generation < config.generations(); generation++) {
            List<Individual> offspring = new ArrayList<>(config.populationSize());
            while (offspring.size() < config.populationSize()) {
                Individual parentA = tournament(population);
                Individual parentB = tournament(population);
                PlacementSolution[] children = crossover(parentA.solution, parentB.solution);
                for (PlacementSolution child : children) {
                    mutate(child);
                    PlacementSolution feasible = repairSafely(child);
                    offspring.add(createIndividual(feasible));
                    if (offspring.size() == config.populationSize()) break;
                }
            }
            List<Individual> combined = new ArrayList<>(population.size() + offspring.size());
            combined.addAll(population);
            combined.addAll(offspring);
            population = environmentalSelection(combined, config.populationSize());
            generationProgress.accept(generation + 1);
        }

        List<Individual> firstFront = nonDominatedSort(population).get(0);
        // NSGA-III optimizes two varying objectives; degradation remains an exported diagnostic.
        List<SolutionResult> rawFront = firstFront.stream()
                .map(i -> new SolutionResult(i.solution, evaluator.evaluate(dataset, i.solution)))
                .toList();
        // Report one representative per distinct objective vector. Equal objective
        // vectors do not add objective-space Pareto diversity, even if chromosomes differ.
        List<SolutionResult> results = distinctByObjectives(rawFront);
        int uniquePlacements = uniquePlacementCount(population);
        int uniqueObjectiveVectors = uniqueObjectiveVectorCount(population);
        return new OptimizationResult(results, config.generations(), population.size(),
                uniquePlacements, uniqueObjectiveVectors);
    }


    static List<SolutionResult> distinctByObjectives(List<SolutionResult> candidates) {
        List<SolutionResult> distinct = new ArrayList<>();
        for (SolutionResult candidate : candidates) {
            boolean duplicate = distinct.stream().anyMatch(existing -> objectivesEquivalent(
                    existing.objectives().toArray(), candidate.objectives().toArray()));
            if (!duplicate) distinct.add(candidate);
        }
        return List.copyOf(distinct);
    }

    private static boolean objectivesEquivalent(double[] a, double[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > 1e-9) return false;
        }
        return true;
    }

    private static int uniquePlacementCount(List<Individual> population) {
        Set<String> unique = new HashSet<>();
        for (Individual individual : population) unique.add(Arrays.toString(individual.solution.toArray()));
        return unique.size();
    }

    private static int uniqueObjectiveVectorCount(List<Individual> population) {
        List<double[]> unique = new ArrayList<>();
        for (Individual individual : population) {
            boolean duplicate = unique.stream().anyMatch(values -> objectivesEquivalent(values, individual.objectives));
            if (!duplicate) unique.add(individual.objectives);
        }
        return unique.size();
    }

    private List<Individual> initializePopulation() {
        List<PlacementSolution> feasibleSeeds = FeasiblePlacementInitializer.createPopulation(
                dataset, config.populationSize(), config.seed());
        feasibleFallback = feasibleSeeds.get(0).copy();
        List<Individual> population = new ArrayList<>(config.populationSize());
        for (PlacementSolution feasible : feasibleSeeds) {
            population.add(createIndividual(feasible));
        }
        return population;
    }

    private PlacementSolution repairSafely(PlacementSolution candidate) {
        try {
            return repair.repair(dataset, candidate);
        } catch (IllegalStateException deadEnd) {
            // This is a fixed feasible seed, not a newly randomized placement.
            fallbackUses++;
            return feasibleFallbackCopy();
        }
    }

    private PlacementSolution feasibleFallbackCopy() {
        if (feasibleFallback == null) {
            throw new IllegalStateException("Feasible fallback has not been initialized.");
        }
        return feasibleFallback.copy();
    }

    private Individual createIndividual(PlacementSolution solution) {
        // Seeds are validated by the initializer; repaired offspring are validated by SolutionRepair.
        ObjectiveValues values = evaluator.evaluate(dataset, solution);
        return new Individual(solution.copy(), new double[]{
                values.activePhysicalMachines(), values.totalReplicaDistance()
        });
    }

    private Individual tournament(List<Individual> population) {
        Individual a = population.get(random.nextInt(population.size()));
        Individual b = population.get(random.nextInt(population.size()));
        if (NSGA3Math.dominates(a.objectives, b.objectives)) return a;
        if (NSGA3Math.dominates(b.objectives, a.objectives)) return b;
        return random.nextBoolean() ? a : b;
    }

    /** Half-uniform crossover: each differing gene is exchanged with probability 0.5. */
    private PlacementSolution[] crossover(PlacementSolution a, PlacementSolution b) {
        PlacementSolution childA = a.copy();
        PlacementSolution childB = b.copy();
        if (random.nextDouble() > config.crossoverProbability()) return new PlacementSolution[]{childA, childB};
        List<Integer> differingGenes = new ArrayList<>();
        for (int gene = 0; gene < a.size(); gene++) {
            if (a.getHost(gene) != b.getHost(gene)) differingGenes.add(gene);
        }
        Collections.shuffle(differingGenes, random);
        int genesToSwap = differingGenes.size() / 2;
        for (int i = 0; i < genesToSwap; i++) {
            int gene = differingGenes.get(i);
            childA.setHost(gene, b.getHost(gene));
            childB.setHost(gene, a.getHost(gene));
        }
        return new PlacementSolution[]{childA, childB};
    }

    /** Polynomial mutation over integer PM identifiers, using rounding after mutation. */
    private void mutate(PlacementSolution solution) {
        int upper = dataset.numberOfPms() - 1;
        if (upper == 0) return;
        double eta = config.mutationDistributionIndex();
        for (int gene = 0; gene < solution.size(); gene++) {
            if (random.nextDouble() >= config.mutationProbability()) continue;
            double y = solution.getHost(gene);
            double delta1 = y / upper;
            double delta2 = (upper - y) / upper;
            double rnd = random.nextDouble();
            double mutPow = 1.0 / (eta + 1.0);
            double deltaQ;
            if (rnd <= 0.5) {
                double xy = 1.0 - delta1;
                double val = 2.0 * rnd + (1.0 - 2.0 * rnd) * Math.pow(xy, eta + 1.0);
                deltaQ = Math.pow(val, mutPow) - 1.0;
            } else {
                double xy = 1.0 - delta2;
                double val = 2.0 * (1.0 - rnd) + 2.0 * (rnd - 0.5) * Math.pow(xy, eta + 1.0);
                deltaQ = 1.0 - Math.pow(val, mutPow);
            }
            int mutated = (int) Math.round(y + deltaQ * upper);
            solution.setHost(gene, Math.max(0, Math.min(upper, mutated)));
        }
    }

    private List<Individual> environmentalSelection(List<Individual> candidates, int targetSize) {
        List<List<Individual>> fronts = nonDominatedSort(candidates);
        List<Individual> selected = new ArrayList<>(targetSize);
        int lastFrontIndex = 0;
        for (; lastFrontIndex < fronts.size(); lastFrontIndex++) {
            List<Individual> front = fronts.get(lastFrontIndex);
            if (selected.size() + front.size() <= targetSize) selected.addAll(front);
            else break;
        }
        if (selected.size() == targetSize) return selected;

        List<Individual> splittingFront = fronts.get(lastFrontIndex);
        List<Individual> normalizationSet = new ArrayList<>(selected);
        normalizationSet.addAll(splittingFront);
        Normalizer normalizer = new Normalizer(normalizationSet);
        for (Individual individual : normalizationSet) {
            individual.normalized = normalizer.normalize(individual.objectives);
            Association association = associate(individual.normalized);
            individual.referenceIndex = association.referenceIndex;
            individual.referenceDistance = association.distance;
        }

        int[] nicheCounts = new int[referenceDirections.size()];
        for (Individual individual : selected) nicheCounts[individual.referenceIndex]++;
        List<List<Individual>> candidatesByReference = new ArrayList<>();
        for (int i = 0; i < referenceDirections.size(); i++) candidatesByReference.add(new ArrayList<>());
        for (Individual individual : splittingFront) candidatesByReference.get(individual.referenceIndex).add(individual);

        List<NSGA3Math.NicheCandidate> nicheCandidates = new ArrayList<>();
        for (int i = 0; i < splittingFront.size(); i++) {
            Individual individual = splittingFront.get(i);
            nicheCandidates.add(new NSGA3Math.NicheCandidate(i, individual.referenceIndex, individual.referenceDistance));
        }
        int remainingSlots = targetSize - selected.size();
        List<Integer> chosen = NSGA3Math.selectByNiching(nicheCandidates, nicheCounts, remainingSlots, random);
        for (int index : chosen) selected.add(splittingFront.get(index));

        // Defensive fallback for degenerate reference-point configurations.
        if (selected.size() < targetSize) {
            Set<Individual> already = Collections.newSetFromMap(new IdentityHashMap<>());
            already.addAll(selected);
            for (Individual candidate : candidates) {
                if (selected.size() == targetSize) break;
                if (already.add(candidate)) selected.add(candidate);
            }
        }
        return selected;
    }

    private List<List<Individual>> nonDominatedSort(List<Individual> population) {
        Map<Individual, List<Individual>> dominated = new IdentityHashMap<>();
        Map<Individual, Integer> dominationCount = new IdentityHashMap<>();
        List<List<Individual>> fronts = new ArrayList<>();
        List<Individual> first = new ArrayList<>();

        for (Individual p : population) {
            List<Individual> pDominates = new ArrayList<>();
            int count = 0;
            for (Individual q : population) {
                if (p == q) continue;
                if (NSGA3Math.dominates(p.objectives, q.objectives)) pDominates.add(q);
                else if (NSGA3Math.dominates(q.objectives, p.objectives)) count++;
            }
            dominated.put(p, pDominates);
            dominationCount.put(p, count);
            if (count == 0) {
                p.rank = 0;
                first.add(p);
            }
        }
        fronts.add(first);
        int rank = 0;
        while (rank < fronts.size() && !fronts.get(rank).isEmpty()) {
            List<Individual> next = new ArrayList<>();
            for (Individual p : fronts.get(rank)) {
                for (Individual q : dominated.get(p)) {
                    int count = dominationCount.merge(q, -1, Integer::sum);
                    if (count == 0) {
                        q.rank = rank + 1;
                        next.add(q);
                    }
                }
            }
            if (!next.isEmpty()) fronts.add(next);
            rank++;
        }
        return fronts;
    }


    private Association associate(double[] point) {
        int bestIndex = 0;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < referenceDirections.size(); i++) {
            double[] direction = referenceDirections.get(i);
            double distance = NSGA3Math.perpendicularDistance(point, direction);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestIndex = i;
            }
        }
        return new Association(bestIndex, bestDistance);
    }

    private static final class Normalizer {
        private final double[] ideal;
        private final double[] intercepts;

        private Normalizer(List<Individual> individuals) {
            int objectives = individuals.get(0).objectives.length;
            ideal = new double[objectives];
            intercepts = new double[objectives];
            Arrays.fill(ideal, Double.POSITIVE_INFINITY);
            double[] nadir = new double[objectives];
            Arrays.fill(nadir, Double.NEGATIVE_INFINITY);
            for (Individual individual : individuals) {
                for (int j = 0; j < objectives; j++) {
                    ideal[j] = Math.min(ideal[j], individual.objectives[j]);
                    nadir[j] = Math.max(nadir[j], individual.objectives[j]);
                }
            }
            double[][] extremes = new double[objectives][objectives];
            for (int axis = 0; axis < objectives; axis++) {
                double bestAsf = Double.POSITIVE_INFINITY;
                double[] best = null;
                for (Individual individual : individuals) {
                    double asf = 0;
                    for (int j = 0; j < objectives; j++) {
                        double weight = j == axis ? 1.0 : 1e-6;
                        asf = Math.max(asf, (individual.objectives[j] - ideal[j]) / weight);
                    }
                    if (asf < bestAsf) { bestAsf = asf; best = individual.objectives; }
                }
                if (best != null) for (int j = 0; j < objectives; j++) {
                    extremes[axis][j] = best[j] - ideal[j];
                }
            }
            double[] plane = solveLinearSystem(extremes, ones(objectives));
            boolean valid = plane != null;
            if (valid) for (int j = 0; j < objectives; j++) {
                intercepts[j] = 1.0 / plane[j];
                if (!Double.isFinite(intercepts[j]) || intercepts[j] <= 1e-12) valid = false;
            }
            if (!valid) for (int j = 0; j < objectives; j++) {
                intercepts[j] = Math.max(1e-12, nadir[j] - ideal[j]);
            }
        }

        private double[] normalize(double[] values) {
            double[] normalized = new double[ideal.length];
            for (int j = 0; j < ideal.length; j++) normalized[j] = (values[j] - ideal[j]) / intercepts[j];
            return normalized;
        }

        private static double[] ones(int size) {
            double[] values = new double[size];
            Arrays.fill(values, 1.0);
            return values;
        }

        private static double[] solveLinearSystem(double[][] coefficients, double[] rhs) {
            int size = rhs.length;
            double[][] matrix = new double[size][size + 1];
            for (int row = 0; row < size; row++) {
                System.arraycopy(coefficients[row], 0, matrix[row], 0, size);
                matrix[row][size] = rhs[row];
            }
            for (int column = 0; column < size; column++) {
                int pivot = column;
                for (int row = column + 1; row < size; row++)
                    if (Math.abs(matrix[row][column]) > Math.abs(matrix[pivot][column])) pivot = row;
                if (Math.abs(matrix[pivot][column]) < 1e-12) return null;
                double[] swap = matrix[column]; matrix[column] = matrix[pivot]; matrix[pivot] = swap;
                double divisor = matrix[column][column];
                for (int j = column; j <= size; j++) matrix[column][j] /= divisor;
                for (int row = 0; row < size; row++) {
                    if (row == column) continue;
                    double factor = matrix[row][column];
                    for (int j = column; j <= size; j++) matrix[row][j] -= factor * matrix[column][j];
                }
            }
            double[] solution = new double[size];
            for (int i = 0; i < size; i++) solution[i] = matrix[i][size];
            return solution;
        }
    }

    private static final class Individual {
        private final PlacementSolution solution;
        private final double[] objectives;
        private int rank;
        private double[] normalized;
        private int referenceIndex;
        private double referenceDistance;

        private Individual(PlacementSolution solution, double[] objectives) {
            this.solution = solution;
            this.objectives = objectives;
        }
    }

    private record Association(int referenceIndex, double distance) {}
}
