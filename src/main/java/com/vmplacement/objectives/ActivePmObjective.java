package com.vmplacement.objectives;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

import java.util.HashSet;
import java.util.Set;

/** Minimizes the number of distinct physical machines hosting at least one VM. */
public final class ActivePmObjective implements ObjectiveFunction {
    @Override
    public double evaluate(Dataset dataset, PlacementSolution solution) {
        ObjectiveValidation.requireCompletePlacement(dataset, solution);
        Set<Integer> activePmIds = new HashSet<>();
        for (int vmId = 0; vmId < solution.size(); vmId++) {
            activePmIds.add(solution.getHost(vmId));
        }
        return activePmIds.size();
    }
}
