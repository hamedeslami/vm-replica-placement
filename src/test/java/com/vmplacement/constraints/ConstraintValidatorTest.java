package com.vmplacement.constraints;

import com.vmplacement.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConstraintValidatorTest {

    private Dataset dataset() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 3.0, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        return new Dataset(
                pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{{0, 10}, {10, 0}}
        );
    }

    @Test
    void acceptsFeasiblePlacement() {
        Dataset dataset = dataset();
        PlacementSolution solution = new PlacementSolution(new int[]{0, 0, 1});

        ConstraintValidator validator = new ConstraintValidator();
        assertTrue(validator.isFeasible(dataset, solution));
    }

    @Test
    void detectsCpuAndRamOverCapacity() {
        Dataset dataset = dataset();
        // PM 0 receives 2 VMs: CPU 8 fits, RAM 8000 fits exactly.
        // Add the third VM to PM 0: both CPU and RAM exceed capacity.
        PlacementSolution solution = new PlacementSolution(new int[]{0, 0, 0});

        List<ConstraintViolation> violations =
                new ConstraintValidator().validate(dataset, solution);

        assertTrue(violations.stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.CPU_CAPACITY));
        assertTrue(violations.stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.RAM_CAPACITY));
    }

    @Test
    void detectsPrimaryReplicaOnSamePm() {
        Dataset dataset = dataset();
        PlacementSolution solution = new PlacementSolution(new int[]{0, 1, 0});

        List<ConstraintViolation> violations =
                new ConstraintValidator().validate(dataset, solution);

        assertTrue(violations.stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.PRIMARY_REPLICA_COLOCATION));
    }

    @Test
    void rejectsReplicaOnHardwareWeakerThanPrimaryHost() {
        Dataset dataset = dataset();
        // Primary VM 0 is on the 3.0 GHz PM; its replica is on the 2.5 GHz PM.
        PlacementSolution solution = new PlacementSolution(new int[]{1, 0, 0});

        List<ConstraintViolation> violations =
                new ConstraintValidator().validate(dataset, solution);

        assertTrue(violations.stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.REPLICA_HARDWARE_INCOMPATIBLE));
        assertFalse(new ConstraintValidator().isFeasible(dataset, solution));
    }

    @Test
    void acceptsReplicaOnHardwareAtLeastAsStrongAsPrimaryHost() {
        Dataset dataset = dataset();
        PlacementSolution solution = new PlacementSolution(new int[]{0, 0, 1});
        assertTrue(new ConstraintValidator().isFeasible(dataset, solution));
    }

    @Test
    void rejectsReplicaOnExactlyEqualHardware() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 2.5, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{{0, 1}, {1, 0}});
        PlacementSolution solution = new PlacementSolution(new int[]{0, 0, 1});

        ConstraintValidator validator = new ConstraintValidator();
        assertFalse(validator.isFeasible(dataset, solution));
        assertTrue(validator.validate(dataset, solution).stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.REPLICA_HARDWARE_INCOMPATIBLE));
    }

    @Test
    void acceptsStrictlyStrongerRamWhenCpuAndClockAreEqual() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 16_000, 8, 2.5, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{{0, 1}, {1, 0}});
        assertTrue(new ConstraintValidator().isFeasible(dataset,
                new PlacementSolution(new int[]{0, 0, 1})));
    }

    @Test
    void detectsUnassignedAndInvalidPm() {
        Dataset dataset = dataset();
        PlacementSolution solution = new PlacementSolution(new int[]{-1, 7, 1});

        List<ConstraintViolation> violations =
                new ConstraintValidator().validate(dataset, solution);

        assertTrue(violations.stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.UNASSIGNED_VM));
        assertTrue(violations.stream().anyMatch(v ->
                v.type() == ConstraintViolation.Type.INVALID_PM_ID));
    }
}
