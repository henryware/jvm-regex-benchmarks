# Versus indexOf
	Java's index of is quadratic in 

	String haystack = "a".repeat(n);
	Striang needle = "a".repeat(m - 1) + "b";

# Pending library upgrades (noted 2026-12-03)
Benchmark old vs new side by side, then bump project.scala.

| Library            | Current | New    | Engines              | Release notes                                   |
|--------------------|---------|--------|----------------------|-------------------------------------------------|
| org.jruby.joni     | 2.2.7   | 2.2.12 | Joni, JoniUTF16      | security/robustness: expansion overflow, invalid-Unicode loop |
| com.google.re2j    | 1.8     | 1.9    | Re2J                 | security: 500k-instruction program cap, case-fold loop fix |
| dk.brics:automaton | 1.12-4  | 1.13-1 | DkBrics, BricsScreen | correctness fixes; new MatchOnlyRunAutomaton    |

	make bench-versions ENGINES=Joni,Joni@2.2.12,JoniUTF16,JoniUTF16@2.2.12,DkBrics,DkBrics@1.13-1,BricsScreen,BricsScreen@1.13-1,Re2J,Re2J@1.9

Full run is ~30h; add JMH_ARGS="-p index=6,8,10,12,14,16,18,20,22" to halve it.

Watch for:
- Re2J 1.9 may reject the larger Compile_Jumbo patterns (instruction cap): cells show as "only in base".
- brics 1.13-1 rejects unescaped reserved chars (e.g. "*a"): check .zlog for "not available".

After bumping brics: switch DkBrics.hasPartialMatch to MatchOnlyRunAutomaton
(linear `.*re` scan; current AutomatonMatcher.find is O(n²)), and compare before/after.
BricsScreen already uses the same algorithm via star.lazyRun.
