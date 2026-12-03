package tests

import worldofregex.*

class VersionedEngineTest extends munit.FunSuite {

    // Not the versions in project.scala, so each test really loads a second copy.
    val others = List("Joni" -> "2.2.12", "JoniUTF16" -> "2.2.12", "DkBrics" -> "1.13-1",
                      "BricsScreen" -> "1.13-1", "Re2J" -> "1.9")

    val pattern = "[0-9]{3}-[0-9]{4}"
    val text = "call 555-1234 today"

    for ((engine, version) <- others) {
        test(s"$engine@$version loads alongside the classpath $engine") {
            val classpath = VersionedEngine.load(engine)
            val other = VersionedEngine.load(s"$engine@$version")

            assertEquals(other.version, version)
            assertNotEquals(classpath.version, version, "project.scala already uses this version")
            assertNotEquals(other.getClass, classpath.getClass)

            val (a, b) = (classpath.compile(pattern).matcher(), other.compile(pattern).matcher())
            assertEquals(b.hasPartialMatch(text), a.hasPartialMatch(text))
            assertEquals(b.locateFirstMatchIn(text), a.locateFirstMatchIn(text))
            assertEquals(b.locateAllMatchIn(text).toList, a.locateAllMatchIn(text).toList)
        }
    }

    test("engines wrapping the same library version share a loader") {
        assertEquals(VersionedEngine.load("Joni@2.2.12").getClass.getClassLoader,
                     VersionedEngine.load("JoniUTF16@2.2.12").getClass.getClassLoader)
    }

    test("a plain name is the classpath engine") {
        assert(VersionedEngine.load("Joni") eq Joni)
    }

    test("engines without known Maven coordinates are rejected") {
        intercept[RegexException](VersionedEngine.load("KMY@1.0"))
    }

    test("baseName strips the version") {
        assertEquals(VersionedEngine.baseName("Joni@2.2.12"), "Joni")
        assertEquals(VersionedEngine.baseName("Joni"), "Joni")
    }
}
