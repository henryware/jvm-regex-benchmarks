package worldofregex

import java.io.File
import java.nio.file.{Files, StandardCopyOption}

/** Snapshot a JMH run into .runs/<name>/ together with a manifest of what
 *  produced it (engine versions, JVM, host, git commit), so that RunDiff can
 *  compare it with a run of the next version made in the same session.
 *  Snapshots are scratch: only the resulting plots/Diff_*.html is kept.
 *
 *  The snapshot is named after what's being varied: "<Engine>-<version>" when
 *  benchmarking one engine, otherwise "java-<version>".  Re-running the same
 *  version replaces its snapshot.  Versions are read from the classpath, so
 *  save must run before project.scala is bumped.
 */
object RunSnapshot {

    val runsDir = new File(".runs")
    val csvName = "jmh-result.csv"
    val manifestName = "manifest.properties"
    val enginePrefix = "engine."

    def save(csvPath: String, engines: String = ""): File = {
        val csv = new File(csvPath)
        require(csv.isFile, s"$csvPath not found; run the benchmarks first")

        val engineNames = Graph.loadBenchmarks(csvPath).map(_("Param: factoryName")).distinct.sorted
        val runTime = java.time.Instant.ofEpochMilli(csv.lastModified()).atZone(java.time.ZoneId.systemDefault())
        // Engines without a detectable version (e.g. KMY) fall back to the run time.
        def versionOrTime(v: String) =
            if v.nonEmpty then v else runTime.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss"))
        val name = engines.split(",").map(_.trim).filter(_.nonEmpty).toList match {
            case Nil   => s"java-${System.getProperty("java.version")}"
            case named => s"${named.mkString("+")}-${versionOrTime(engineVersion(named.head))}"
        }
        val dir = new File(runsDir, name.replaceAll("[^A-Za-z0-9.+_-]+", "-"))
        dir.mkdirs()
        Files.copy(csv.toPath, new File(dir, csvName).toPath, StandardCopyOption.REPLACE_EXISTING)

        val manifest = new java.util.Properties()
        environment(csv).foreach((k, v) => manifest.setProperty(k, v))
        engineNames.foreach(e => manifest.setProperty(enginePrefix + e, engineVersion(e)))
        scala.util.Using(new java.io.FileWriter(new File(dir, manifestName)))(manifest.store(_, "JMH run manifest")).get

        println(s"Saved snapshot $dir")
        dir
    }

    /** The two most recent snapshots for these engines (or the java-* ones), oldest first. */
    def latestPair(engines: String = ""): (File, File) = {
        val prefix = engines.split(",").map(_.trim).filter(_.nonEmpty) match {
            case Array() => "java-"
            case named   => named.mkString("+") + "-"
        }
        val snapshots = Option(runsDir.listFiles((d, n) => n.startsWith(prefix) && new File(d, n).isDirectory))
            .toList.flatten.sortBy(d => new File(d, csvName).lastModified())
        require(snapshots.size >= 2, s"need two .runs/$prefix* snapshots, found ${snapshots.map(_.getName).mkString(", ")}")
        (snapshots(snapshots.size - 2), snapshots.last)
    }

    /** What a run in this JVM ran on; run.time is the CSV's modification time. */
    def environment(csv: File): Map[String, String] = Map(
        "run.time"     -> java.time.Instant.ofEpochMilli(csv.lastModified()).atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime.toString,
        "host"         -> hostName,
        "java.version" -> System.getProperty("java.version"),
        "java.vm"      -> s"${System.getProperty("java.vm.name")} ${System.getProperty("java.vm.version")}",
        "os"           -> s"${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}",
        "cpus"         -> Runtime.getRuntime.availableProcessors.toString,
        "git.commit"   -> gitCommit
    )

    def loadManifest(dir: File): Map[String, String] = {
        val f = new File(dir, manifestName)
        if !f.isFile then Map.empty
        else {
            val p = new java.util.Properties()
            scala.util.Using(new java.io.FileReader(f))(p.load(_)).get
            p.stringPropertyNames.toArray(Array.empty[String]).map(k => k -> p.getProperty(k)).toMap
        }
    }

    // Missing FFI native libs (or any other failure) fall back to blank.
    def engineVersion(engineName: String): String =
        try VersionedEngine.load(engineName).version
        catch { case _: Throwable => "" }

    // InetAddress can throw when the local name is unresolvable, so fall back
    // through env / `hostname` / /etc/hostname.
    def hostName: String = {
        def fromInet = try Some(java.net.InetAddress.getLocalHost.getHostName) catch { case _: Throwable => None }
        def fromEnv  = Option(System.getenv("HOSTNAME")).orElse(Option(System.getenv("COMPUTERNAME")))
        def fromCmd  = run("hostname")
        def fromFile = try {
            val s = scala.io.Source.fromFile("/etc/hostname").mkString.trim
            if s.nonEmpty then Some(s) else None
        } catch { case _: Throwable => None }
        fromInet.orElse(fromEnv).orElse(fromCmd).orElse(fromFile)
            .map(_.trim).filter(_.nonEmpty).getOrElse("unknown")
    }

    def gitCommit: String = {
        val dirty = run("git", "status", "--porcelain", "--untracked-files=no").isDefined
        run("git", "rev-parse", "--short", "HEAD").map(c => if dirty then s"$c-dirty" else c).getOrElse("")
    }

    private def run(cmd: String*): Option[String] =
        try {
            val p = new ProcessBuilder(cmd*).redirectErrorStream(true).start()
            val out = scala.io.Source.fromInputStream(p.getInputStream).mkString.trim
            if p.waitFor() == 0 && out.nonEmpty then Some(out) else None
        } catch { case _: Throwable => None }
}
