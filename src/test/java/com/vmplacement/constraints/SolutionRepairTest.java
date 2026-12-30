package com.vmplacement.constraints;

import com.vmplacement.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SolutionRepairTest {

    @Test
    void repairsPrimaryReplicaColocationAndCapacity() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 3.0, 1),
                new PhysicalMachine(2, 8_000, 8, 3.5, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(
                pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{
                        {0, 10, 20},
                        {10, 0, 5},
                        {20, 5, 0}
                }
        );

        // VM 0 and its replica VM 2 share PM 0; PM 0 also exceeds capacity.
        PlacementSolution invalid = new PlacementSolution(new int[]{0, 0, 0});

        ConstraintValidator validator = new ConstraintValidator();
        assertFalse(validator.isFeasible(dataset, invalid));

        PlacementSolution repaired = new SolutionRepair(validator).repair(dataset, invalid);

        assertTrue(validator.isFeasible(dataset, repaired));
        assertNotEquals(repaired.getHost(0), repaired.getHost(2));
    }

    @Test
    void repairsReplicaHostedOnHardwareWeakerThanPrimaryHost() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 3.0, 1),
                new PhysicalMachine(2, 8_000, 8, 3.5, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(
                pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{
                        {0, 10, 20},
                        {10, 0, 5},
                        {20, 5, 0}
                }
        );

        PlacementSolution invalid = new PlacementSolution(new int[]{1, 0, 0});
        ConstraintValidator validator = new ConstraintValidator();
        assertFalse(validator.isFeasible(dataset, invalid));

        PlacementSolution repaired = new SolutionRepair(validator).repair(dataset, invalid);
        assertTrue(validator.isFeasible(dataset, repaired));
        assertTrue(ConstraintValidator.hardwareStrictlyStronger(
                dataset.pm(repaired.getHost(2)), dataset.pm(repaired.getHost(0))));
    }

    @Test
    void repairsReplicaOnExactlyEqualHardware() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 2.5, 1),
                new PhysicalMachine(2, 16_000, 8, 2.5, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{{0, 1, 2}, {1, 0, 1}, {2, 1, 0}});
        ConstraintValidator validator = new ConstraintValidator();
        PlacementSolution repaired = new SolutionRepair(validator).repair(
                dataset, new PlacementSolution(new int[]{0, 0, 1}));

        assertTrue(validator.isFeasible(dataset, repaired));
        assertTrue(ConstraintValidator.hardwareStrictlyStronger(
                dataset.pm(repaired.getHost(2)), dataset.pm(repaired.getHost(0))));
    }

    @Test
    void reinsertsReplicasWhenTheirPrimaryIsInvalidatedByCapacityOverload() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 16_000, 16, 3.0, 2),
                new PhysicalMachine(2, 8_000, 8, 3.5, 3),
                new PhysicalMachine(3, 32_000, 32, 4.0, 4)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 5_000, 1, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{
                        {0, 1, 2, 3},
                        {1, 0, 1, 2},
                        {2, 1, 0, 1},
                        {3, 2, 1, 0}
                });

        // The primary and an unrelated VM overload PM 0. The replica is still
        // individually valid on PM 1, but must be reinserted if the primary moves.
        PlacementSolution invalid = new PlacementSolution(new int[]{0, 0, 1});
        ConstraintValidator validator = new ConstraintValidator();
        assertFalse(validator.isFeasible(dataset, invalid));

        SolutionRepair repair = new SolutionRepair(validator);
        PlacementSolution repaired = repair.repair(dataset, invalid);

        assertTrue(validator.isFeasible(dataset, repaired));
        assertEquals(3, repair.statistics().invalidVmsFlagged(),
                "The primary, its replica, and the unrelated overloaded VM must all be reinserted");
        assertTrue(ConstraintValidator.hardwareStrictlyStronger(
                dataset.pm(repaired.getHost(2)), dataset.pm(repaired.getHost(0))));
    }

    @Test
    void doesNotPreferClosestReplicaHostDuringRepair() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 16_000, 16, 3.5, 2),
                new PhysicalMachine(2, 16_000, 16, 3.5, 2),
                new PhysicalMachine(3, 2_000, 2, 2.0, 3),
                new PhysicalMachine(4, 2_000, 2, 2.0, 3),
                new PhysicalMachine(5, 2_000, 2, 2.0, 3),
                new PhysicalMachine(6, 2_000, 2, 2.0, 3)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 1_000, 1, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        double[][] distances = new double[7][7];
        for (int i = 0; i < 7; i++) {
            for (int j = 0; j < 7; j++) distances[i][j] = i == j ? 0 : 10;
        }
        distances[0][1] = distances[1][0] = 1;
        distances[0][2] = distances[2][0] = 100;
        Dataset dataset = new Dataset(pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))), distances);
        ConstraintValidator validator = new ConstraintValidator();
        SolutionRepair repair = new SolutionRepair(validator);

        boolean selectedFartherEligibleHost = false;
        for (int unrelatedHost = 3; unrelatedHost <= 6; unrelatedHost++) {
            PlacementSolution invalid = new PlacementSolution(new int[]{0, unrelatedHost, 0});
            PlacementSolution repaired = repair.repair(dataset, invalid);

            assertTrue(validator.isFeasible(dataset, repaired));
            assertEquals(0, repaired.getHost(0),
                    "Only PM 0 has both enough resources and a feasible stronger replica host");
            assertTrue(repaired.getHost(2) == 1 || repaired.getHost(2) == 2,
                    "Both PM 1 and PM 2 satisfy all hard replica constraints");
            if (repaired.getHost(2) == 2) selectedFartherEligibleHost = true;
        }

        assertTrue(selectedFartherEligibleHost,
                "Repair must not always discard the farther PM solely because of the distance objective");
    }

    @Test
    void leavesAlreadyFeasibleSolutionUnchanged() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 3.0, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(
                pms, vms,
                List.of(new VmReplicaMapping(0, List.of(1))),
                new double[][]{{0, 3}, {3, 0}}
        );

        PlacementSolution valid = new PlacementSolution(new int[]{0, 1});
        PlacementSolution repaired = new SolutionRepair(new ConstraintValidator())
                .repair(dataset, valid);

        assertArrayEquals(valid.toArray(), repaired.toArray());
    }

    @Test
    void reusesPrecomputedProfilesAndReportsRepairWork() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 8_000, 8, 2.5, 1),
                new PhysicalMachine(1, 8_000, 8, 3.0, 1),
                new PhysicalMachine(2, 8_000, 8, 3.5, 1)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 4_000, 4, 1),
                new VirtualMachine(1, 4_000, 4, 1),
                new VirtualMachine(2, 2_000, 2, 1)
        );
        Dataset dataset = new Dataset(
                pms, vms,
                List.of(new VmReplicaMapping(0, List.of(2))),
                new double[][]{{0, 10, 20}, {10, 0, 5}, {20, 5, 0}}
        );
        ConstraintValidator validator = new ConstraintValidator();
        SolutionRepair repair = new SolutionRepair(validator);
        PlacementSolution invalid = new PlacementSolution(new int[]{0, 0, 0});

        PlacementSolution first = repair.repair(dataset, invalid);
        PlacementSolution second = repair.repair(dataset, invalid);

        assertTrue(validator.isFeasible(dataset, first));
        assertArrayEquals(first.toArray(), second.toArray());
        SolutionRepair.RepairStatistics statistics = repair.statistics();
        assertEquals(2, statistics.repairCalls());
        assertEquals(0, statistics.failedRepairs());
        assertEquals(1, statistics.profileBuilds());
        assertTrue(statistics.invalidVmsFlagged() > 0);
        assertTrue(statistics.pmCandidatesExamined() > 0);
        assertTrue(statistics.pmCandidatesExamined()
                        < statistics.invalidVmsFlagged() * dataset.numberOfPms(),
                "Repair should scan cached hard-eligible PM lists, not every PM for every invalid VM");
    }
}
