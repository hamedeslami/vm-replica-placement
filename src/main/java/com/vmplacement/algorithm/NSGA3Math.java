package com.vmplacement.algorithm;

import java.util.*;

/** Pure NSGA-III primitives, exposed separately so they can be verified with hand-computed cases. */
public final class NSGA3Math {
    private NSGA3Math() {}

    /** All objectives are minimized. */
    public static boolean dominates(double[] a, double[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length)
            throw new IllegalArgumentException("Objective vectors must have the same non-zero length");
        boolean strictlyBetter = false;
        for (int i = 0; i < a.length; i++) {
            if (!Double.isFinite(a[i]) || !Double.isFinite(b[i]))
                throw new IllegalArgumentException("Objective values must be finite");
            if (a[i] > b[i]) return false;
            if (a[i] < b[i]) strictlyBetter = true;
        }
        return strictlyBetter;
    }

    /** Returns fronts as indices into objectiveVectors; equal vectors remain in the same front. */
    public static List<List<Integer>> nonDominatedSort(List<double[]> objectiveVectors) {
        Objects.requireNonNull(objectiveVectors, "objectiveVectors");
        int n = objectiveVectors.size();
        if (n == 0) return List.of();
        int m = objectiveVectors.get(0).length;
        if (m == 0) throw new IllegalArgumentException("At least one objective is required");
        for (double[] v : objectiveVectors) {
            if (v == null || v.length != m) throw new IllegalArgumentException("Inconsistent objective dimensions");
            for (double x : v) if (!Double.isFinite(x)) throw new IllegalArgumentException("Objective values must be finite");
        }
        List<List<Integer>> dominates = new ArrayList<>(n);
        int[] dominationCount = new int[n];
        List<Integer> first = new ArrayList<>();
        for (int p = 0; p < n; p++) {
            List<Integer> pDominates = new ArrayList<>();
            for (int q = 0; q < n; q++) {
                if (p == q) continue;
                if (dominates(objectiveVectors.get(p), objectiveVectors.get(q))) pDominates.add(q);
                else if (dominates(objectiveVectors.get(q), objectiveVectors.get(p))) dominationCount[p]++;
            }
            dominates.add(pDominates);
            if (dominationCount[p] == 0) first.add(p);
        }
        List<List<Integer>> fronts = new ArrayList<>();
        fronts.add(first);
        for (int rank = 0; rank < fronts.size() && !fronts.get(rank).isEmpty(); rank++) {
            List<Integer> next = new ArrayList<>();
            for (int p : fronts.get(rank)) {
                for (int q : dominates.get(p)) {
                    if (--dominationCount[q] == 0) next.add(q);
                }
            }
            if (!next.isEmpty()) fronts.add(next);
        }
        return fronts.stream().map(List::copyOf).toList();
    }

    /** Das-Dennis reference directions on the unit simplex. */
    public static List<double[]> generateReferenceDirections(int objectives, int divisions) {
        if (objectives < 2 || divisions < 1) throw new IllegalArgumentException("Invalid reference direction dimensions");
        List<double[]> result = new ArrayList<>();
        compositions(result, new int[objectives], 0, divisions);
        for (double[] direction : result) for (int i = 0; i < direction.length; i++) direction[i] /= divisions;
        return List.copyOf(result);
    }

    private static void compositions(List<double[]> out, int[] current, int index, int remaining) {
        if (index == current.length - 1) {
            current[index] = remaining;
            double[] point = new double[current.length];
            for (int i = 0; i < current.length; i++) point[i] = current[i];
            out.add(point);
            return;
        }
        for (int value = 0; value <= remaining; value++) {
            current[index] = value;
            compositions(out, current, index + 1, remaining - value);
        }
    }

    /** Euclidean distance from point to the ray through the origin in direction. */
    public static double perpendicularDistance(double[] point, double[] direction) {
        if (point == null || direction == null || point.length == 0 || point.length != direction.length)
            throw new IllegalArgumentException("Point and direction dimensions must match");
        double dot = 0, normSquared = 0;
        for (int i = 0; i < point.length; i++) {
            if (!Double.isFinite(point[i]) || !Double.isFinite(direction[i])) throw new IllegalArgumentException("Values must be finite");
            dot += point[i] * direction[i];
            normSquared += direction[i] * direction[i];
        }
        if (normSquared == 0) throw new IllegalArgumentException("Reference direction cannot be zero");
        double scale = dot / normSquared;
        double distanceSquared = 0;
        for (int i = 0; i < point.length; i++) {
            double delta = point[i] - scale * direction[i];
            distanceSquared += delta * delta;
        }
        return Math.sqrt(distanceSquared);
    }

    public record NicheCandidate(int index, int referenceIndex, double distance) {}

    /** NSGA-III niching: least-populated reference first; nearest if empty, random otherwise. */
    public static List<Integer> selectByNiching(List<NicheCandidate> candidates, int[] nicheCounts,
                                                 int slots, Random random) {
        Objects.requireNonNull(candidates); Objects.requireNonNull(nicheCounts); Objects.requireNonNull(random);
        if (slots < 0) throw new IllegalArgumentException("slots cannot be negative");
        List<List<NicheCandidate>> buckets = new ArrayList<>();
        for (int ignored : nicheCounts) buckets.add(new ArrayList<>());
        for (NicheCandidate c : candidates) {
            if (c.referenceIndex() < 0 || c.referenceIndex() >= nicheCounts.length || !Double.isFinite(c.distance()))
                throw new IllegalArgumentException("Invalid niche candidate");
            buckets.get(c.referenceIndex()).add(c);
        }
        int[] counts = nicheCounts.clone();
        List<Integer> selected = new ArrayList<>();
        while (selected.size() < slots) {
            int minimum = Integer.MAX_VALUE;
            List<Integer> eligible = new ArrayList<>();
            for (int i = 0; i < buckets.size(); i++) {
                if (buckets.get(i).isEmpty()) continue;
                if (counts[i] < minimum) { minimum = counts[i]; eligible.clear(); eligible.add(i); }
                else if (counts[i] == minimum) eligible.add(i);
            }
            if (eligible.isEmpty()) break;
            int reference = eligible.get(random.nextInt(eligible.size()));
            List<NicheCandidate> bucket = buckets.get(reference);
            int chosenIndex;
            if (counts[reference] == 0) {
                chosenIndex = 0;
                for (int i = 1; i < bucket.size(); i++)
                    if (bucket.get(i).distance() < bucket.get(chosenIndex).distance()) chosenIndex = i;
            } else chosenIndex = random.nextInt(bucket.size());
            NicheCandidate chosen = bucket.remove(chosenIndex);
            selected.add(chosen.index());
            counts[reference]++;
        }
        return List.copyOf(selected);
    }
}
