package com.vmplacement.model;

import java.util.Arrays;

/**
 * Chromosome representation from the paper:
 * index = VM id, value = PM id. -1 is used internally for an unassigned VM.
 */
public final class PlacementSolution {
    private final int[] placement;

    public PlacementSolution(int[] placement) {
        if (placement == null || placement.length == 0) {
            throw new IllegalArgumentException("Placement must not be null or empty");
        }
        this.placement = Arrays.copyOf(placement, placement.length);
    }

    public int size() {
        return placement.length;
    }

    public int getHost(int vmId) {
        return placement[vmId];
    }

    public void setHost(int vmId, int pmId) {
        placement[vmId] = pmId;
    }

    public int[] toArray() {
        return Arrays.copyOf(placement, placement.length);
    }

    public PlacementSolution copy() {
        return new PlacementSolution(placement);
    }

    @Override
    public String toString() {
        return Arrays.toString(placement);
    }
}
