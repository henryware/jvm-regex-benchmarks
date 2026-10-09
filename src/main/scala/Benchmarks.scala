import org.openjdk.jmh.annotations._
import scala.compiletime.uninitialized
import worldofregex._
import java.util.concurrent.TimeUnit

package RBench {


    /* Throughput contains the normal tests: throughput tests vs varying length texts
     *
     * These are not expected to be especially slow.
     *
     * Class names sort so JMH runs them in increasing cost order:
     * Latency (avgtime torture) < Throughput (normal) < ThroughputSlow (catastrophic).
     */
    @State(Scope.Benchmark)
    @Warmup(iterations = 2, time=3401, timeUnit=TimeUnit.MILLISECONDS)
    @Measurement(iterations = 4, time=7601, timeUnit=TimeUnit.MILLISECONDS)
    @Timeout(time = 10000, timeUnit = TimeUnit.MILLISECONDS)
    @BenchmarkMode(Array(Mode.Throughput))
    @Fork(1)
    class Throughput{
        import Constants._

        @Param(Array("KMY", "Joni", "JoniUTF16", "Florian", "MonqJFA","BricsScreen", "DkBrics","JavaUtil", "Re2J", "JiTrex", "Amygdalum", "Needle", "HarpoDFA", "HarpoInterp", "Pcre2FFI", "HyperscanFFI", "Re2FFI"))
        var factoryName:String = uninitialized

        var regexes:List[Regex]= uninitialized

        var engine:RegexEngine = uninitialized

        // Matchers are built once in @Setup and reused, as the Matcher
        // contract intends, so per-matcher engine setup stays out of the timing.
        var phoneNumber:Matcher = uninitialized
        var abcEnd:Matcher = uninitialized
        var star:Matcher = uninitialized
        var cjkComplex:Matcher = uninitialized
        var alphavowels:Matcher = uninitialized
        var dictLines:Array[String] = uninitialized
        var alphavowelsUnavailable:Boolean = false
        var accesslog:Matcher = uninitialized
        var accesslogHit:Array[String] = uninitialized
        var accesslogMiss:Array[String] = uninitialized
        var accesslogUnavailable:Boolean = false

        //@Param(Array("8","12","16"))
        @Param(Array("5","6","7","8","9","10","11","12","13","14","15","16", "17","18","19","20","21","22"))
        var index:Int = uninitialized 

        var aaa:Regex = uninitialized

        var ax:Regex = uninitialized

        var unavailable:Boolean = false

        @Setup
        def prepare():Unit={
            alphavowelsUnavailable=false
            accesslogUnavailable=false
            try {
                val engineClass=Class.forName("worldofregex."+factoryName+"$");
                engine=engineClass.getField("MODULE$").get(null).asInstanceOf[RegexEngine]
            } catch {
                case _: Throwable =>
                    System.err.println(s"[benchmark] $factoryName not available, skipping")
                    unavailable=true
                    return
            }

            phoneNumber=engine.compile(PHONE_NUM).matcher()
            star=engine.compile(".*").matcher()

            aaa=engine.compile(AAApat(index))
            ax=engine.compile(AXpat)
            abcEnd=engine.compile(ABCpat).matcher()
            cjkComplex=engine.compile(CJK_LOCATE_PAT).matcher()
            // KMY/JiTrex NPE on [^aeiou]* (bytecode compiler bug)
            try {
                alphavowels=engine.compile(ALPHAVOWELS).matcher()
            } catch {
                case _: Throwable =>
                    alphavowelsUnavailable=true
            }
            dictLines=DICT_LINES(index)
            // KMY's anchored whole-match reports [0-9]{4} as a full match
            if (factoryName == "KMY") {
                accesslogUnavailable=true
            } else try {
                accesslog=engine.compile(ACCESSLOG).matcher()
            } catch {
                case _: Throwable =>
                    accesslogUnavailable=true
            }
            accesslogHit=ACCESSLOG_LINES_HIT(index)
            accesslogMiss=ACCESSLOG_LINES_MISS(index)


        }

        private def countWholeMatches(m:Matcher, lines:Array[String]):Int={
            var hits=0
            var i=0
            while (i < lines.length) {
                if (m.hasWholeMatch(lines(i))) hits += 1
                i += 1
            }
            hits
        }

        // Engines whose Compile_Jumbo is especially slow
        // Amygdalum (minutes to compile)  
        private val slowLongPatternCompile = Set("Amygdalum")

        @Benchmark
        def Compile_Jumbo()= {
            if (unavailable || (slowLongPatternCompile(factoryName) && index >= 12)) throw new RegexException("engine unavailable");
            else engine.compile(JUMBOpattern(index))
        }


        @Benchmark
        def WholeMatch_DotStar_Ascii()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (star.hasWholeMatch(LONG_TEXT_PN(index))){
                    1
            } else {
                0
            }
        }


        @Benchmark
        def Match_Phone_Ascii_Hit()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (phoneNumber.hasPartialMatch(LONG_TEXT_PN(index))){
                    1
            } else {
                0
            }
        }

        @Benchmark
        def Match_Phone_Ascii_Miss()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (phoneNumber.hasPartialMatch(LONG_TEXT(index))){
                    1
            } else {
                0
            }
        }

        @Benchmark
        def Locate_Phone_Ascii_Hit()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (phoneNumber.locateFirstMatchIn(LONG_TEXT_PN(index)).isEmpty){
                    1
            } else {
                0
            }
        }

        @Benchmark
        def Locate_Phone_Ascii_Miss()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (phoneNumber.locateFirstMatchIn(LONG_TEXT(index)).isEmpty){
                    1
            } else {
                0
            }
        }

        @Benchmark
        def Match_Abc_Ascii_Hit()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (abcEnd.hasPartialMatch(LONG_TEXT_ABC(index))){
                1
            } else {
                0
            }
        }

        @Benchmark
        def Match_Phone_Cjk_Hit()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (phoneNumber.hasPartialMatch(LONG_UNICODE_TEXT_PN(index))){
                1
            } else {
                0
            }
        }

        @Benchmark
        def Match_Phone_Cjk_Miss()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (phoneNumber.hasPartialMatch(LONG_UNICODE_TEXT(index))){
                1
            } else {
                0
            }
        }

        @Benchmark
        def Locate_Company_Cjk_Hit()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (cjkComplex.locateFirstMatchIn(LONG_UNICODE_TEXT_CJK(index)).isEmpty){
                1
            } else {
                0
            }
        }

        @Benchmark
        def Locate_Company_Cjk_Miss()= {
            if (unavailable) throw new RegexException("engine unavailable");
            else if (cjkComplex.locateFirstMatchIn(LONG_UNICODE_TEXT(index)).isEmpty){
                1
            } else {
                0
            }
        }

        @Benchmark
        def WholeMatch_Alphavowels_Dict()= {
            if (unavailable || alphavowelsUnavailable) throw new RegexException("engine unavailable");
            else countWholeMatches(alphavowels, dictLines)
        }

        @Benchmark
        def Locate_Alphavowels_Dict()= {
            if (unavailable || alphavowelsUnavailable) throw new RegexException("engine unavailable");
            else {
                var hits=0
                var i=0
                val lines=dictLines
                val m=alphavowels
                while (i < lines.length) {
                    if (m.locateFirstMatchIn(lines(i)).isDefined) hits += 1
                    i += 1
                }
                hits
            }
        }

        @Benchmark
        def WholeMatch_Accesslog_Hit()= {
            if (unavailable || accesslogUnavailable) throw new RegexException("engine unavailable");
            else countWholeMatches(accesslog, accesslogHit)
        }

        @Benchmark
        def WholeMatch_Accesslog_Miss()= {
            if (unavailable || accesslogUnavailable) throw new RegexException("engine unavailable");
            else countWholeMatches(accesslog, accesslogMiss)
        }

    }

    /* ThroughputSlow contains throughput tests vs varying length texts
     *
     * These are potentially VERY VERY SLOW
     */
    @State(Scope.Benchmark)
    @Warmup(iterations = 2, time=3401, timeUnit=TimeUnit.MILLISECONDS)
    @Measurement(iterations = 4, time=7601, timeUnit=TimeUnit.MILLISECONDS)
    @Timeout(time = 10000, timeUnit = TimeUnit.MILLISECONDS)
    @BenchmarkMode(Array(Mode.Throughput))
    @Fork(1)
    class ThroughputSlow {
        import Constants._

        @Param(Array("KMY", "Joni", "JoniUTF16", "Florian", "MonqJFA", "BricsScreen", "DkBrics",  "JavaUtil", "Re2J", "JiTrex", "Amygdalum", "Needle", "Pcre2FFI", "Re2FFI"))
        var factoryName:String = uninitialized

        // @Param(Array("6","8","10"))
        @Param(Array("5","6","7","8","9","10","11","12","13","14"))
        var index:Int = uninitialized 

        var engine:RegexEngine = uninitialized

        var aaa:Regex = uninitialized

        var ax:Matcher = uninitialized

        var unavailable:Boolean = false

        @Setup
        def prepare():Unit={
            try {
                val engineClass=Class.forName("worldofregex."+factoryName+"$");
                engine=engineClass.getField("MODULE$").get(null).asInstanceOf[RegexEngine]
            } catch {
                case _: Throwable =>
                    System.err.println(s"[benchmark] $factoryName not available, skipping")
                    unavailable=true
                    return
            }

            aaa=engine.compile(AAApat(index))
            ax=engine.compile(AXpat).matcher()
        }

        @Benchmark
        def LocateAll_Torture_Test()= {
            if (unavailable) -1
            else if (index>17) {
                -1  // too slow to run
            } else {
                var sum=0;
                for (r <- ax.locateAllMatchIn(AB(index))) do {
                    sum += r.start;
                }
                sum
            }
        }
    }

    /* Latency contains timed (average-time) tests
     *
     * These are potentially VERY VERY VERY SLOW as index gets large
     */
    @State(Scope.Benchmark)
    @Warmup(iterations = 2, time=3401, timeUnit=TimeUnit.MILLISECONDS)
    @Measurement(iterations = 4, time=7601, timeUnit=TimeUnit.MILLISECONDS)
    @Timeout(time = 10000, timeUnit = TimeUnit.MILLISECONDS)
    @BenchmarkMode(Array(Mode.AverageTime))
    // the CSV keeps 6 decimals, so seconds would round small cases to zero
    @OutputTimeUnit(TimeUnit.MICROSECONDS)
    @Fork(1)
    class Latency {
        import Constants._

        @Param(Array("KMY", "Joni", "JoniUTF16", "Florian", "MonqJFA","BricsScreen", "DkBrics","JavaUtil", "Re2J", "JiTrex", "Amygdalum", "Needle", "Pcre2FFI", "HyperscanFFI", "Re2FFI"))
        var factoryName:String = uninitialized

        //@Param(Array("4","8","12"))
        @Param(Array("2","3","4","5","6","7","9","11","13","15","17"))
        var index:Int = uninitialized 

        var engine:RegexEngine = uninitialized

        var aaa:Matcher = uninitialized

        var unavailable:Boolean = false

        @Setup
        def prepare():Unit={
            try {
                val engineClass=Class.forName("worldofregex."+factoryName+"$");
                engine=engineClass.getField("MODULE$").get(null).asInstanceOf[RegexEngine]
            } catch {
                case _: Throwable =>
                    System.err.println(s"[benchmark] $factoryName not available, skipping")
                    unavailable=true
                    return
            }

            aaa=engine.compile(AAApat(index)).matcher()
        }

        @Benchmark
        def Backtrack_Torture_Test()= {
            if (unavailable) -1
            else if (index>=20) {
                -1  // too slow to run
            } else if (aaa.locateFirstMatchIn(AAA(index)).isEmpty){
                1
            } else {
                0
            }
        }

    }



}
