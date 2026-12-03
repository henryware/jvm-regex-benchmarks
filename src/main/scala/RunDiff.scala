package worldofregex

import java.io.File

/** Compare two JMH runs and write plots/Diff_<base>_vs_<candidate>.html.
 *
 *  compareVersions diffs versions of an engine benchmarked side by side in
 *  one run ("Joni" vs "Joni@2.2.12", see VersionedEngine).  compare diffs two
 *  separate runs, each either a snapshot directory from RunSnapshot.save (CSV plus
 *  manifest) or a bare jmh-result.csv.  Both runs should come from the same
 *  session on the same machine; across days, noise swamps real changes.  Every (benchmark, engine, index) cell
 *  present in both runs is reported as a speedup: candidate/base for
 *  throughput, base/candidate for average time, so >1 always means faster.
 *  A change counts as real only when the two runs' 99.9% error intervals
 *  don't overlap; everything else is shown greyed out as noise.
 */
object RunDiff {

    case class Run(name: String, manifest: Map[String, String], cells: Map[Key, Measurement]) {
        def engineVersion(engine: String): String = manifest.getOrElse(RunSnapshot.enginePrefix + engine, "")
    }
    case class Key(bench: String, engine: String, index: Int)
    case class Measurement(mode: String, score: Double, error: Double, unit: String)

    case class Change(key: Key, base: Measurement, cand: Measurement) {
        val speedup: Double =
            if base.mode == "avgt" then base.score / cand.score else cand.score / base.score
        val significant: Boolean =
            !base.error.isNaN && !cand.error.isNaN &&
            math.abs(cand.score - base.score) > base.error + cand.error
        def percent: String = f"${(speedup - 1) * 100}%+.1f%%"
    }

    def loadRun(path: String): Run = {
        val f = new File(path)
        val (csv, manifest) =
            if f.isDirectory then (new File(f, RunSnapshot.csvName), RunSnapshot.loadManifest(f))
            else (f, Map.empty[String, String])
        require(csv.isFile, s"no ${csv.getPath}")
        val cells = Graph.loadBenchmarks(csv.getPath).flatMap { r =>
            val score = r("Score").toDouble
            val error = r("Score Error (99.9%)").toDoubleOption.getOrElse(Double.NaN)
            Option.when(score > 0)(
                Key(r("Benchmark").split('.').last, r("Param: factoryName"), r("Param: index").toInt) ->
                Measurement(r("Mode"), score, error, r("Unit")))
        }.toMap
        val name = if f.isDirectory then f.getCanonicalFile.getName else f.getName.stripSuffix(".csv")
        Run(name, manifest, cells)
    }

    /** One page per engine benchmarked at several versions in this CSV,
     *  comparing each version with the next older one.
     */
    def compareVersions(csvPath: String = RunSnapshot.csvName): List[File] = {
        val all = loadRun(csvPath)
        val env = RunSnapshot.environment(new File(csvPath))
        val specsByEngine = all.cells.keySet.map(_.engine).groupBy(VersionedEngine.baseName)
        val pages = for {
            (engine, specs) <- specsByEngine.toList.sortBy(_._1)
            versioned = specs.toList.map(s => s -> RunSnapshot.engineVersion(s)).sortBy(_._2)(using versionOrdering)
            ((baseSpec, baseVersion), (candSpec, candVersion)) <- versioned.zip(versioned.drop(1))
        } yield {
            def side(spec: String, version: String) = Run(
                s"$engine-$version",
                env + (RunSnapshot.enginePrefix + engine -> version),
                all.cells.collect { case (k, m) if k.engine == spec => k.copy(engine = engine) -> m })
            write(side(baseSpec, baseVersion), side(candSpec, candVersion))
        }
        if pages.isEmpty then println(s"no engine in $csvPath was run at more than one version")
        pages
    }

    // Numeric where it can be: 2.2.9 < 2.2.12, 1.12-4 < 1.13-1.
    private val versionOrdering: Ordering[String] = Ordering.by[String, Iterable[Int]](
        "\\d+".r.findAllIn(_).map(_.toInt).toList)(using Ordering.Iterable[Int])

    /** Compare the two most recent snapshots for these engines (or java-*). */
    def compareLatest(engines: String = ""): File = {
        val (base, cand) = RunSnapshot.latestPair(engines)
        compare(base.getPath, cand.getPath)
    }

    def compare(basePath: String, candidatePath: String): File =
        write(loadRun(basePath), loadRun(candidatePath))

    private def write(base: Run, cand: Run): File = {
        val changes = (base.cells.keySet intersect cand.cells.keySet).toList
            .map(k => Change(k, base.cells(k), cand.cells(k)))

        val out = new File("plots", s"Diff_${base.name}_vs_${cand.name}.html")
        out.getParentFile.mkdirs()
        scala.util.Using(new java.io.PrintWriter(out))(_.write(html(base, cand, changes))).get
        val real = changes.count(_.significant)
        println(s"${changes.size} cells compared, $real changed beyond noise; wrote $out")
        out
    }

    private def esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    // Diverging blue (faster) / orange (slower), saturating at 2x either way.
    private def cellColor(c: Change): String =
        if !c.significant then "transparent"
        else {
            val t = math.min(1.0, math.abs(math.log(c.speedup) / math.log(2)))
            val lightness = (90 - 40 * t).toInt
            if c.speedup >= 1 then s"hsl(210, 70%, $lightness%)" else s"hsl(25, 85%, $lightness%)"
        }

    private def fmtScore(m: Measurement) =
        f"${m.score}%.4g ± ${if m.error.isNaN then "?" else f"${m.error}%.2g"} ${m.unit}"

    private def geomean(xs: Iterable[Double]) =
        if xs.isEmpty then 1.0 else math.exp(xs.map(math.log).sum / xs.size)

    private def html(base: Run, cand: Run, changes: List[Change]): String = {
        val engines = changes.map(_.key.engine).distinct
        val versionChanged = engines.filter { e =>
            val (b, c) = (base.engineVersion(e), cand.engineVersion(e))
            b.nonEmpty && c.nonEmpty && b != c
        }
        val overallChange = changes.groupBy(_.key.engine).view.mapValues(cs => math.abs(math.log(geomean(cs.map(_.speedup))))).toMap
        val orderedEngines = versionChanged.sorted ++ engines.filterNot(versionChanged.contains).sortBy(e => -overallChange(e))

        val envKeys = List("run.time", "host", "java.version", "java.vm", "os", "cpus", "git.commit")
        val envRows = envKeys.map { k =>
            val (b, c) = (base.manifest.getOrElse(k, ""), cand.manifest.getOrElse(k, ""))
            val comparable = b.nonEmpty && c.nonEmpty && !Set("run.time", "git.commit").contains(k)
            val flag = if comparable && b != c then """ class="differs"""" else ""
            s"""<tr$flag><th>$k</th><td>${esc(b)}</td><td>${esc(c)}</td></tr>"""
        }.mkString
        val versionRows = engines.sorted.map { e =>
            val (b, c) = (base.engineVersion(e), cand.engineVersion(e))
            val flag = if b.nonEmpty && c.nonEmpty && b != c then """ class="differs"""" else ""
            s"""<tr$flag><th>$e</th><td>${esc(b)}</td><td>${esc(c)}</td></tr>"""
        }.mkString

        // One row per (engine, benchmark): its most extreme real change, and
        // how many of that benchmark's sizes moved the same way.
        case class Mover(worst: Change, sameWay: Int, sizes: Int)
        val moversByBench = changes.groupBy(c => (c.key.engine, c.key.bench)).values.toList.flatMap { cs =>
            val sig = cs.filter(_.significant)
            def mover(picked: List[Change], pick: List[Change] => Change) =
                Option.when(picked.nonEmpty)(Mover(pick(picked), picked.size, cs.size))
            mover(sig.filter(_.speedup < 1), _.minBy(_.speedup)).toList ++
            mover(sig.filter(_.speedup > 1), _.maxBy(_.speedup)).toList
        }
        def moverList(title: String, picked: List[Mover]) =
            if picked.isEmpty then ""
            else picked.map { case Mover(c, sameWay, sizes) =>
                s"""<tr><td>${c.key.engine}</td><td><a href="${c.key.bench}.html">${c.key.bench.replace('_', ' ')}</a></td>""" +
                s"""<td style="background:${cellColor(c)}">${c.percent}</td><td>${c.key.index}</td><td>$sameWay / $sizes</td>""" +
                s"""<td class="raw">${esc(fmtScore(c.base))} → ${esc(fmtScore(c.cand))}</td></tr>"""
            }.mkString(s"<h3>$title</h3><table><thead><tr><th>Engine</th><th>Benchmark</th><th>Largest change</th><th>at i</th><th>Sizes moved</th><th>Base → Candidate</th></tr></thead><tbody>", "", "</tbody></table>")
        val movers =
            moverList("Biggest regressions", moversByBench.filter(_.worst.speedup < 1).sortBy(_.worst.speedup).take(15)) +
            moverList("Biggest improvements", moversByBench.filter(_.worst.speedup > 1).sortBy(-_.worst.speedup).take(15))

        val engineSections = orderedEngines.map { engine =>
            val mine = changes.filter(_.key.engine == engine)
            val indexes = mine.map(_.key.index).distinct.sorted
            val byBench = mine.groupBy(_.key.bench).toList.sortBy(_._1)
            val rows = byBench.map { case (bench, cs) =>
                val byIndex = cs.map(c => c.key.index -> c).toMap
                val cells = indexes.map { i =>
                    byIndex.get(i) match {
                        case Some(c) =>
                            val cls = if c.significant then "" else """ class="noise""""
                            s"""<td$cls style="background:${cellColor(c)}" title="${esc(fmtScore(c.base))} → ${esc(fmtScore(c.cand))}">${c.percent}</td>"""
                        case None => """<td class="na">—</td>"""
                    }
                }.mkString
                val gm = geomean(cs.map(_.speedup))
                s"""<tr><th class="rowhead"><a href="${bench}.html">${bench.replace('_', ' ')}</a></th>$cells<td class="gm">${f"${(gm - 1) * 100}%+.1f%%"}</td></tr>"""
            }.mkString
            val (bv, cv) = (base.engineVersion(engine), cand.engineVersion(engine))
            val versionNote = if versionChanged.contains(engine) then s""" <span class="ver">${esc(bv)} → ${esc(cv)}</span>""" else ""
            val faster = mine.count(c => c.significant && c.speedup > 1)
            val slower = mine.count(c => c.significant && c.speedup < 1)
            s"""<h2>$engine$versionNote</h2>
               |<p class="hint">Overall ${f"${(geomean(mine.map(_.speedup)) - 1) * 100}%+.1f%%"} (geometric mean) &middot; $faster faster, $slower slower, ${mine.size - faster - slower} within noise</p>
               |<div class="scroll"><table class="grid"><thead><tr><th>Benchmark</th>${indexes.map(i => s"<th>$i</th>").mkString}<th>geomean</th></tr></thead>
               |<tbody>$rows</tbody></table></div>""".stripMargin
        }.mkString

        val onlyBase = (base.cells.keySet diff cand.cells.keySet).size
        val onlyCand = (cand.cells.keySet diff base.cells.keySet).size
        val unmatched =
            if onlyBase + onlyCand == 0 then ""
            else s"""<p class="hint">$onlyBase cells only in base, $onlyCand only in candidate (not shown).</p>"""

        s"""<!DOCTYPE html>
           |<html>
           |<head>
           |<meta charset="UTF-8">
           |<meta name="viewport" content="width=device-width, initial-scale=1.0">
           |<title>${esc(base.name)} vs ${esc(cand.name)}</title>
           |<style>
           |body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; max-width: 1400px; margin: 1em auto; padding: 0 1em; color: #222; background: #fff; }
           |h2 { margin-top: 2em; border-bottom: 1px solid #ddd; padding-bottom: 0.3em; }
           |h2 .ver { font-size: 0.7em; font-weight: normal; color: #555; }
           |a { color: #0066cc; text-decoration: none; }
           |a:hover { text-decoration: underline; }
           |p.hint { color: #555; font-size: 0.9em; margin-top: 0; }
           |table { border-collapse: collapse; margin: 1em 0; font-size: 0.88em; }
           |th, td { padding: 3px 8px; text-align: left; border: 1px solid #ddd; }
           |th { background: #f4f4f4; font-weight: 600; }
           |tr.differs td, tr.differs th { background: #fff3cd; font-weight: 600; }
           |table.grid td { font-family: ui-monospace, "SFMono-Regular", Menlo, monospace; text-align: right; white-space: nowrap; }
           |table.grid th.rowhead { background: #f9f9f9; white-space: nowrap; }
           |td.noise { color: #aaa; }
           |td.na { color: #ccc; text-align: center; }
           |td.gm { font-weight: 600; border-left: 2px solid #bbb; }
           |td.raw { font-family: ui-monospace, "SFMono-Regular", Menlo, monospace; font-size: 0.9em; color: #555; }
           |.scroll { overflow-x: auto; }
           |</style>
           |</head>
           |<body>
           |<p><a href="index.html">Menu</a></p>
           |<h1>${esc(base.name)} → ${esc(cand.name)}</h1>
           |<p class="hint">Percentages are speedups of candidate over base: positive (blue) is faster, negative (orange) is slower, for both throughput and latency benchmarks.
           |Coloured cells changed by more than the two runs' combined 99.9% error; grey cells are within noise. Hover a cell for raw scores.
           |Columns are the benchmark's <i>index</i> parameter: input length 2<sup>i</sup> for throughput benchmarks, N for Backtrack Torture Test.</p>
           |<h2>Runs</h2>
           |<table><thead><tr><th></th><th>Base</th><th>Candidate</th></tr></thead><tbody>$envRows</tbody></table>
           |<p class="hint">Highlighted rows differ. Differences in host, JVM or OS make engine-to-engine changes unreliable.</p>
           |<h2>Engine versions</h2>
           |<table><thead><tr><th>Engine</th><th>Base</th><th>Candidate</th></tr></thead><tbody>$versionRows</tbody></table>
           |<h2>Biggest movers</h2>
           |${if movers.isEmpty then "<p>No changes beyond noise.</p>" else movers}
           |$engineSections
           |$unmatched
           |</body>
           |</html>
           |""".stripMargin
    }
}
