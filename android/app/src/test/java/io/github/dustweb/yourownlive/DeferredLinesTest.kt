package io.github.dustweb.yourownlive
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class DeferredLinesTest{
    @Test fun keepsOnlyUnsignedAlternativeDescriptors(){
        val j=JSONObject("""{"rate":"0","rtmp_cdn":"a","cdnsWithName":[{"cdn":"a"},{"cdn":"b","name":"线路B"},{"cdn":"b"},{"cdn":"https://bad"}],"multirates":[{"rate":"0"},{"rate":"2","name":"高清"},{"rate":"bad"}]}""")
        assertEquals(listOf(DeferredLine("0","b","同画质 · 线路B"),DeferredLine("2","","高清 · 自动线路")),DeferredLines.douyu(j))
    }
}
