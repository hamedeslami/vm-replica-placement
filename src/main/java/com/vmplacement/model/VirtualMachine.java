package com.vmplacement.model;

public record VirtualMachine(
        int id,
        long ramRequiredMiB,
        int cpuRequiredCores,
        int type
) {
    public VirtualMachine {
        if (id < 0) throw new IllegalArgumentException("VM id must be >= 0");
        if (ramRequiredMiB <= 0) throw new IllegalArgumentException("RAM requirement must be > 0");
        if (cpuRequiredCores <= 0) throw new IllegalArgumentException("CPU requirement must be > 0");
        if (type <= 0) throw new IllegalArgumentException("VM type must be > 0");
    }
}
