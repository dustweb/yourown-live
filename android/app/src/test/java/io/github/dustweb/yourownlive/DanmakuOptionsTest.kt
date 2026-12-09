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

    @Test fun safeRegexAndInvalidPatterns(){
        val opts=DanmakuOptions(blocked="广告,/spam[0-9]+/,[普通],/(/,/(a+)+$/,/foo,bar/,/hi.*/")
        assertFalse(opts.accepts("SPAM123"))
        assertFalse(opts.accepts("foo,bar"))
        assertFalse(opts.accepts("hello hi world"))
        assertTrue(opts.accepts("spam xyz"))
        assertTrue(opts.accepts("aaaaaaaaaaaaaaaaaaaaaaaaa!"))
        assertFalse(DanmakuFilter.safe("(a+)+$"))
        assertFalse(DanmakuFilter.safe("a*a*a*"))
        assertFalse(DanmakuFilter.safe("(a)\\1"))
        assertTrue(DanmakuFilter.safe("^test[0-9]+$"))
    }
}
