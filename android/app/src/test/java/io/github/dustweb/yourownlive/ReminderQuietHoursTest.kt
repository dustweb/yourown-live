package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class ReminderQuietHoursTest{
    @Test fun crossesMidnightAndExactBoundaries(){
        assertFalse(ReminderPolicy.inQuietHours(22,59,true))
        assertTrue(ReminderPolicy.inQuietHours(23,0,true))
        assertTrue(ReminderPolicy.inQuietHours(0,0,true))
        assertTrue(ReminderPolicy.inQuietHours(7,59,true))
        assertFalse(ReminderPolicy.inQuietHours(8,0,true))
        assertFalse(ReminderPolicy.inQuietHours(0,0,false))
        assertTrue(ReminderPolicy.inQuietHours(9,0,true,9,17))
        assertFalse(ReminderPolicy.inQuietHours(17,0,true,9,17))
        assertFalse(ReminderPolicy.inQuietHours(9,0,true,9,9))
    }
}
