# VM Replica Placement

Java 21 + Maven implementation of the dataset, constraint validation, and repair foundation for the VM replica placement paper.

## Requirements

- JDK 21
- Maven 3.9+

## Run tests

```bash
mvn clean test
```

## Run the demo

```bash
mvn -q package
java -cp target/classes com.vmplacement.Main
```

The demo builds a small deterministic dataset, validates an intentionally infeasible placement, repairs it, and prints the resulting placement and validation report.

## Implemented

- Immutable PM and VM models.
- Explicit primary-to-replica mapping.
- Dataset validation and symmetric distance matrix.
- Heterogeneous dataset generator based on the paper's Table 5 PM/VM types and percentages.
- CPU, RAM, primary/replica separation, and strict replica hardware-superiority validation.
- Deterministic repair procedure inspired by Algorithm 1.
- JUnit tests for constraints, dataset generation, and repair.

## Important modeling notes

1. The paper defines the chromosome as a one-dimensional array of length `M + R`. The array index is the VM ID and the value is its PM ID.
2. PM CPU capacity and VM CPU requirement are represented as core counts. RAM is represented in MiB.
3. Paper tables use GB/TB. This implementation interprets these as binary units (1 GB = 1024 MiB, 1 TB = 1024 GB). Record this assumption in any reproduction report.
4. The paper says PM distances are randomly generated, but the inspected text does not specify the random range or distribution. Therefore `maxDistance` is a required generator parameter, not a claimed paper value.
5. The generator creates exactly `R = round(M * replicaRatio)` replicas, distributes them randomly among primary VMs with at most two replicas per primary, and creates replica VM specifications from the same VM-type distribution. The paper states that replica counts are randomly selected (e.g. 0, 1, or 2); the exact sampling distribution is not specified. This implementation's uniform selection among eligible primaries is an explicit reproducibility choice.
6. Algorithm 1 is not fully operationally specified for every edge case. This implementation:
   - marks every VM on an over-capacity host as needing reassignment;
   - marks both sides of a primary/replica co-location as needing reassignment;
   - reassigns VMs in ascending VM ID order;
   - for a primary with replicas, prefers a valid host minimizing the sum of distances to already placed replicas;
   - for a replica, prefers a valid host minimizing distance to its already placed primary;
   - if no related VM is currently placed, it uses the lowest-ID feasible host;
   - for VMs without replicas, it considers PMs in descending CPU-capacity order.
7. These deterministic choices make the implementation testable, but they are not all uniquely dictated by the paper. Do not claim bit-for-bit reproduction until the authors' original dataset and exact implementation details are available.

## Package layout

- `model`: PM, VM, relationships, placement chromosome, dataset.
- `dataset`: heterogeneous generator.
- `constraints`: validator and repair.
- `Main`: small runnable demonstration.


## Objective functions

The three paper objectives are implemented independently under `com.vmplacement.objectives`:

1. `ActivePmObjective`: number of distinct PMs that host at least one VM.
2. `ReplicaDistanceObjective`: sum of the distance from each primary VM's host to each of its replica hosts.
3. `PerformanceDegradationObjective`: count of primary/replica pairs where the replica host has a lower CPU clock rate than the primary host. This is the paper's potential-degradation proxy, not a runtime benchmark.

`ObjectiveEvaluator` returns all three values in that order through `ObjectiveValues.toArray()`. Under the strict replica hardware-superiority constraint used in this experiment, performance degradation is structurally zero for every feasible placement. Therefore NSGA-III optimizes the two non-constant objectives only: active PM count and total replica distance. The degradation count remains in `ObjectiveValues` and every CSV row as a hard-constraint diagnostic; it is not included in dominance, normalization, reference-direction association, or compromise selection. Objective evaluation rejects incomplete placements and out-of-range PM IDs; feasibility constraints should still be checked with `ConstraintValidator` before evaluating a candidate for the optimizer.

## NSGA-III implementation

The project now includes a dependency-free integer-coded NSGA-III implementation under
`com.vmplacement.algorithm`:

- A shared constructive feasible initializer: a group-aware First-Fit seed placement, with Next-Fit fallback, followed by atomic primary/replica-group relocation to diversify the initial population without violating capacity or strict hardware constraints.
- Half-uniform crossover: exactly half of the differing chromosome positions are exchanged.
- Polynomial mutation followed by rounding/clamping to a valid PM identifier.
- Fast non-dominated sorting and reference-direction niching for environmental selection.
- Independently testable NSGA-III primitives: dominance, non-dominated sorting, Das-Dennis reference directions, perpendicular distance, and niching.
- Two varying minimization objectives under the strict-hardware experiment (active PM count and total replica distance); performance degradation remains an exported feasibility diagnostic and is excluded from NSGA-III selection because the hard constraint makes it identically zero.
- Feasibility is restored after variation using `SolutionRepair`; if repair reaches a dead end, the algorithm falls back to a known-feasible seed individual rather than repeatedly repairing fully random chromosomes.

For repeated large-dataset repairs, `SolutionRepair` precomputes the actual PM-id candidate lists for each distinct VM resource profile and each primary-hardware/replica-resource profile once per dataset. It reuses these lists across offspring repairs; dynamic RAM/CPU availability is still evaluated against the current partial placement. Thus it avoids rescanning PMs that cannot satisfy the static hard constraints without dropping any eligible PM. Repair is feasibility-only: it enumerates every PM satisfying the hard constraints and makes a deterministic pseudo-random choice from that complete eligible set. It does not rank or discard eligible PMs using replica distance, active-PM impact, or a hardware-capability preference. The complete repaired chromosome is evaluated against all three reported metrics. NSGA-III dominance, normalization, and reference-point niching use only active PM count and replica distance; performance degradation remains a diagnostic field.

The comparison runner prints NSGA-III progress at approximately ten evenly spaced checkpoints. Its CSV appends repair diagnostics: number of repair calls, failed repairs, fallbacks to the fixed feasible seed, VMs flagged for reinsertion, hard-eligible PM candidates examined (rather than the full PM count for every VM), and profile-cache builds. These metrics make it possible to distinguish useful offspring repair from repeated fallback to the same seed.

`NSGA3Config` exposes population size, generations, reference divisions, crossover and mutation
parameters, repair retries, and random seed. Parameters not explicitly fixed by the paper are
configuration choices and must be reported in experiment results. The `Main` class uses a small
30-generation run only as a smoke-test/demo, not as a reproduction of the paper's full experiments.

### Reproduction limitation: OS compatibility

Section 3 of the paper names OS compatibility as one of the four constraints. It describes handling
OS requirements by grouping VMs with comparable OS needs and distributing PMs according to the
provider's known OS ratios. However, the experimental dataset specification used in this project
does not provide per-VM/per-PM OS labels, OS ratios, or a complete compatibility matrix. Therefore
this code currently enforces CPU, RAM, and primary/replica separation, but does **not** claim to
reproduce the OS constraint. Do not silently invent OS labels or ratios; add them only when a
source dataset or an explicit experimental assumption is available.

### NSGA-III implementation note

This is a research-oriented implementation intended to make the algorithm and operators inspectable.
It should be validated against known NSGA-III benchmark problems and then against the paper's
reported experiment settings before claiming numerical reproduction. In particular, the paper
references pymoo defaults and does not fully specify every operator parameter in its text.

## ZDT1 benchmark (continuous NSGA-III validation)

A separate continuous benchmark harness is included under `com.vmplacement.benchmark`.
It does **not** replace or alter the integer VM-placement operators. ZDT1 uses real-valued
vectors in `[0,1]^30`, simulated binary crossover (SBX), polynomial mutation, two-objective
Das-Dennis reference directions, NSGA-III environmental selection, and the analytical
Pareto front `f2 = 1 - sqrt(f1)`.

Run with Java 21 after compiling the project:

```bash
java -cp target/classes com.vmplacement.benchmark.Zdt1BenchmarkMain
```

Optional arguments: `variables population generations divisions seed`.
Defaults: `30 100 500 99 20261210`.

The runner reports IGD (1000 evenly spaced points on the analytical front) and exact
2D hypervolume for reference point `(1.1, 1.1)`. The theoretical continuous-front
hypervolume for this reference point is approximately `0.87666667`; finite population
and finite generations produce a lower approximation.

A five-seed smoke experiment (`seeds 1..5`, 30 variables, population 100, 500 generations,
99 reference divisions) produced:

| Seed | IGD | Hypervolume |
|---:|---:|---:|
| 1 | 0.00387442 | 0.87156145 |
| 2 | 0.00388191 | 0.87153978 |
| 3 | 0.00388147 | 0.87153404 |
| 4 | 0.00387643 | 0.87152904 |
| 5 | 0.00387629 | 0.87154396 |

These are smoke-benchmark results for this implementation and configuration, not a
claim of state-of-the-art performance or a statistical comparison against other algorithms.
The JUnit tests are included but were not executed in this environment because Maven is
not installed. Main sources were compiled with `javac --release 21` and the benchmark was
executed directly.

## Paper-scale experiment (7,500 primary VMs / 4,000 PMs)

Run the paper-scale experiment with the 4,000-generation setting:

```bash
java -Xms512m -Xmx3g -cp target/classes com.vmplacement.PaperScaleExperimentMain
```

An optional first argument overrides the generation count for a timing trial, e.g. `...PaperScaleExperimentMain 10`.
The runner prints progress every 100 generations. It uses population 25, replica ratio 0.25, and seed 2026.

Important reproducibility limits: the paper does not specify the random distance range/distribution, so this runner currently uses `maxDistance=100` as an explicit assumption. PM clock rates in `DatasetGenerator` are also generator-defined values and must be checked against the paper's original data before interpreting objective 3 as an exact reproduction.

For large heterogeneous datasets, repair reinsertion processes each affected primary/replica group together: the primary is placed first, followed by its replicas ordered by descending CPU requirement and then RAM requirement. Unrelated VMs are reinserted after affected replica groups. The paper does not specify the invalid-VM reinsertion order; this deterministic group-aware ordering prevents a moved primary from leaving its old replicas on incompatible hardware and reduces greedy dead-ends.

## CloudSim Plus integration (first runnable scenario)

The project includes a small CloudSim Plus adapter under
`com.vmplacement.simulation`. It takes a feasible `PlacementSolution`, creates
one CloudSim `Host` per physical machine and one CloudSim `Vm` per virtual
machine, then uses a fixed `VmAllocationPolicySimple` host-selection function
so each VM is requested on the PM selected by NSGA-III. One synthetic Cloudlet
is submitted per VM to verify execution end-to-end.

Run the small example with:

```bash
mvn -q -DskipTests package dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
java -cp "target/classes:$(cat target/classpath.txt)" com.vmplacement.simulation.CloudSimDemoMain
```

On Windows PowerShell, use Maven's dependency plugin to build the runtime classpath:

```powershell
mvn -q dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
java -cp "target/classes;$(Get-Content target/classpath.txt)" com.vmplacement.simulation.CloudSimDemoMain
```

Modeling assumptions for this initial integration:

- PM clock rate is mapped to PE capacity as `GHz * 1000` MIPS.
- Each VM PE requests 1000 MIPS; the paper does not provide a CloudSim workload model.
- Host/VM bandwidth and storage are temporary simulation values because the current
  placement dataset contains no bandwidth or disk fields.
- Cloudlet length defaults to 10,000 MI and is only a demonstration workload.
- This is a static placement simulation. It does not model replica failover,
  migration, network topology, or OS compatibility.

The CloudSim integration has been added to the source project, but it must be
compiled and executed with Maven dependency resolution on a machine with access
to Maven Central before treating the runtime integration as verified.

## Scalable feasible population initialization

PSO, MOEA/D, and NSGA-III share `FeasiblePlacementInitializer`. It first builds one complete feasible placement using the group-aware First-Fit constructive baseline (Next-Fit is the fallback). It then diversifies the initial population by relocating complete primary/replica groups atomically while maintaining RAM, CPU, primary/replica separation, and strict hardware-superiority constraints.

This replaces the previous strategy of generating a fully random chromosome and repeatedly invoking repair. That strategy scales poorly because a chromosome contains every VM assignment and repair can repeatedly revisit thousands of PM candidates. During evolution, a failed repair now falls back to a previously validated feasible seed instead of launching another unbounded-cost initialization loop.

The initializer is deterministic for a fixed dataset and seed. It is a heuristic, not a proof of global feasibility: if both constructive baselines fail, the experiment must stop and report initializer failure rather than label the dataset infeasible. Large-scale performance and success still require validation with the paper-scale pilot.

## Comparative algorithms (initial implementations)

The `com.vmplacement.comparison` package adds executable baselines for First-Fit,
Next-Fit, Best-Fit, a discrete PSO variant, and a decomposition-based MOEA/D
variant. `AllAlgorithmsComparisonMain` runs them against the same generated
`Dataset` and reports the three objective values separately.

Run a small comparison after compiling the project:

```bash
java -cp target/classes com.vmplacement.comparison.AllAlgorithmsComparisonMain 100 25 42
```

Arguments are generations, population size, and random seed. First-Fit,
Next-Fit, and Best-Fit are constructive heuristics and do not use generations;
the generation/population arguments apply to PSO, MOEA/D, and NSGA-III.

**Reproduction limitation:** the paper reports comparative results for all six
methods, but it does not provide enough implementation detail to reproduce the
exact PSO and MOEA/D operators/configurations. The PSO and MOEA/D classes here
are explicit, runnable discrete adaptations, not verified copies of the
authors' implementations. Best-Fit's distance-aware selection follows the
paper's discussion when related replica hosts are already assigned; when none
is assigned yet, it uses residual capacity as a deterministic fallback.
The paper's exact generated dataset (especially distance matrix) is also not
available, so the reported table values should not be expected to match.

## Six-algorithm comparison experiment

`ComparisonExperimentMain` runs First-Fit, Next-Fit, Best-Fit, discrete PSO,
MOEA/D, and NSGA-III on the exact same generated dataset. It checks feasibility
for every returned solution and writes objective values to CSV. All NSGA-III
first-front solutions are written (not just an arbitrary first member).

Arguments: `generations population seed primaryVMs physicalMachines maxDistance outputCsv`.

Example matching the small 4,000-generation smoke experiment included under
`results/`:

```bash
java -Xms512m -Xmx3g -cp target/classes com.vmplacement.comparison.ComparisonExperimentMain 4000 25 42 100 150 100 results/comparison.csv
```

The included result uses 100 primary VMs, 25 replicas, 150 PMs, population 25,
4,000 generations for the three metaheuristics, and seed 42. All returned
solutions passed CPU, RAM, and primary/replica separation constraints.
This is a small-scale execution check, not the paper-scale experiment.

Important: First-Fit, Next-Fit, and Best-Fit are constructive one-pass methods;
they do not have generations. PSO and MOEA/D are discrete adaptations because
the article does not specify enough implementation detail to reproduce their
exact operators. Their current implementations return one scalarized solution,
while NSGA-III returns a Pareto front. Therefore the CSV preserves the full
NSGA-III front and should not be interpreted as a perfectly like-for-like
statistical comparison. The synthetic distance range and PM clock rates remain
assumptions, and the authors' original dataset is unavailable.


### Strict replica hardware-superiority experiment (extension of paper Scenario 1)

The current experiment intentionally uses a stricter rule than Scenario 1 in
the paper. A replica host must have RAM capacity, CPU-core capacity, and CPU
clock rate each greater than or equal to the primary host, and at least one of
the three specifications must be strictly greater. Equal hardware across all
three dimensions is rejected. The primary and its replica must not share a PM.
This rule is enforced by `ConstraintValidator`, `SolutionRepair`, the greedy
baselines, the metaheuristic repair path, and the CloudSim pre-run validation.

`DatasetGenerator` only assigns replicas to primary VMs for which the generated
PM profiles contain at least one potentially valid strictly stronger host.
It then performs a group-level preflight for every generated primary/replica
group. This is not a proof of global feasibility under aggregate PM capacity;
every completed placement must still pass `ConstraintValidator`.

This strict rule is an explicit modeling extension and must not be reported as
an exact reproduction of paper Scenario 1. It also makes the third objective,
which counts replicas with a lower host CPU clock, identically zero for every
feasible placement because the hard constraint already forbids a lower clock.
Keep degradation in exported results for traceability. The current NSGA-III
implementation optimizes only the two varying objectives (active PM count and
total replica distance); degradation is excluded from dominance, normalization,
reference directions, and compromise selection. If the hardware rule changes,
revisit objective dimensionality before running comparisons.

The First-Fit, Next-Fit, and Best-Fit implementations use deterministic,
constrained-first group ordering and atomic placement of each primary with its
replicas. They may try alternate primary/replica hosts within the current
group, but do not backtrack across previously committed groups. These are
group-aware constructive heuristic variants, not canonical textbook
implementations or exact reproductions of paper pseudocode.
