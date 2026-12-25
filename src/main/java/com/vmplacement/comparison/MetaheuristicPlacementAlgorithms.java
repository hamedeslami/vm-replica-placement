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

    public static PlacementSolution pso(Dataset d,int generations,int populationSize,long seed) {
        Random random=new Random(seed); int n=d.numberOfVms(), pmCount=d.numberOfPms();
        int[][] x=new int[populationSize][n], pbest=new int[populationSize][n];
        double[][] velocity=new double[populationSize][n]; double[] pbestScore=new double[populationSize];
        double[][] weights=new double[populationSize][3];
        for(int i=0;i<populationSize;i++) {
            weights[i]=new double[]{1.0/3,1.0/3,1.0/3}; x[i]=randomFeasible(d,random).toArray(); pbest[i]=x[i].clone();
            pbestScore[i]=scalar(EVAL.evaluate(d,new PlacementSolution(x[i])).toArray(),weights[i]);
        }
        for(int gen=0;gen<generations;gen++) {
            int leader=bestIndex(pbestScore,random);
            for(int i=0;i<populationSize;i++) {
                for(int g=0;g<n;g++) {
                    velocity[i][g]=0.45*velocity[i][g]+1.4*random.nextDouble()*(pbest[i][g]-x[i][g])
                            +1.4*random.nextDouble()*(x[leader][g]-x[i][g]);
                    x[i][g]=Math.max(0,Math.min(pmCount-1,(int)Math.round(x[i][g]+velocity[i][g])));
                }
                PlacementSolution repaired=repairOrRandom(d,new PlacementSolution(x[i]),random); x[i]=repaired.toArray();
                double score=scalar(EVAL.evaluate(d,repaired).toArray(),weights[i]);
                if(score<pbestScore[i]) {pbestScore[i]=score;pbest[i]=x[i].clone();}
            }
        }
        // Return best scalarized personal-best particle; report its original three objectives separately.
        int best=bestIndex(pbestScore,random); return new PlacementSolution(pbest[best]);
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
