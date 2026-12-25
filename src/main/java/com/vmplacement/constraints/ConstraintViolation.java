package com.vmplacement.constraints;

public record ConstraintViolation(
        Type type,
        int vmId,
        int pmId,
        String message
) {
    public enum Type {
        UNASSIGNED_VM,
        INVALID_PM_ID,
        CPU_CAPACITY,
        RAM_CAPACITY,
        PRIMARY_REPLICA_COLOCATION,
        REPLICA_HARDWARE_INCOMPATIBLE
    }
}
