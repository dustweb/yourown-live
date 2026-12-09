package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class SleepTimerTest{
    @Test fun deadlinesAndCancellation(){
        val timer=SleepDeadline()
        timer.arm(1000,15)
        assertEquals(901000L,timer.deadline)
        assertEquals(15,timer.minutes(1000))
        assertEquals(14,timer.minutes(61000))
        assertEquals(1,timer.minutes(900999))
        assertFalse(timer.expire(900999))
        assertTrue(timer.expire(901000))
        assertEquals(1L,timer.expirationSerial)
        assertFalse(timer.expire(901001))
        timer.arm(902000,30)
        assertTrue(timer.cancel())
        assertFalse(timer.expire(Long.MAX_VALUE))
        assertEquals(1L,timer.expirationSerial)
    }
    @Test fun replacesDeadlineAndHandlesDelayedCallback(){
        val timer=SleepDeadline()
        timer.arm(0,15);timer.arm(100,90)
        assertFalse(timer.expire(900000))
        assertEquals(60000L,timer.nextDelay(100))
        assertTrue(timer.expire(6000000))
        assertNull(timer.nextDelay(6000000))
    }
}
