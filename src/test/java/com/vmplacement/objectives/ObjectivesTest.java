package com.vmplacement.objectives;

import com.vmplacement.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ObjectivesTest {
    private Dataset dataset() {
        List<PhysicalMachine> pms = List.of(
                new PhysicalMachine(0, 16_000, 16, 3.0, 1),
                new PhysicalMachine(1, 16_000, 16, 2.0, 2),
                new PhysicalMachine(2, 16_000, 16, 3.5, 3),
                new PhysicalMachine(3, 16_000, 16, 2.5, 4)
        );
        List<VirtualMachine> vms = List.of(
                new VirtualMachine(0, 1_000, 1, 1), // primary A
                new VirtualMachine(1, 1_000, 1, 1), // primary B
                new VirtualMachine(2, 1_000, 1, 1), // replica of A
                new VirtualMachine(3, 1_000, 1, 1), // second replica of A
                new VirtualMachine(4, 1_000, 1, 1)  // replica of B
        );
        return new Dataset(
                pms,
                vms,
                List.of(
                        new VmReplicaMapping(0, List.of(2, 3)),
                        new VmReplicaMapping(1, List.of(4))
                ),
                new double[][]{
                        {0, 10, 20, 30},
                        {10, 0, 15, 25},
                        {20, 15, 0, 5},
                        {30, 25, 5, 0}
                }
        );
    }

    @Test
    void countsDistinctActivePhysicalMachines() {
        assertEquals(3.0, new ActivePmObjective().evaluate(
                dataset(), new PlacementSolution(new int[]{0, 1, 2, 2, 1})));
    }

    @Test
    void sumsDistanceForEveryPrimaryReplicaPair() {
        // A: PM0->PM2 = 20, PM0->PM3 = 30; B: PM1->PM0 = 10.
        assertEquals(60.0, new ReplicaDistanceObjective().evaluate(
                dataset(), new PlacementSolution(new int[]{0, 1, 2, 3, 0})));
    }

    @Test
    void countsOnlyReplicasOnSlowerClockHosts() {
        // A on 3.0 GHz: replicas on 3.5 (no degradation) and 2.5 (degradation).
        // B on 2.0 GHz: replica on 3.0 (no degradation).
        assertEquals(1.0, new PerformanceDegradationObjective().evaluate(
                dataset(), new PlacementSolution(new int[]{0, 1, 2, 3, 0})));
    }

    @Test
    void evaluatesAllObjectivesAsSeparateValuesInStableOrder() {
        ObjectiveValues values = new ObjectiveEvaluator().evaluate(
                dataset(), new PlacementSolution(new int[]{0, 1, 2, 3, 0}));

        assertEquals(4.0, values.activePhysicalMachines());
        assertEquals(60.0, values.totalReplicaDistance());
        assertEquals(1.0, values.performanceDegradationCount());
        assertArrayEquals(new double[]{4.0, 60.0, 1.0}, values.toArray());
    }

    @Test
    void rejectsIncompleteOrInvalidPlacements() {
        Dataset dataset = dataset();
        assertThrows(IllegalArgumentException.class,
                () -> new ActivePmObjective().evaluate(dataset, new PlacementSolution(new int[]{0, 1})));
        assertThrows(IllegalArgumentException.class,
                () -> new ReplicaDistanceObjective().evaluate(dataset, new PlacementSolution(new int[]{0, 1, -1, 3, 0})));
    }
}
