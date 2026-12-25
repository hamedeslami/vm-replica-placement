package com.vmplacement.model;

import java.util.List;

public record VmReplicaMapping(int primaryVmId, List<Integer> replicaVmIds) {
    public VmReplicaMapping {
        if (primaryVmId < 0) throw new IllegalArgumentException("Primary VM id must be >= 0");
        replicaVmIds = List.copyOf(replicaVmIds);
        if (replicaVmIds.contains(primaryVmId)) {
            throw new IllegalArgumentException("A VM cannot be a replica of itself");
        }
        if (replicaVmIds.stream().distinct().count() != replicaVmIds.size()) {
            throw new IllegalArgumentException("Duplicate replica VM id");
        }
    }
}
