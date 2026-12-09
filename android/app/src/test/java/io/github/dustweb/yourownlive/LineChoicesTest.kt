package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class LineChoicesTest{
    @Test fun neverOffersExpiredAlternativeUrlAsDirectChoice(){
        val a=DeferredLine("0","a","A");val b=DeferredLine("1","","B")
        val base=Stream("https://example.invalid/main.flv","main",false)
        val old=Stream("https://example.invalid/old.flv","old",false,deferredLine=a)
        val fresh=Stream("https://example.invalid/new.flv","fresh",false,deferredLine=b)
        val result=Resolved("room",listOf(base,old),deferred=listOf(a,b))
        val options=LineChoices.choices(result)
        assertEquals(3,options.size)
        assertEquals(a,options[1].deferred)
        assertEquals(1,LineChoices.selected(result,1,options))
        assertNull(LineChoices.nextKnown(result,0))
        val updated=LineChoices.withFreshStream(result,fresh)
        assertEquals(listOf(base,fresh),updated.streams)
    }
}
