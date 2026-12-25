package com.vmplacement.comparison;

import com.vmplacement.constraints.*;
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
        if (generations < 0 || populationSize < 2) {
            throw new IllegalArgumentException("PSO requires generations >= 0 and populationSize >= 2");
        }
        Random random = new Random(seed);
        int n = d.numberOfVms();
        int pmCount = d.numberOfPms();
        int[][] positions = new int[populationSize][];
        int[][] personalBest = new int[populationSize][];
        double[][] personalBestObjectives = new double[populationSize][];
        List<ArchiveEntry> archive = new ArrayList<>();
        int archiveCapacity = Math.max(50, populationSize * 4);

        for (int i = 0; i < populationSize; i++) {
            PlacementSolution initial = randomFeasible(d, random);
            positions[i] = initial.toArray();
            personalBest[i] = initial.toArray();
            personalBestObjectives[i] = EVAL.evaluate(d, initial).toArray();
            addToArchive(archive, initial, personalBestObjectives[i], archiveCapacity);
        }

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

                PlacementSolution candidate = repairOrRandom(d, new PlacementSolution(next), random);
                positions[i] = candidate.toArray();
                double[] objectives = EVAL.evaluate(d, candidate).toArray();
                addToArchive(archive, candidate, objectives, archiveCapacity);

                int relation = dominance(objectives, personalBestObjectives[i]);
                if (shouldUpdatePersonalBest(relation, random)) {
                    personalBest[i] = candidate.toArray();
                    personalBestObjectives[i] = objectives.clone();
                }
            }
        }

        if (archive.isEmpty()) throw new IllegalStateException("MOPSO archive is empty");
        // Preserve the existing single-solution comparison API. The complete
        // Pareto archive is used internally; this returns a balanced compromise.
        return selectBalancedCompromise(archive).solution().copy();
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

    public static PlacementSolution moead(Dataset d,int generations,int populationSize,long seed) {
        Random random=new Random(seed); int n=d.numberOfVms(), pmCount=d.numberOfPms();
        int[][] pop=new int[populationSize][n]; double[][] obj=new double[populationSize][3], weights=new double[populationSize][3];
        for(int i=0;i<populationSize;i++) {weights[i]=new double[]{(i+1.0)/(populationSize+1),0.5,1-(i+1.0)/(populationSize+1)}; pop[i]=randomFeasible(d,random).toArray(); obj[i]=EVAL.evaluate(d,new PlacementSolution(pop[i])).toArray();}
        double[] ideal={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        for(double[] f:obj) for(int k=0;k<3;k++) ideal[k]=Math.min(ideal[k],f[k]);
        int neighborhood=Math.max(2,Math.min(10,populationSize/2));
        for(int gen=0;gen<generations;gen++) for(int i=0;i<populationSize;i++) {
            int a=random.nextInt(populationSize), b=random.nextInt(populationSize);
            int[] child=pop[i].clone();
            for(int g=0;g<n;g++) {
                if(random.nextDouble()<0.5) child[g]=pop[random.nextBoolean()?a:b][g];
                if(random.nextDouble()<1.0/n) child[g]=random.nextInt(pmCount);
            }
            PlacementSolution candidate=repairOrRandom(d,new PlacementSolution(child),random);
            double[] f=EVAL.evaluate(d,candidate).toArray();
            for(int k=0;k<3;k++) ideal[k]=Math.min(ideal[k],f[k]);
            // Replace up to neighborhood subproblems when the candidate has a better Tchebycheff value.
            for(int t=0;t<neighborhood;t++) {
                int j=(i+t)%populationSize;
                if(tcheby(f,weights[j],ideal)<tcheby(obj[j],weights[j],ideal)) {pop[j]=candidate.toArray();obj[j]=f.clone();}
            }
        }
        int best=0; double bestScore=Double.POSITIVE_INFINITY;
        double[] balanced={1.0/3,1.0/3,1.0/3};
        for(int i=0;i<populationSize;i++){double s=tcheby(obj[i],balanced,ideal);if(s<bestScore){bestScore=s;best=i;}}
        return new PlacementSolution(pop[best]);
    }

    private static PlacementSolution randomFeasible(Dataset d,Random r) {
        for(int attempt=0;attempt<100;attempt++) {int[] genes=new int[d.numberOfVms()];for(int i=0;i<genes.length;i++)genes[i]=r.nextInt(d.numberOfPms());try{return REPAIR.repair(d,new PlacementSolution(genes));}catch(IllegalStateException ignored){}}
        throw new IllegalStateException("Unable to initialize feasible metaheuristic particle");
    }
    private static PlacementSolution repairOrRandom(Dataset d,PlacementSolution s,Random r){try{return REPAIR.repair(d,s);}catch(IllegalStateException e){return randomFeasible(d,r);}}
    private static double[] randomWeights(Random r){double a=r.nextDouble(),b=r.nextDouble(),c=r.nextDouble(),sum=a+b+c;return new double[]{a/sum,b/sum,c/sum};}
    private static double scalar(double[] f,double[] w){double s=0;for(int i=0;i<3;i++)s+=w[i]*f[i];return s;}
    private static double tcheby(double[] f,double[] w,double[] ideal){double max=0;for(int i=0;i<3;i++)max=Math.max(max,Math.max(1e-6,w[i])*Math.abs(f[i]-ideal[i]));return max;}
    private static int bestIndex(double[] scores,Random r){int best=0;for(int i=1;i<scores.length;i++)if(scores[i]<scores[best])best=i;return best;}
}
