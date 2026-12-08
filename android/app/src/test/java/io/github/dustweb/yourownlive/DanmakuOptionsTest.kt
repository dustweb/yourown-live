package io.github.dustweb.yourownlive
import org.junit.Test
import org.junit.Assert.*
class DanmakuOptionsTest {
    @Test fun blocksConfiguredTerms(){
        val opts=DanmakuOptions(blocked="抽奖,广告\nSPAM")
        assertFalse(opts.accepts("今日抽奖"))
        assertFalse(opts.accepts("spam link"))
        assertTrue(opts.accepts("好球"))
        assertTrue(DanmakuOptions().accepts("正常消息"))
    }
}
