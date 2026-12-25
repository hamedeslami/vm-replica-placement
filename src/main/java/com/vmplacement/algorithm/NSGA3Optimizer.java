package com.vmplacement.algorithm;

import com.vmplacement.constraints.ConstraintValidator;
import com.vmplacement.constraints.SolutionRepair;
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

    public NSGA3Optimizer(Dataset dataset, NSGA3Config config) {
        this.dataset = Objects.requireNonNull(dataset);
        this.config = Objects.requireNonNull(config);
        this.random = new Random(config.seed());
        this.referenceDirections = NSGA3Math.generateReferenceDirections(3, config.referenceDivisions());
    }

    public OptimizationResult optimize() {
        return optimize(generation -> { });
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
        List<SolutionResult> rawFront = firstFront.stream()
                .map(i -> new SolutionResult(i.solution, new ObjectiveValues(
                        i.objectives[0], i.objectives[1], i.objectives[2])))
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
        for (int i = 0; i < 3; i++) {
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
        List<Individual> population = new ArrayList<>(config.populationSize());
        for (int i = 0; i < config.populationSize(); i++) {
            PlacementSolution feasible = null;
            for (int attempt = 0; attempt < config.initializationAttempts() && feasible == null; attempt++) {
                int[] genes = new int[dataset.numberOfVms()];
                for (int gene = 0; gene < genes.length; gene++) {
                    genes[gene] = random.nextInt(dataset.numberOfPms());
                }
                try {
                    feasible = repair.repair(dataset, new PlacementSolution(genes));
                } catch (IllegalStateException ignored) {
                    // The paper's greedy repair can dead-end; retry with another random chromosome.
                }
            }
            if (feasible == null) {
                throw new IllegalStateException("Could not create a feasible initial individual after "
                        + config.initializationAttempts() + " attempts. Check dataset feasibility or repair strategy.");
            }
            population.add(createIndividual(feasible));
        }
        return population;
    }

    private PlacementSolution repairSafely(PlacementSolution candidate) {
        try {
            return repair.repair(dataset, candidate);
        } catch (IllegalStateException deadEnd) {
            // Preserve feasibility: return a copy of a freshly generated feasible placement.
            return randomFeasibleSolution();
        }
    }

    private PlacementSolution randomFeasibleSolution() {
        for (int attempt = 0; attempt < config.initializationAttempts(); attempt++) {
            int[] genes = new int[dataset.numberOfVms()];
            for (int gene = 0; gene < genes.length; gene++) genes[gene] = random.nextInt(dataset.numberOfPms());
            try {
                return repair.repair(dataset, new PlacementSolution(genes));
            } catch (IllegalStateException ignored) {
                // Retry.
            }
        }
        throw new IllegalStateException("Unable to recover a feasible individual during evolution.");
    }

    private Individual createIndividual(PlacementSolution solution) {
        // Every individual enters through SolutionRepair, which validates repaired placements.
        return new Individual(solution.copy(), evaluator.evaluate(dataset, solution).toArray());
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
        private final double[] ideal = new double[3];
        private final double[] intercepts = new double[3];

        private Normalizer(List<Individual> individuals) {
            Arrays.fill(ideal, Double.POSITIVE_INFINITY);
            double[] nadir = new double[3];
            Arrays.fill(nadir, Double.NEGATIVE_INFINITY);
            for (Individual individual : individuals) {
                for (int j = 0; j < 3; j++) {
                    ideal[j] = Math.min(ideal[j], individual.objectives[j]);
                    nadir[j] = Math.max(nadir[j], individual.objectives[j]);
                }
            }
            // NSGA-III extreme-point / hyperplane normalization, with robust range fallback.
            double[][] extremes = new double[3][3];
            for (int axis = 0; axis < 3; axis++) {
                double bestAsf = Double.POSITIVE_INFINITY;
                double[] best = null;
                for (Individual individual : individuals) {
                    double asf = 0;
                    for (int j = 0; j < 3; j++) {
                        double weight = j == axis ? 1.0 : 1e-6;
                        asf = Math.max(asf, (individual.objectives[j] - ideal[j]) / weight);
                    }
                    if (asf < bestAsf) { bestAsf = asf; best = individual.objectives; }
                }
                if (best != null) for (int j = 0; j < 3; j++) extremes[axis][j] = best[j] - ideal[j];
            }
            double[] plane = solve3x3(extremes, new double[]{1, 1, 1});
            boolean valid = plane != null;
            if (valid) {
                for (int j = 0; j < 3; j++) {
                    intercepts[j] = 1.0 / plane[j];
                    if (!Double.isFinite(intercepts[j]) || intercepts[j] <= 1e-12) valid = false;
                }
            }
            if (!valid) {
                for (int j = 0; j < 3; j++) intercepts[j] = Math.max(1e-12, nadir[j] - ideal[j]);
            }
        }

        private double[] normalize(double[] values) {
            double[] normalized = new double[3];
            for (int j = 0; j < 3; j++) normalized[j] = (values[j] - ideal[j]) / intercepts[j];
            return normalized;
        }

        private static double[] solve3x3(double[][] a, double[] b) {
            double[][] m = new double[3][4];
            for (int i = 0; i < 3; i++) {
                System.arraycopy(a[i], 0, m[i], 0, 3);
                m[i][3] = b[i];
            }
            for (int col = 0; col < 3; col++) {
                int pivot = col;
                for (int row = col + 1; row < 3; row++)
                    if (Math.abs(m[row][col]) > Math.abs(m[pivot][col])) pivot = row;
                if (Math.abs(m[pivot][col]) < 1e-12) return null;
                double[] temp = m[col]; m[col] = m[pivot]; m[pivot] = temp;
                double divisor = m[col][col];
                for (int j = col; j < 4; j++) m[col][j] /= divisor;
                for (int row = 0; row < 3; row++) {
                    if (row == col) continue;
                    double factor = m[row][col];
                    for (int j = col; j < 4; j++) m[row][j] -= factor * m[col][j];
                }
            }
            return new double[]{m[0][3], m[1][3], m[2][3]};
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
