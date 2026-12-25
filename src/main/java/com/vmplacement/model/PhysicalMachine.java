package com.vmplacement.model;

public record PhysicalMachine(
        int id,
        long ramCapacityMiB,
        int cpuCapacityCores,
        double clockRateGHz,
        int type
) {
    public PhysicalMachine {
        if (id < 0) throw new IllegalArgumentException("PM id must be >= 0");
        if (ramCapacityMiB <= 0) throw new IllegalArgumentException("RAM capacity must be > 0");
        if (cpuCapacityCores <= 0) throw new IllegalArgumentException("CPU capacity must be > 0");
        if (clockRateGHz <= 0) throw new IllegalArgumentException("Clock rate must be > 0");
        if (type <= 0) throw new IllegalArgumentException("PM type must be > 0");
    }
}
