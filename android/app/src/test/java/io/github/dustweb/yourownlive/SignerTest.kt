package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class SignerTest {
    @Test fun standardSm3(){
        val digest=DouyinSigner.sm3("abc".toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
        assertEquals("66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0",digest)
    }
    @Test fun douyinOutput(){
        val result=DouyinSigner.sign("aid=6383&web_rid=123","test agent",1730000000000L)
        assertTrue(result.length>80)
        assertEquals(0,result.length%4)
    }
    @Test fun sandboxDigest(){
        val result=DouyuSandbox.sign("function ub98484234(r,d,t){return CryptoJS.MD5(r).toString();}","123","did",1L)
        assertEquals("202cb962ac59075b964b07152d234b70",result)
    }
    @Test fun sandboxBlocksJava(){
        try {
            DouyuSandbox.sign("function ub98484234(r,d,t){return java.lang.System.getProperty('user.home');}","123","did",1L)
            fail("Java access must be blocked")
        }catch(expected:Exception){}
    }
}
