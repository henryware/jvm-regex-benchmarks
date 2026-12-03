# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

JVM regex library benchmarking suite comparing performance of various regex engines: JavaUtil, DkBrics, MonqJFA, RE2/J, Florian, Joni, KMY, JiTrex, and BricsScreen. Uses JMH for benchmarking and Scala 3 with scala-cli as the build tool.

## Commands

```bash
# Start REPL
scala repl .

# Run tests (munit)
scala test .

# Run JMH benchmarks (slow - generates CSV output)
scala run --power --jmh . -- -rf csv

# Generate plots from benchmark CSV
echo "worldofregex.Graph.plot()" | scala repl .

# Compare engine versions in one run (plain name = project.scala version)
# -> plots/Diff_Joni-<old>_vs_Joni-<new>.html
make bench-versions ENGINES=Joni,Joni@2.2.12

# Compare what can't share a JVM (e.g. JVM upgrade): snapshot, change, snapshot, diff
make bench-snapshot               # -> .runs/java-<version>/
make compare                      # two latest snapshots -> plots/Diff_*.html
```

Plots are written to `./plots/` and linked from `./plots/index.html`.

## Architecture

### Core Abstractions (`src/main/scala/WorldOfRegex.scala`)
- `RegexEngine` trait: Stateless factory with `compile(pattern: String): Regex`
- `Regex` trait: Compiled regex with `hasWholeMatch`, `hasPartialMatch`, `locateFirstMatchIn`, `locateAllMatchIn`
- `Location`: Match result with start/end positions and optional subregions

### Engine Adapters
Each regex library has an adapter implementing `RegexEngine`:
- `StandardEngine` trait: Common adapter for libraries mimicking `java.util.regex` API (used by JavaUtil, Florian, Joni, KMY, JiTrex, Re2J)
- Custom adapters for DFA-based engines: `DkBrics`, `MonqJFA`, `BricsScreen`

### Versioned engines (`src/main/scala/VersionedEngine.scala`)
Benchmarks load engines with `VersionedEngine.load(factoryName)`.  `"Joni@2.2.12"` fetches that
library version with coursier and loads it, plus our adapter classes, in a child-first classloader;
only `RegexEngine`/`Regex`/`Matcher`/`Location`/`RegexException` are shared.  Engines need an
entry in `VersionedEngine.libraries`.  Use `VersionedEngine.baseName` when checking engine names.

### Benchmarks (`src/main/scala/Benchmarks.scala`)
Three JMH benchmark classes with different characteristics:
- `Throughput`: Throughput tests on varying text lengths (normal speed)
- `ThroughputSlow`: Throughput tests that can be very slow
- `Latency`: Average time tests for backtracking torture tests (exponentially slow)

Benchmark method names follow `Op_Pattern_Corpus_Outcome` (e.g. `Match_Phone_Ascii_Hit`,
`Locate_Company_Cjk_Miss`); the `Outcome`/`Corpus` slots are dropped when not meaningful.

Test constants and patterns are in `src/main/scala/Constants.scala`.

## Code Style (from CONVENTIONS.md)
- 4-space indentation
- Use munit for tests, scalacheck where appropriate
- Self-documenting code over comments

Commit message should be brief: one line where possible.   Don't mention co-authored by Claude in commit messages.
