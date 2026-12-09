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

    @Test fun speedAndDensityAreBounded(){
        assertEquals(0.06f,DanmakuMotion.speed(700,60),0.0001f)
        assertEquals(0.16f,DanmakuMotion.speed(700,160),0.0001f)
        assertEquals(DanmakuMotion.speed(700,160),DanmakuMotion.speed(700,900),0.0001f)
        assertTrue(DanmakuMotion.canEnter(700,0,200f,1500,20f,160))
        assertFalse(DanmakuMotion.canEnter(700,0,200f,1500,20f,60))
        assertEquals(48,DanmakuMotion.maxItems(100))
        assertEquals(12,DanmakuMotion.maxItems(25))
        assertTrue(DanmakuMotion.gap(20f,25)>DanmakuMotion.gap(20f,100))
    }
}
