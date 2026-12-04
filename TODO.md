# Versus indexOf
	Java's index of is quadratic in 

	String haystack = "a".repeat(n);
	Striang needle = "a".repeat(m - 1) + "b";

# Library upgrades to benchmark (bumped in project.scala 2026-12-03)
project.scala now has the new versions; benchmark them against the old ones side by side.

| Library            | Old     | New    | Engines              | Release notes                                   |
|--------------------|---------|--------|----------------------|-------------------------------------------------|
| org.jruby.joni     | 2.2.7   | 2.2.12 | Joni, JoniUTF16      | security/robustness: expansion overflow, invalid-Unicode loop |
| com.google.re2j    | 1.8     | 1.9    | Re2J                 | security: 500k-instruction program cap, case-fold loop fix |
| dk.brics:automaton | 1.12-4  | 1.13-1 | DkBrics, BricsScreen | correctness fixes; new MatchOnlyRunAutomaton    |

	make bench-versions ENGINES=Joni@2.2.7,Joni,JoniUTF16@2.2.7,JoniUTF16,DkBrics@1.12-4,DkBrics,BricsScreen@1.12-4,BricsScreen,Re2J@1.8,Re2J

Full run is ~30h; add JMH_ARGS="-p index=6,8,10,12,14,16,18,20,22" to halve it.

Watch for:
- Re2J 1.9 may reject the larger Compile_Jumbo patterns (instruction cap): cells show as "only in base".
  Since the adapters are now compiled against the new versions, an old version
  that is not binary compatible shows as "not available" for its @ engine.
- brics 1.13-1 rejects unescaped reserved chars (e.g. "*a"): check .zlog for "not available".

Then: switch DkBrics.hasPartialMatch to MatchOnlyRunAutomaton
(linear `.*re` scan; current AutomatonMatcher.find is O(n²)), and compare before/after.
BricsScreen already uses the same algorithm via star.lazyRun.
