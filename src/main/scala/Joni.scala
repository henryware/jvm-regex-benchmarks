/**
  *  Adapter for the Joni engine
  *
  *  This is complicated as the Joni engine natively takes UTF-8 rather than UTF-16
  */

package worldofregex

object Joni extends RegexEngine {
    val name="Joni"
    val version=LibraryVersion.fromClass(classOf[org.joni.Regex])

    import org.joni.{Regex => JoniRegex, Matcher => JoniMatcher, Option => JoniOption}
    import org.jcodings.specific.UTF8Encoding;

    /* Ruby's ^ and $ are line anchors, so ^(?:p)$ can stop before an inner
     * newline and needs FIND_LONGEST to reach the end.  \A and \z pin the
     * match to the whole input, so the first match found is the answer. */
    def wholeMatchPattern(pattern: String): String = "\\A(?:" + pattern + ")\\z"

    def compile(pattern: String): Regex = new Regex {
        override def toString=s"Joni($pattern)"

        val engineName="Joni"

        private val pat=pattern.getBytes("UTF-8");
        private val compiledRegex: JoniRegex = new JoniRegex(pat,0,pat.length,JoniOption.NONE, UTF8Encoding.INSTANCE)

        private val anchoredRegex = {
            val anchoredPattern=wholeMatchPattern(pattern).getBytes("UTF-8")
            new JoniRegex(anchoredPattern,0,anchoredPattern.length,JoniOption.NONE, UTF8Encoding.INSTANCE)
        }

        def matcher():Matcher = new worldofregex.Matcher {

        /** Checks if the entire string matches the pattern */
        def hasWholeMatch(txt: String): Boolean = {
            val bytes = txt.getBytes("UTF-8")
            val matcher = anchoredRegex.matcher(bytes)

            bytes.length == matcher.`match`(0, bytes.length, JoniOption.NONE)
        }

        /** Checks if any substring matches the pattern */
        def hasPartialMatch(txt: String): Boolean = {
            val bytes = txt.getBytes("UTF-8")
            val matcher = compiledRegex.matcher(bytes)
            matcher.search(0, bytes.length, JoniOption.NONE) >= 0
        }

        private case class Finder(txt:String){
            val bytes = txt.getBytes("UTF-8")
            val matcher = compiledRegex.matcher(bytes)
            val len=bytes.length;

            // lazy:  if there is no match, won't need to create the mapping
            lazy val mapping = Util.createByteToCharacterMapping(bytes)


            /* what is the current byte posistion in input */
            var currentPos =0;


            def findMatch():Option[Location]= {
                if (matcher.search(currentPos,len, JoniOption.NONE) >= 0) {
                    val byteStart = matcher.getBegin
                    val byteEnd = matcher.getEnd
                    // Check mapping bounds before access
                    val charStart = if (byteStart >= 0 && byteStart < mapping.length) mapping(byteStart) else -1
                    val charEnd = if (byteEnd >= 0 && byteEnd < mapping.length) mapping(byteEnd) else -1

                    assert(charStart > -1 && charEnd > -1,
                           s"Error: Byte match at ($byteStart, $byteEnd) mapped to char match at ($charStart,$charEnd) for mapping length ${mapping.length} in Joni.findMatch")

                    val joniRegion = matcher.getRegion
                    val regionCount =  if (joniRegion==null) 0 else joniRegion.getNumRegs
                    val subregions = (1 until regionCount).map { i =>
                        val gByteStart = joniRegion.getBeg(i)
                        val gByteEnd = joniRegion.getEnd(i)
                        // Use the precomputed byte-to-char mapping for group positions
                        val gCharStart = if (gByteStart >= 0) mapping(gByteStart) else -1
                        val gCharEnd = if (gByteEnd >= 0) mapping(gByteEnd) else -1
                        (gCharStart, gCharEnd)
                    }
                    currentPos= if (byteEnd>byteStart){
                        // non-empty match 
                        byteEnd;
                    } else {
                        /*  Empty sucessful match.
                         * 
                         *  JavaUtil advances by a 'char' rather than by a codepoint
                         *
                         *  'step' is how many UTF-8 bytes in that char.
                         * 
                         *  bug for bug compatability requires returning 2 empty matches
                         *  for 4 byte UTF-8 characters. 
                         */
                        if (byteStart < bytes.length){

                            val step=(bytes(byteStart) & 0xFF) match {
                                case b if (b & 0x80) == 0 => 1
                                case b if (b & 0xE0) == 0xC0 => 2
                                case b if (b & 0xF0) == 0xE0 => 3
                                case b if (b & 0xF8) == 0xF0 => 2 // first half of empty match on 2 char code point
                                case b if (b & 0xC0) == 0x80 => 2 // second half of empty match on 2 char code point
                                case _ =>
                                    // can't happen
                                    throw new IllegalArgumentException("Invalid UTF-8 encoding")
                            }
                            byteStart + step;
                        } else {
                            byteStart + 1;
                        }
                    }
                    Some(Location(charStart, charEnd, subregions))
                } else {
                    None
                }
            }
        }

        /** Finds the first match in the string, returning its region if found */
        def locateFirstMatchIn(txt: String): Option[Location] = {
            Finder(txt).findMatch()
        }

        /** Returns an iterator over all non-overlapping matches in the string */
        def locateAllMatchIn(txt: String): Iterator[Location] = {
            val finder=Finder(txt)
            Iterator.continually(finder.findMatch()).takeWhile(_.isDefined).flatten
        }

        }

        def replaceAllIn(txt: String, replacement: String): String= ???
    }

}


