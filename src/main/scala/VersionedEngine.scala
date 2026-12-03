package worldofregex

import java.io.File
import java.net.{URL, URLClassLoader}
import java.util.jar.JarFile
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Load a RegexEngine by its benchmark name.  "Joni" is the engine as built on
 *  the classpath; "Joni@2.2.12" is the same adapter linked against joni 2.2.12
 *  instead, so two versions of a library can be benchmarked side by side in
 *  one JMH run.
 *
 *  The requested version and its dependencies are fetched with coursier and
 *  loaded child-first in their own classloader.  That loader also redefines
 *  our own classes (all of worldofregex, plus anything we put in the
 *  library's packages, like dk.brics.automaton.BricsUtils) so they link
 *  against the fetched jars.  Only the API the benchmarks talk to is shared
 *  with the classpath.
 *
 *  Adapters are compiled against the classpath version: a version that isn't
 *  binary compatible with the calls an adapter makes fails at load with
 *  NoSuchMethodError or NoClassDefFoundError, rather than mixing versions.
 */
object VersionedEngine {

    /** Maven group:artifact of the library each pure-JVM engine wraps. */
    val libraries: Map[String, String] = Map(
        "Joni"        -> "org.jruby.joni:joni",
        "JoniUTF16"   -> "org.jruby.joni:joni",
        "DkBrics"     -> "dk.brics:automaton",
        "BricsScreen" -> "dk.brics:automaton",
        "Re2J"        -> "com.google.re2j:re2j",
        "Florian"     -> "com.github.florianingerl.util:regex",
        "Amygdalum"   -> "net.amygdalum:patternsearchalgorithms"
    )

    private val sharedApi = Set("RegexEngine", "Regex", "Matcher", "Location", "Location$", "RegexException")
        .map("worldofregex." + _)

    def baseName(spec: String): String = spec.takeWhile(_ != '@')

    def load(spec: String): RegexEngine = spec.split("@", 2) match {
        case Array(engine)          => module(engine, getClass.getClassLoader)
        case Array(engine, version) => module(engine, loaderFor(engine, version))
    }

    private def module(engine: String, loader: ClassLoader): RegexEngine =
        Class.forName(s"worldofregex.$engine$$", true, loader)
            .getField("MODULE$").get(null).asInstanceOf[RegexEngine]

    // Joni and JoniUTF16 at the same version share one loader.
    private val loaders = scala.collection.concurrent.TrieMap.empty[String, ClassLoader]

    private def loaderFor(engine: String, version: String): ClassLoader = {
        val library = libraries.getOrElse(engine,
            throw new RegexException(s"$engine has no Maven coordinates in VersionedEngine.libraries"))
        loaders.getOrElseUpdate(s"$library:$version",
            new ChildFirstLoader(fetch(library, version), getClass.getClassLoader))
    }

    def fetch(library: String, version: String): Seq[File] = {
        val Array(group, artifact) = library.split(":")
        coursierapi.Fetch.create()
            .addDependencies(coursierapi.Dependency.of(group, artifact, version))
            .fetch().asScala.toSeq
    }

    private class ChildFirstLoader(jars: Seq[File], parent: ClassLoader)
        extends URLClassLoader(jars.map(_.toURI.toURL).toArray, parent) {

        private val libraryPackages: Set[String] = jars.flatMap { jar =>
            Using.resource(new JarFile(jar))(_.entries.asScala.map(_.getName)
                .filter(_.endsWith(".class")).map(n => packageOf(n.stripSuffix(".class").replace('/', '.'))).toSet)
        }.toSet

        // Where our own compiled classes live, so only they (never the
        // classpath's copy of the library) get redefined in this loader.
        private val ownRoot: String = {
            val probe = "worldofregex/RegexEngine.class"
            parent.getResource(probe).toString.stripSuffix(probe)
        }

        private def packageOf(className: String) = className.substring(0, className.lastIndexOf('.') max 0)

        private def isolated(name: String) =
            !sharedApi(name) && (name.startsWith("worldofregex.") || libraryPackages(packageOf(name)))

        override def loadClass(name: String, resolve: Boolean): Class[?] =
            if !isolated(name) then super.loadClass(name, resolve)
            else getClassLoadingLock(name).synchronized {
                val c = Option(findLoadedClass(name)).getOrElse {
                    try findClass(name)
                    catch { case _: ClassNotFoundException => defineOwnClass(name) }
                }
                if resolve then resolveClass(c)
                c
            }

        private def defineOwnClass(name: String): Class[?] = {
            val path = name.replace('.', '/') + ".class"
            val bytes = Option(parent.getResource(path)).filter(_.toString.startsWith(ownRoot))
                .map(url => Using.resource(url.openStream())(_.readAllBytes()))
                .getOrElse(throw new ClassNotFoundException(s"$name (not in ${jars.map(_.getName).mkString(", ")})"))
            defineClass(name, bytes, 0, bytes.length)
        }

        // Child-first for resources too, so LibraryVersion reads the fetched jar.
        override def getResource(name: String): URL =
            Option(findResource(name)).getOrElse(super.getResource(name))
    }
}
