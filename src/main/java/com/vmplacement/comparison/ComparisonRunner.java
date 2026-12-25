package com.vmplacement.comparison;

import com.vmplacement.model.*;
import com.vmplacement.objectives.*;
import java.util.*;

/** Runs the constructive baselines and reports the three paper objectives. */
public final class ComparisonRunner {
    public record Row(String algorithm, int activePms, double distance, int degradation) {}
    public List<Row> runGreedy(Dataset dataset) {
        ObjectiveEvaluator evaluator=new ObjectiveEvaluator();
        List<Row> rows=new ArrayList<>();
        for(GreedyPlacementAlgorithms.Strategy s:GreedyPlacementAlgorithms.Strategy.values()) {
            PlacementSolution solution=GreedyPlacementAlgorithms.solve(dataset,s);
            ObjectiveValues v=evaluator.evaluate(dataset,solution);
            rows.add(new Row(s.name(),(int)v.activePhysicalMachines(),v.totalReplicaDistance(),(int)v.performanceDegradationCount()));
        }
        return List.copyOf(rows);
    }
}
