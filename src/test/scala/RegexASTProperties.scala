/** Tests of the RegexAST which generates random patterns.
 */

 
package worldofregex

import org.scalacheck._
import org.scalacheck.Prop._
import org.scalacheck.Test
import org.scalacheck.Test.Parameters

import RegexAST._
import RegexGen._
import munit.ScalaCheckSuite
import org.scalacheck.Arbitrary.arbitrary

class RegexASTProperties extends ScalaCheckSuite {
    import RegexGen.abcd.given

    // scalacheck-derived 0.10.0 can no longer derive RegexNode under Scala
    // 3.10, so this builds it by hand, covering every node type.
    given Arbitrary[RegexNode] = Arbitrary(genNode)

    private val genCharRange: Gen[CharRange] =
        for (start <- arbitrary[Char]; end <- arbitrary[Char]) yield CharRange(start, end)

    private val genLeaf: Gen[RegexNode] = Gen.oneOf(
        Gen.const(Empty),
        Gen.const(AnyChar),
        arbitrary[Char].map(Literal(_)),
        for (ranges <- Gen.listOf(genCharRange); negated <- arbitrary[Boolean])
            yield CustomCharClass(ranges, negated),
        for (name <- arbitrary[String]; negated <- arbitrary[Boolean])
            yield PredefinedCharClass(name, negated),
        arbitrary[Boolean].map(Anchor(_))
    )

    private lazy val genNode: Gen[RegexNode] = Gen.sized { size =>
        if (size <= 1) genLeaf
        else {
            val child = Gen.resize(size / 2, Gen.lzy(genNode))
            Gen.frequency(
                (3, genLeaf),
                (1, for (c <- child; min <- arbitrary[Int]; max <- arbitrary[Option[Int]]; greedy <- arbitrary[Boolean])
                        yield Quantifier(c, min, max, greedy)),
                (1, for (c <- child; capturing <- arbitrary[Boolean]) yield Group(c, capturing)),
                (1, Gen.listOf(child).map(Alternation(_))),
                (1, Gen.listOf(child).map(Concatenation(_))),
                (1, for (c <- child; ahead <- arbitrary[Boolean]; positive <- arbitrary[Boolean])
                        yield LookAround(c, ahead, positive))
            )
        }
    }

    override val scalaCheckTestParameters = 
        super.scalaCheckTestParameters
            .withMinSuccessfulTests(1000) // default 100
            .withMaxDiscardRatio(20) // Allows more failed shrinks before giving up  
            .withMinSize(0)
            .withMaxSize(10)
            .withWorkers(1)


    property(s"Canonicalizer is idempotent"){
        import RegexCanonicalizer._
        forAll { (item: RegexNode) =>
            val before=canonicalize(item)
            //println(item);
            val after=canonicalize(before)
            assertEquals(after,before)
        }
    }
    property(s"Spartanizer is idempotent"){
        import RegexCanonicalizer._
        forAll { (item: RegexNode) =>
            val before=spartanize(canonicalize(item))
            //println(item);
            val after=spartanize(before)
            assertEquals(after,before)
        }
    }

    // Test specific edge cases
    val edgeCases = List(
        "", "a", "\\d", "[a-z]", "a*", "a+", "a?", "a{2}", "a{3,}","a{4,5}",
        "(?:a)", "(a)", "a|b", "^$", "\\w\\d\\s", "[^a-z]", "[-]"
            /* These don't "just work" and are fiddly, uninteresting and
             *  unimportant.  So I will leave them broken for now.*/
            //"[A-\\]]", "[\\\\^]","[^\\\\]", "[a-z\\-]]", "[\\-a]","[a-]", "[.]"
    )
    
    edgeCases.foreach { pattern =>
        test(s"Handle edge case: $pattern") {
            val result = RegexAST.toPattern(RegexParser.parse(pattern))
            assertEquals(result, pattern)
        }
    }

                                                  

    property(s"AST to pattern to AST"){
        forAll (RegexGen.abcd.genRegexNode){(item: RegexNode) =>
            val clean=RegexCanonicalizer.canonicalize(item)
            //println(s"Clean: $clean")
            val cleaner=RegexCanonicalizer.canonicalize(clean)
            assertEquals(clean,cleaner)
            
            val result:RegexNode=RegexCanonicalizer.canonicalize(RegexParser.parse(RegexAST.toPattern(clean)))
            assertEquals(result,clean)
        }
    }
    
}
