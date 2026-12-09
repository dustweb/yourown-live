package io.github.dustweb.yourownlive
import org.junit.Test
import org.junit.Assert.*
class StatusScheduleTest{
    @Test fun skipsBusyPlatformAndHonorsGlobalCap(){
        val waiting=listOf(Room(Platform.BILIBILI,"3"),Room(Platform.HUYA,"4"),Room(Platform.DOUYU,"5"))
        val active=listOf(Room(Platform.BILIBILI,"1"),Room(Platform.BILIBILI,"2"))
        assertEquals(1,StatusSchedule.next(waiting,active))
        assertEquals(-1,StatusSchedule.next(waiting,active+listOf(Room(Platform.HUYA,"1"),Room(Platform.HUYA,"2"))))
        assertEquals(0,StatusSchedule.next(waiting,emptyList()))
    }
}
