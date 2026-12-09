package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class DanmakuMotionTest{
    @Test fun sameSpeedPreventsCatchUp(){
        val width=700
        assertFalse(DanmakuMotion.canEnter(width,0,200f,1000,20f))
        assertTrue(DanmakuMotion.canEnter(width,0,200f,2300,20f))
        val gapAtEntry=DanmakuMotion.x(width,2300,2300)-DanmakuMotion.x(width,0,2300)-200f
        val laterGap=DanmakuMotion.x(width,2300,5000)-DanmakuMotion.x(width,0,5000)-200f
        assertEquals(gapAtEntry,laterGap,0.001f)
        assertTrue(DanmakuMotion.exited(width,0,200f,9100))
    }
}
