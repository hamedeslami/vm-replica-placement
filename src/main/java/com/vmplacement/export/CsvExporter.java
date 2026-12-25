
package com.vmplacement.export;

import com.vmplacement.model.Dataset;
import com.vmplacement.model.PhysicalMachine;
import com.vmplacement.model.PlacementSolution;
import com.vmplacement.model.VmReplicaMapping;
import com.vmplacement.constraints.ConstraintValidator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class CsvExporter {

    private CsvExporter() {}

    public static void exportReplicaPlacement(
            Dataset dataset,
            PlacementSolution solution,
            String algorithm,
            Path outputPath
    ) throws IOException {

        if (!new ConstraintValidator().isFeasible(dataset, solution)) {
            throw new IllegalArgumentException("Cannot export an infeasible placement");
        }

        StringBuilder csv = new StringBuilder();

        csv.append(
                "Algorithm," +
                "PrimaryVmId,ReplicaVmId," +
                "PrimaryPmId,ReplicaPmId," +
                "Distance," +
                "PrimaryPmRamMiB,ReplicaPmRamMiB,RamComparison," +
                "PrimaryPmCpuCores,ReplicaPmCpuCores,CpuCoresComparison," +
                "PrimaryPmClockGHz,ReplicaPmClockGHz,ClockComparison," +
                "StrictHardwareSuperiority,PerformanceDegradation\n"
        );

        for (VmReplicaMapping mapping : dataset.replicaMappings()) {

            int primaryVmId = mapping.primaryVmId();
            int primaryPmId = solution.getHost(primaryVmId);

            validateHost(dataset, primaryVmId, primaryPmId);

            PhysicalMachine primaryPm = dataset.pm(primaryPmId);

            for (int replicaVmId : mapping.replicaVmIds()) {

                int replicaPmId = solution.getHost(replicaVmId);

                validateHost(dataset, replicaVmId, replicaPmId);

                PhysicalMachine replicaPm = dataset.pm(replicaPmId);

                double distance = dataset.distance(
                        primaryPmId,
                        replicaPmId
                );

                String ramComparison = compare(
                        replicaPm.ramCapacityMiB(),
                        primaryPm.ramCapacityMiB()
                );

                String cpuComparison = compare(
                        replicaPm.cpuCapacityCores(),
                        primaryPm.cpuCapacityCores()
                );

                String clockComparison = compare(
                        replicaPm.clockRateGHz(),
                        primaryPm.clockRateGHz()
                );

                boolean performanceDegradation =
                        replicaPm.clockRateGHz() < primaryPm.clockRateGHz();

                csv.append(String.format(
                        java.util.Locale.US,
                        "%s,%d,%d,%d,%d,%.4f,%d,%d,%s,%d,%d,%s,%.2f,%.2f,%s,%s,%s%n",
                        algorithm,
                        primaryVmId,
                        replicaVmId,
                        primaryPmId,
                        replicaPmId,
                        distance,
                        primaryPm.ramCapacityMiB(),
                        replicaPm.ramCapacityMiB(),
                        ramComparison,
                        primaryPm.cpuCapacityCores(),
                        replicaPm.cpuCapacityCores(),
                        cpuComparison,
                        primaryPm.clockRateGHz(),
                        replicaPm.clockRateGHz(),
                        clockComparison,
                        ConstraintValidator.hardwareStrictlyStronger(replicaPm, primaryPm),
                        performanceDegradation
                ));
            }
        }

        Path parent = outputPath.getParent();

        if (parent != null) {
            Files.createDirectories(parent);
        }

        Files.writeString(
                outputPath,
                csv.toString(),
                StandardCharsets.UTF_8
        );

        System.out.println(
                "Replica placement CSV exported: " +
                outputPath.toAbsolutePath()
        );
    }

    private static String compare(double replicaValue, double primaryValue) {

        if (replicaValue > primaryValue) {
            return "REPLICA_STRONGER";
        }

        if (replicaValue < primaryValue) {
            return "REPLICA_WEAKER";
        }

        return "EQUAL";
    }

    private static void validateHost(
            Dataset dataset,
            int vmId,
            int pmId
    ) {
        if (pmId < 0 || pmId >= dataset.numberOfPms()) {
            throw new IllegalStateException(
                    "VM " + vmId + " has invalid or unassigned PM: " + pmId
            );
        }
    }
}
