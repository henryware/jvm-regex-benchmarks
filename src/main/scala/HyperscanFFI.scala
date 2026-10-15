/**
  * Adapter for Hyperscan via Panama FFI (java.lang.foreign)
  *
  * Uses libhs in block mode.  Callback-based matching via Linker.upcallStub().
  * No capture group support (like DkBrics/MonqJFA).
  *
  * Only whole and partial matching are implemented.  Hyperscan reports every
  * match end-offset in end order, not leftmost-longest matches, so locate*
  * throws rather than return answers (or timings) that don't compare with the
  * other engines.
  */

package worldofregex

import java.lang.foreign._
import java.lang.foreign.ValueLayout._
import java.lang.invoke.{MethodHandle, MethodHandles, MethodType}
import worldofregex.Util.manglePattern

object HyperscanFFI extends RegexEngine {
    val name = "HyperscanFFI"

    private val linker = Linker.nativeLinker()
    private val lib = SymbolLookup.libraryLookup("libhs.so", Arena.global())

    // const char *hs_version(void)
    private val hs_version_h: MethodHandle = linker.downcallHandle(
        lib.find("hs_version").orElseThrow(() => new RuntimeException("Symbol not found: hs_version")),
        FunctionDescriptor.of(ADDRESS)
    )

    lazy val version: String = {
        val seg = hs_version_h.invoke().asInstanceOf[MemorySegment]
        if (seg == MemorySegment.NULL || seg.address() == 0) ""
        else seg.reinterpret(256).getString(0)
    }

    private def lookup(name: String): MemorySegment =
        lib.find(name).orElseThrow(() => new RuntimeException(s"Symbol not found: $name"))

    private val hs_compile_h: MethodHandle = linker.downcallHandle(
        lookup("hs_compile"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
    )

    private val hs_free_database: MethodHandle = linker.downcallHandle(
        lookup("hs_free_database"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS)
    )

    private val hs_alloc_scratch: MethodHandle = linker.downcallHandle(
        lookup("hs_alloc_scratch"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)
    )

    private val hs_free_scratch: MethodHandle = linker.downcallHandle(
        lookup("hs_free_scratch"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS)
    )

    private val hs_scan_h: MethodHandle = linker.downcallHandle(
        lookup("hs_scan"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
    )

    private val hs_free_compile_error: MethodHandle = linker.downcallHandle(
        lookup("hs_free_compile_error"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS)
    )

    private val HS_FLAG_ALLOWEMPTY = 16
    private val HS_FLAG_UTF8 = 32
    private val HS_FLAG_DOTALL = 2
    private val HS_MODE_BLOCK = 1
    private val HS_SUCCESS = 0

    // callback: int(unsigned int id, unsigned long long from,
    //   unsigned long long to, unsigned int flags, void *context)
    private val CALLBACK_DESC = FunctionDescriptor.of(
        JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_INT, ADDRESS
    )

    private def hsCompile(arena: Arena, pat: String, flags: Int): (MemorySegment, Boolean) = {
        val patSeg = arena.allocateFrom(pat)
        val dbPtr = arena.allocate(ADDRESS)
        val errPtr = arena.allocate(ADDRESS)
        val rc = hs_compile_h.invoke(
            patSeg, flags, HS_MODE_BLOCK,
            MemorySegment.NULL, dbPtr, errPtr
        ).asInstanceOf[Int]
        if (rc != HS_SUCCESS) {
            val errSeg = errPtr.get(ADDRESS, 0)
            hs_free_compile_error.invoke(errSeg)
            (MemorySegment.NULL, false)
        } else {
            (dbPtr.get(ADDRESS, 0), true)
        }
    }

    /* Allocates scratch for db, or grows `existing` so it also serves db. */
    private def allocScratch(db: MemorySegment, existing: MemorySegment): MemorySegment = {
        val a = Arena.ofConfined()
        try {
            val scratchPtr = a.allocate(ADDRESS)
            scratchPtr.set(ADDRESS, 0, existing)
            val rc = hs_alloc_scratch.invoke(db, scratchPtr).asInstanceOf[Int]
            if (rc != HS_SUCCESS)
                throw new RegexException("Hyperscan scratch alloc failed", null)
            scratchPtr.get(ADDRESS, 0)
        } finally {
            a.close()
        }
    }

    def compile(pattern: String): Regex = {
        val mangledPattern = manglePattern(pattern)
        val arena = Arena.ofShared()

        val baseFlags = HS_FLAG_ALLOWEMPTY | HS_FLAG_UTF8 | HS_FLAG_DOTALL

        val db = {
            val (d, ok) = hsCompile(arena, mangledPattern, baseFlags)
            if (ok) d
            else {
                arena.close()
                throw new RegexException(
                    s"Hyperscan compile failed for '$pattern' (mangled: '$mangledPattern')", null
                )
            }
        }

        // Separate anchored DB for whole matching: ^(?:pattern)$
        // Hyperscan uses ^ and $ literally when in block mode
        val anchoredPat = s"^(?:$mangledPattern)$$"
        val (anchoredDb, _) = {
            val (d, ok) = hsCompile(arena, anchoredPat, baseFlags)
            if (ok) (d, true)
            else {
                // if anchored compile fails, fall back to main db
                (db, false)
            }
        }

        new Regex {
            override def toString = s"HyperscanFFI($pattern)"
            def engineName = "HyperscanFFI"

            def matcher(): Matcher = new Matcher {

            // Everything below is reused across calls: this Matcher is
            // single-threaded by contract.
            private val scratch = {
                val sc = Seq(db, anchoredDb).foldLeft(MemorySegment.NULL)((sc, d) => allocScratch(d, sc))
                Util.nativeCleaner.register(this, () => hs_free_scratch.invoke(sc))
                sc
            }

            private val callbackArena = Arena.ofAuto()
            private val target = new CallbackTarget
            private val stub = linker.upcallStub(
                MethodHandles.lookup().bind(target, "invoke",
                    MethodType.methodType(classOf[Int], classOf[Int], classOf[Long], classOf[Long], classOf[Int], classOf[MemorySegment])),
                CALLBACK_DESC, callbackArena
            )

            private var data: MemorySegment = callbackArena.allocate(1L)

            /* Copies bytes into the reusable native buffer, growing it if needed,
             * then scans with handler as the match callback. */
            private def scan(targetDb: MemorySegment, bytes: Array[Byte])(
                handler: (Long, Long) => Int
            ): Unit = {
                if (bytes.length > data.byteSize())
                    data = callbackArena.allocate(math.max(bytes.length.toLong, data.byteSize() * 2))
                MemorySegment.copy(bytes, 0, data, JAVA_BYTE, 0, bytes.length)
                target.handler = handler
                hs_scan_h.invoke(targetDb, data, bytes.length, 0, scratch, stub, MemorySegment.NULL)
                ()
            }

            private def anyMatch(targetDb: MemorySegment, txt: String): Boolean = {
                var matched = false
                scan(targetDb, txt.getBytes("UTF-8")) { (_, _) => matched = true; 1 }
                matched
            }

            def hasWholeMatch(txt: String): Boolean = anyMatch(anchoredDb, txt)

            def hasPartialMatch(txt: String): Boolean = anyMatch(db, txt)

            def locateFirstMatchIn(txt: String): Option[Location] =
                throw new UnsupportedOperationException("HyperscanFFI does not implement locateFirstMatchIn")

            def locateAllMatchIn(txt: String): Iterator[Location] =
                throw new UnsupportedOperationException("HyperscanFFI does not implement locateAllMatchIn")
            }
        }
    }

    private class CallbackTarget {
        var handler: (Long, Long) => Int = (_, _) => 0

        def invoke(id: Int, from: Long, to: Long, flags: Int, context: MemorySegment): Int =
            handler(from, to)
    }
}
