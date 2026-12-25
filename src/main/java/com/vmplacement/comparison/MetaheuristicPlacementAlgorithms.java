package com.vmplacement.comparison;

import com.vmplacement.constraints.*;
import com.vmplacement.algorithm.SolutionResult;
import com.vmplacement.model.*;
import com.vmplacement.objectives.*;
import java.util.*;

/** Discrete, feasibility-repaired reference implementations of PSO and MOEA/D.
 * Their detailed operators/parameters are explicit implementation choices because the paper does not fully specify them.
 */
public final class MetaheuristicPlacementAlgorithms {
    private MetaheuristicPlacementAlgorithms() {}
    private static final ObjectiveEvaluator EVAL=new ObjectiveEvaluator();
    private static final ConstraintValidator VALIDATOR=new ConstraintValidator();
    private static final SolutionRepair REPAIR=new SolutionRepair(VALIDATOR);

    /**
     * Discrete MOPSO for categorical VM-to-PM assignments.
     * The archive contains only feasible, mutually non-dominated solutions.
     */
    public static PlacementSolution pso(Dataset d,int generations,int populationSize,long seed) {
        return selectBalancedSolutionFront(psoResult(d, generations, populationSize, seed).paretoFront()).solution();
    }

    /** Runs MOPSO and returns its complete bounded external non-dominated archive. */
    public static MetaheuristicPlacementResult psoResult(Dataset d, int generations, int populationSize, long seed) {
        if (generations < 0 || populationSize < 2) {
            throw new IllegalArgumentException("PSO requires generations >= 0 and populationSize >= 2");
        }
        Random random = new Random(seed);
        int n = d.numberOfVms();
        int pmCount = d.numberOfPms();
        int[][] positions = new int[populationSize][];
        int[][] personalBest = new int[populationSize][];
        double[][] positionObjectives = new double[populationSize][];
        double[][] personalBestObjectives = new double[populationSize][];
        List<ArchiveEntry> archive = new ArrayList<>();
        int archiveCapacity = Math.max(50, populationSize * 4);

        List<PlacementSolution> initialPopulation =
                FeasiblePlacementInitializer.createPopulation(d, populationSize, seed);
        for (int i = 0; i < populationSize; i++) {
            PlacementSolution initial = initialPopulation.get(i);
            positions[i] = initial.toArray();
            personalBest[i] = initial.toArray();
            personalBestObjectives[i] = EVAL.evaluate(d, initial).toArray();
            positionObjectives[i] = personalBestObjectives[i].clone();
            addToArchive(archive, initial, personalBestObjectives[i], archiveCapacity);
        }

        int progressInterval = Math.max(1, generations / 10);
        for (int generation = 0; generation < generations; generation++) {
            for (int i = 0; i < populationSize; i++) {
                ArchiveEntry leader = selectLeader(archive, random);
                int[] next = positions[i].clone();

                for (int gene = 0; gene < n; gene++) {
                    // Categorical analogue of cognitive and social attraction.
                    if (random.nextDouble() < 0.35) next[gene] = personalBest[i][gene];
                    if (random.nextDouble() < 0.55) next[gene] = leader.solution().getHost(gene);
                    if (random.nextDouble() < Math.max(1.0 / n, 0.01)) {
                        next[gene] = random.nextInt(pmCount);
                    }
                }

                PlacementSolution candidate = repairOrFallback(d, new PlacementSolution(next), initialPopulation.get(random.nextInt(initialPopulation.size())));
                positions[i] = candidate.toArray();
                double[] objectives = EVAL.evaluate(d, candidate).toArray();
                positionObjectives[i] = objectives.clone();
                addToArchive(archive, candidate, objectives, archiveCapacity);

                int relation = dominance(objectives, personalBestObjectives[i]);
                if (shouldUpdatePersonalBest(relation, random)) {
                    personalBest[i] = candidate.toArray();
                    personalBestObjectives[i] = objectives.clone();
                }
            }
            if ((generation + 1) % progressInterval == 0 || generation + 1 == generations) {
                System.out.printf("PSO progress: %d/%d generations%n", generation + 1, generations);
            }
        }

        if (archive.isEmpty()) throw new IllegalStateException("MOPSO archive is empty");
        List<SolutionResult> front = archive.stream()
                .map(entry -> new SolutionResult(entry.solution(), new ObjectiveValues(
                        entry.objectives()[0], entry.objectives()[1], entry.objectives()[2])))
                .toList();
        return new MetaheuristicPlacementResult(front, populationSize,
                uniquePlacementCount(positions), uniqueObjectiveVectorCount(positionObjectives));
    }

    record ArchiveEntry(PlacementSolution solution, double[] objectives) {}

    /** -1 means a dominates b, +1 means b dominates a, 0 means incomparable/equal. */
    static boolean shouldUpdatePersonalBest(int relation, Random random) {
        return relation < 0 || (relation == 0 && random.nextBoolean());
    }

    static boolean objectivesEquivalent(double[] a, double[] b) {
        for (int i = 0; i < 3; i++) {
            if (Math.abs(a[i] - b[i]) > 1e-9) return false;
        }
        return true;
    }

    static int dominance(double[] a, double[] b) {
        boolean aBetter = false, bBetter = false;
        for (int i = 0; i < 3; i++) {
            if (a[i] < b[i] - 1e-9) aBetter = true;
            else if (b[i] < a[i] - 1e-9) bBetter = true;
        }
        if (aBetter && !bBetter) return -1;
        if (bBetter && !aBetter) return 1;
        return 0;
    }

    static void addToArchive(List<ArchiveEntry> archive, PlacementSolution solution,
                                     double[] objectives, int capacity) {
        for (ArchiveEntry entry : archive) {
            if (Arrays.equals(entry.solution().toArray(), solution.toArray())) return;
            if (objectivesEquivalent(entry.objectives(), objectives)) return;
            if (dominance(entry.objectives(), objectives) < 0) return;
        }
        archive.removeIf(entry -> dominance(objectives, entry.objectives()) < 0);
        archive.add(new ArchiveEntry(solution.copy(), objectives.clone()));
        while (archive.size() > capacity) archive.remove(leastCrowdedIndex(archive));
    }

    static ArchiveEntry selectLeader(List<ArchiveEntry> archive, Random random) {
        if (archive.size() == 1) return archive.get(0);
        double[] crowding = crowdingDistances(archive);
        int a = random.nextInt(archive.size());
        int b = random.nextInt(archive.size());
        if (crowding[a] > crowding[b]) return archive.get(a);
        if (crowding[b] > crowding[a]) return archive.get(b);
        return archive.get(random.nextBoolean() ? a : b);
    }

    static int leastCrowdedIndex(List<ArchiveEntry> archive) {
        double[] crowding = crowdingDistances(archive);
        int worst = 0;
        for (int i = 1; i < crowding.length; i++) {
            if (crowding[i] < crowding[worst]) worst = i;
        }
        return worst;
    }

    static double[] crowdingDistances(List<ArchiveEntry> entries) {
        int size = entries.size();
        double[] distances = new double[size];
        if (size <= 2) {
            Arrays.fill(distances, Double.POSITIVE_INFINITY);
            return distances;
        }
        for (int objective = 0; objective < 3; objective++) {
            final int k = objective;
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < size; i++) order.add(i);
            order.sort(Comparator.comparingDouble(i -> entries.get(i).objectives()[k]));
            double min = entries.get(order.get(0)).objectives()[k];
            double max = entries.get(order.get(size - 1)).objectives()[k];
            distances[order.get(0)] = Double.POSITIVE_INFINITY;
            distances[order.get(size - 1)] = Double.POSITIVE_INFINITY;
            if (max - min <= 1e-12) continue;
            for (int p = 1; p < size - 1; p++) {
                int index = order.get(p);
                if (!Double.isInfinite(distances[index])) {
                    double previous = entries.get(order.get(p - 1)).objectives()[k];
                    double next = entries.get(order.get(p + 1)).objectives()[k];
                    distances[index] += (next - previous) / (max - min);
                }
            }
        }
        return distances;
    }

    static SolutionResult selectBalancedSolutionFront(List<SolutionResult> front) {
        if (front == null || front.isEmpty()) throw new IllegalArgumentException("Pareto front must not be empty");
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (SolutionResult result : front) { double[] v = result.objectives().toArray(); for (int k=0;k<3;k++) { min[k]=Math.min(min[k],v[k]); max[k]=Math.max(max[k],v[k]); } }
        SolutionResult best = null; double bestScore = Double.POSITIVE_INFINITY;
        for (SolutionResult result : front) {
            double[] v = result.objectives().toArray(); double score = 0;
            for (int k=0;k<3;k++) { double range=max[k]-min[k]; if (range>1e-12) score+=(v[k]-min[k])/range; }
            if (score<bestScore) { bestScore=score; best=result; }
        }
        return Objects.requireNonNull(best);
    }

    private static int uniquePlacementCount(int[][] placements) {
        Set<String> unique = new HashSet<>(); for (int[] p : placements) unique.add(Arrays.toString(p)); return unique.size();
    }
    private static int uniqueObjectiveVectorCount(List<double[]> vectors) {
        List<double[]> unique = new ArrayList<>();
        for (double[] v : vectors) if (unique.stream().noneMatch(x -> objectivesEquivalent(x,v))) unique.add(v);
        return unique.size();
    }
    private static int uniqueObjectiveVectorCount(double[][] vectors) { return uniqueObjectiveVectorCount(Arrays.asList(vectors)); }
    static List<SolutionResult> distinctByObjectives(List<SolutionResult> candidates) {
        List<SolutionResult> distinct = new ArrayList<>();
        for (SolutionResult c : candidates) if (distinct.stream().noneMatch(x -> objectivesEquivalent(x.objectives().toArray(),c.objectives().toArray()))) distinct.add(c);
        return List.copyOf(distinct);
    }
    private static ArchiveEntry selectBalancedCompromise(List<ArchiveEntry> archive) {
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (ArchiveEntry entry : archive) {
            for (int k = 0; k < 3; k++) {
                min[k] = Math.min(min[k], entry.objectives()[k]);
                max[k] = Math.max(max[k], entry.objectives()[k]);
            }
        }
        ArchiveEntry best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (ArchiveEntry entry : archive) {
            double score = 0;
            for (int k = 0; k < 3; k++) {
                double range = max[k] - min[k];
                if (range > 1e-12) score += (entry.objectives()[k] - min[k]) / range;
            }
            if (score < bestScore) {
                bestScore = score;
                best = entry;
            }
        }
        return Objects.requireNonNull(best);
    }

    /**
     * Discrete MOEA/D using a Das-Dennis simplex-lattice weight set,
     * Euclidean weight neighborhoods, neighborhood mating and bounded replacement.
     *
     * The requested population size is rounded to the nearest valid simplex-lattice
     * size because a standard 3-objective lattice has H(H+1)/2 weight vectors.
     * Objectives are normalized by the current ideal/nadir range before Tchebycheff
     * aggregation to avoid distance/PM-count scale domination.
     */
    public static PlacementSolution moead(Dataset d, int generations, int populationSize, long seed) {
        return selectBalancedSolutionFront(moeadResult(d, generations, populationSize, seed).paretoFront()).solution();
    }

    /** Runs MOEA/D and extracts the non-dominated subset of its final subproblem population. */
    public static MetaheuristicPlacementResult moeadResult(Dataset d, int generations, int populationSize, long seed) {
        if (generations < 0 || populationSize < 3) {
            throw new IllegalArgumentException("MOEA/D requires generations >= 0 and populationSize >= 3");
        }
        Random random = new Random(seed);
        double[][] weights = simplexWeights(populationSize);
        int size = weights.length;
        int neighborhoodSize = Math.max(2, Math.min(size, (int) Math.ceil(size * 0.15)));
        int[][] neighborhoods = buildNeighborhoods(weights, neighborhoodSize);

        int[][] population = new int[size][];
        double[][] objectives = new double[size][];
        double[] ideal = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] nadir = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};

        List<PlacementSolution> initialPopulation =
                FeasiblePlacementInitializer.createPopulation(d, size, seed);
        for (int i = 0; i < size; i++) {
            PlacementSolution initial = initialPopulation.get(i);
            population[i] = initial.toArray();
            objectives[i] = EVAL.evaluate(d, initial).toArray();
            updateIdealNadir(objectives[i], ideal, nadir);
        }

        final int replacementLimit = Math.min(2, neighborhoodSize);
        int progressInterval = Math.max(1, generations / 10);
        for (int generation = 0; generation < generations; generation++) {
            int[] order = shuffledIndices(size, random);
            for (int subproblem : order) {
                int[] neighbors = neighborhoods[subproblem];
                int parentA = neighbors[random.nextInt(neighbors.length)];
                int parentB = neighbors[random.nextInt(neighbors.length)];
                int[] childGenes = new int[d.numberOfVms()];
                double mutationProbability = Math.max(1.0 / childGenes.length, 0.01);

                for (int gene = 0; gene < childGenes.length; gene++) {
                    childGenes[gene] = random.nextBoolean()
                            ? population[parentA][gene] : population[parentB][gene];
                    if (random.nextDouble() < mutationProbability) {
                        childGenes[gene] = random.nextInt(d.numberOfPms());
                    }
                }

                PlacementSolution child = repairOrFallback(d, new PlacementSolution(childGenes), initialPopulation.get(random.nextInt(initialPopulation.size())));
                double[] childObjectives = EVAL.evaluate(d, child).toArray();
                updateIdealNadir(childObjectives, ideal, nadir);

                int[] replacementOrder = neighbors.clone();
                shuffle(replacementOrder, random);
                int replacements = 0;
                for (int neighbor : replacementOrder) {
                    double candidateScore = tchebycheff(childObjectives, weights[neighbor], ideal, nadir);
                    double incumbentScore = tchebycheff(objectives[neighbor], weights[neighbor], ideal, nadir);
                    if (candidateScore + 1e-12 < incumbentScore) {
                        population[neighbor] = child.toArray();
                        objectives[neighbor] = childObjectives.clone();
                        replacements++;
                        if (replacements >= replacementLimit) break;
                    }
                }
            }
            if ((generation + 1) % progressInterval == 0 || generation + 1 == generations) {
                System.out.printf("MOEA/D progress: %d/%d generations%n", generation + 1, generations);
            }
        }

        List<SolutionResult> front = new ArrayList<>();
        for (int i = 0; i < population.length; i++) {
            boolean dominated = false;
            for (int j = 0; j < population.length; j++) {
                if (i != j && dominance(objectives[j], objectives[i]) < 0) { dominated = true; break; }
            }
            if (!dominated) front.add(new SolutionResult(new PlacementSolution(population[i]),
                    new ObjectiveValues(objectives[i][0], objectives[i][1], objectives[i][2])));
        }
        front = distinctByObjectives(front);
        return new MetaheuristicPlacementResult(front, population.length,
                uniquePlacementCount(population), uniqueObjectiveVectorCount(objectives));
    }

    /** Das-Dennis simplex-lattice weights for three objectives. */
    static double[][] simplexWeights(int requestedPopulationSize) {
        if (requestedPopulationSize < 3) {
            throw new IllegalArgumentException("At least three subproblems are required");
        }
        int divisions = 1;
        int bestDivisions = 1;
        int bestDifference = Integer.MAX_VALUE;
        while (divisions <= requestedPopulationSize * 2) {
            int count = (divisions + 1) * (divisions + 2) / 2;
            int difference = Math.abs(count - requestedPopulationSize);
            if (difference < bestDifference) {
                bestDifference = difference;
                bestDivisions = divisions;
            } else if (count > requestedPopulationSize && difference > bestDifference) {
                break;
            }
            divisions++;
        }
        int count = (bestDivisions + 1) * (bestDivisions + 2) / 2;
        double[][] result = new double[count][3];
        int index = 0;
        for (int i = 0; i <= bestDivisions; i++) {
            for (int j = 0; j <= bestDivisions - i; j++) {
                int k = bestDivisions - i - j;
                result[index++] = new double[]{
                        (double) i / bestDivisions,
                        (double) j / bestDivisions,
                        (double) k / bestDivisions
                };
            }
        }
        return result;
    }

    /** Returns each subproblem's nearest weight vectors, including itself. */
    static int[][] buildNeighborhoods(double[][] weights, int neighborhoodSize) {
        if (weights == null || weights.length == 0
                || neighborhoodSize < 1 || neighborhoodSize > weights.length) {
            throw new IllegalArgumentException("Invalid MOEA/D neighborhood configuration");
        }
        int[][] result = new int[weights.length][neighborhoodSize];
        for (int i = 0; i < weights.length; i++) {
            final int index = i;
            Integer[] order = new Integer[weights.length];
            for (int j = 0; j < order.length; j++) order[j] = j;
            Arrays.sort(order, Comparator
                    .comparingDouble((Integer j) -> euclideanDistance(weights[index], weights[j]))
                    .thenComparingInt(Integer::intValue));
            for (int j = 0; j < neighborhoodSize; j++) result[i][j] = order[j];
        }
        return result;
    }

    static double euclideanDistance(double[] a, double[] b) {
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            double delta = a[i] - b[i];
            sum += delta * delta;
        }
        return Math.sqrt(sum);
    }

    static double tchebycheff(double[] objectives, double[] weights,
                              double[] ideal, double[] nadir) {
        double maximum = 0;
        for (int i = 0; i < 3; i++) {
            double range = Math.max(1e-12, nadir[i] - ideal[i]);
            double normalized = Math.abs(objectives[i] - ideal[i]) / range;
            maximum = Math.max(maximum, Math.max(1e-6, weights[i]) * normalized);
        }
        return maximum;
    }

    private static void updateIdealNadir(double[] objectives, double[] ideal, double[] nadir) {
        for (int i = 0; i < 3; i++) {
            ideal[i] = Math.min(ideal[i], objectives[i]);
            nadir[i] = Math.max(nadir[i], objectives[i]);
        }
    }

    private static int[] shuffledIndices(int size, Random random) {
        int[] values = new int[size];
        for (int i = 0; i < size; i++) values[i] = i;
        shuffle(values, random);
        return values;
    }

    private static void shuffle(int[] values, Random random) {
        for (int i = values.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int temporary = values[i];
            values[i] = values[j];
            values[j] = temporary;
        }
    }

    private static PlacementSolution selectBalancedPopulation(int[][] population, double[][] objectives) {
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (double[] values : objectives) {
            for (int k = 0; k < 3; k++) {
                min[k] = Math.min(min[k], values[k]);
                max[k] = Math.max(max[k], values[k]);
            }
        }
        int best = 0;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < objectives.length; i++) {
            double score = 0;
            for (int k = 0; k < 3; k++) {
                double range = max[k] - min[k];
                if (range > 1e-12) score += (objectives[i][k] - min[k]) / range;
            }
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return new PlacementSolution(population[best]);
    }

    private static PlacementSolution repairOrFallback(Dataset d, PlacementSolution candidate,
                                                        PlacementSolution feasibleFallback) {
        try {
            return REPAIR.repair(d, candidate);
        } catch (IllegalStateException deadEnd) {
            // Keep the search population feasible without restarting an expensive random-repair loop.
            return feasibleFallback.copy();
        }
    }
    private static double[] randomWeights(Random r){double a=r.nextDouble(),b=r.nextDouble(),c=r.nextDouble(),sum=a+b+c;return new double[]{a/sum,b/sum,c/sum};}
    private static double scalar(double[] f,double[] w){double s=0;for(int i=0;i<3;i++)s+=w[i]*f[i];return s;}
    private static double tcheby(double[] f,double[] w,double[] ideal){double max=0;for(int i=0;i<3;i++)max=Math.max(max,Math.max(1e-6,w[i])*Math.abs(f[i]-ideal[i]));return max;}
    private static int bestIndex(double[] scores,Random r){int best=0;for(int i=1;i<scores.length;i++)if(scores[i]<scores[best])best=i;return best;}
}
