package com.vmplacement.comparison;

import com.vmplacement.algorithm.*;
import com.vmplacement.dataset.DatasetGenerator;
import com.vmplacement.model.Dataset;
import com.vmplacement.objectives.*;

/** Small comparison entry point. Use the same Dataset and seed for every method. */
public final class AllAlgorithmsComparisonMain {
    private AllAlgorithmsComparisonMain() {}
    public static void main(String[] args) {
        int generations=args.length>0?Integer.parseInt(args[0]):100;
        int population=args.length>1?Integer.parseInt(args[1]):25;
        long seed=args.length>2?Long.parseLong(args[2]):42L;
        Dataset dataset=DatasetGenerator.generate(new DatasetGenerator.Config(100,150,0.25,100.0,seed));
        ObjectiveEvaluator evaluator=new ObjectiveEvaluator();
        System.out.printf("Dataset: primary=%d, replicas=%d, PM=%d, generations=%d, population=%d%n",
                dataset.numberOfPrimaryVms(),dataset.numberOfReplicas(),dataset.numberOfPms(),generations,population);
        print("First-Fit",GreedyPlacementAlgorithms.solve(dataset,GreedyPlacementAlgorithms.Strategy.FIRST_FIT),evaluator,dataset);
        print("Next-Fit",GreedyPlacementAlgorithms.solve(dataset,GreedyPlacementAlgorithms.Strategy.NEXT_FIT),evaluator,dataset);
        print("Best-Fit",GreedyPlacementAlgorithms.solve(dataset,GreedyPlacementAlgorithms.Strategy.BEST_FIT),evaluator,dataset);
        print("PSO",MetaheuristicPlacementAlgorithms.pso(dataset,generations,population,seed),evaluator,dataset);
        print("MOEA/D",MetaheuristicPlacementAlgorithms.moead(dataset,generations,population,seed),evaluator,dataset);
        NSGA3Config config=new NSGA3Config(population,generations,6,0.9,1.0/dataset.numberOfVms(),20,100,seed);
        var nsga=new NSGA3Optimizer(dataset,config).optimize();
        var best=nsga.paretoFront().get(0);
        System.out.printf("NSGA-III | Pareto size=%d | activePM=%.0f | distance=%.2f | degradation=%.0f%n",
                nsga.paretoFront().size(),best.objectives().activePhysicalMachines(),best.objectives().totalReplicaDistance(),best.objectives().performanceDegradationCount());
    }
    private static void print(String name,com.vmplacement.model.PlacementSolution s,ObjectiveEvaluator e,Dataset d){
        ObjectiveValues v=e.evaluate(d,s);
        System.out.printf("%s | activePM=%.0f | distance=%.2f | degradation=%.0f%n",name,v.activePhysicalMachines(),v.totalReplicaDistance(),v.performanceDegradationCount());
    }
}
