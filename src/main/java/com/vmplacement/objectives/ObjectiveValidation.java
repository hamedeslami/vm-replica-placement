package com.vmplacement.objectives;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PlacementSolution;

final class ObjectiveValidation {
    private ObjectiveValidation() {}

    static void requireCompletePlacement(Dataset dataset, PlacementSolution solution) {
        if (dataset == null) throw new IllegalArgumentException("Dataset is required");
        if (solution == null) throw new IllegalArgumentException("Placement solution is required");
        if (solution.size() != dataset.numberOfVms()) {
            throw new IllegalArgumentException("Solution length must equal the number of VMs");
        }
        for (int vmId = 0; vmId < solution.size(); vmId++) {
            int pmId = solution.getHost(vmId);
            if (pmId < 0 || pmId >= dataset.numberOfPms()) {
                throw new IllegalArgumentException(
                        "VM " + vmId + " has an invalid or unassigned PM id: " + pmId);
            }
        }
    }
}
