package com.vmplacement.model;

import java.util.*;

public final class Dataset {
    private final List<PhysicalMachine> physicalMachines;
    private final List<VirtualMachine> virtualMachines;
    private final List<VmReplicaMapping> replicaMappings;
    private final double[][] distances;
    private final Map<Integer, List<Integer>> replicasByPrimary;
    private final Map<Integer, Integer> primaryByReplica;

    public Dataset(
            List<PhysicalMachine> physicalMachines,
            List<VirtualMachine> virtualMachines,
            List<VmReplicaMapping> replicaMappings,
            double[][] distances
    ) {
        this.physicalMachines = List.copyOf(physicalMachines);
        this.virtualMachines = List.copyOf(virtualMachines);
        this.replicaMappings = List.copyOf(replicaMappings);
        this.distances = deepCopy(distances);

        validateContiguousIds();
        validateDistanceMatrix();

        Map<Integer, List<Integer>> byPrimary = new HashMap<>();
        Map<Integer, Integer> byReplica = new HashMap<>();

        for (VmReplicaMapping mapping : this.replicaMappings) {
            requireVmId(mapping.primaryVmId());
            if (byPrimary.putIfAbsent(mapping.primaryVmId(), mapping.replicaVmIds()) != null) {
                throw new IllegalArgumentException("Duplicate mapping for primary VM " + mapping.primaryVmId());
            }
            for (int replicaId : mapping.replicaVmIds()) {
                requireVmId(replicaId);
                if (byReplica.putIfAbsent(replicaId, mapping.primaryVmId()) != null) {
                    throw new IllegalArgumentException("Replica VM " + replicaId + " has multiple primaries");
                }
            }
        }

        this.replicasByPrimary = Collections.unmodifiableMap(byPrimary);
        this.primaryByReplica = Collections.unmodifiableMap(byReplica);
    }

    private void validateContiguousIds() {
        for (int i = 0; i < physicalMachines.size(); i++) {
            if (physicalMachines.get(i).id() != i) {
                throw new IllegalArgumentException("PM IDs must be contiguous and match list indexes");
            }
        }
        for (int i = 0; i < virtualMachines.size(); i++) {
            if (virtualMachines.get(i).id() != i) {
                throw new IllegalArgumentException("VM IDs must be contiguous and match list indexes");
            }
        }
    }

    private void validateDistanceMatrix() {
        int n = physicalMachines.size();
        if (distances.length != n) {
            throw new IllegalArgumentException("Distance matrix must have N rows");
        }
        for (int i = 0; i < n; i++) {
            if (distances[i].length != n) {
                throw new IllegalArgumentException("Distance matrix must be N x N");
            }
            if (Math.abs(distances[i][i]) > 1e-9) {
                throw new IllegalArgumentException("Distance matrix diagonal must be zero");
            }
            for (int j = 0; j < n; j++) {
                if (!Double.isFinite(distances[i][j]) || distances[i][j] < 0) {
                    throw new IllegalArgumentException("Distances must be finite and non-negative");
                }
                if (Math.abs(distances[i][j] - distances[j][i]) > 1e-9) {
                    throw new IllegalArgumentException("Distance matrix must be symmetric");
                }
            }
        }
    }

    private void requireVmId(int id) {
        if (id < 0 || id >= virtualMachines.size()) {
            throw new IllegalArgumentException("Unknown VM id: " + id);
        }
    }

    private static double[][] deepCopy(double[][] source) {
        if (source == null) throw new IllegalArgumentException("Distance matrix is required");
        double[][] copy = new double[source.length][];
        for (int i = 0; i < source.length; i++) {
            copy[i] = Arrays.copyOf(source[i], source[i].length);
        }
        return copy;
    }

    public int numberOfPms() { return physicalMachines.size(); }
    public int numberOfVms() { return virtualMachines.size(); }
    public int numberOfPrimaryVms() { return virtualMachines.size() - numberOfReplicas(); }
    public int numberOfReplicas() { return primaryByReplica.size(); }

    public List<PhysicalMachine> physicalMachines() { return physicalMachines; }
    public List<VirtualMachine> virtualMachines() { return virtualMachines; }
    public List<VmReplicaMapping> replicaMappings() { return replicaMappings; }

    public PhysicalMachine pm(int id) { return physicalMachines.get(id); }
    public VirtualMachine vm(int id) { return virtualMachines.get(id); }
    public double distance(int pmA, int pmB) { return distances[pmA][pmB]; }

    public List<Integer> replicasOf(int primaryVmId) {
        return replicasByPrimary.getOrDefault(primaryVmId, List.of());
    }

    public OptionalInt primaryOfReplica(int replicaVmId) {
        Integer primary = primaryByReplica.get(replicaVmId);
        return primary == null ? OptionalInt.empty() : OptionalInt.of(primary);
    }

    public boolean hasReplicas(int vmId) {
        return !replicasOf(vmId).isEmpty();
    }

    public boolean isReplica(int vmId) {
        return primaryByReplica.containsKey(vmId);
    }
}
