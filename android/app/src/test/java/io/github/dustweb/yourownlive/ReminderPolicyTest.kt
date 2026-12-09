package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class ReminderPolicyTest{
    @Test fun partialBatchCursor(){assertEquals(1,ReminderPolicy.advance(8,7,2));assertEquals(7,ReminderPolicy.advance(8,7,0));assertEquals(0,ReminderPolicy.advance(0,4,2))}
    @Test fun onlyConfirmedTransitions(){
        assertFalse(ReminderPolicy.observe(null,true).notify)
        assertFalse(ReminderPolicy.observe(true,null).notify)
        assertEquals(true,ReminderPolicy.observe(true,null).state)
        assertFalse(ReminderPolicy.observe(true,true).notify)
        assertTrue(ReminderPolicy.observe(false,true).notify)
        assertFalse(ReminderPolicy.observe(false,null).notify)
        assertEquals(false,ReminderPolicy.observe(false,null).state)
    }
    @Test fun roundRobin(){
        val entries=(1..8).map{Favorite(Room(Platform.BILIBILI,it.toString()),notifyOnLive=true)}
        val (first,next)=ReminderPolicy.batch(entries,0)
        assertEquals(6,first.size);assertEquals(6,next)
        val (second,_)=ReminderPolicy.batch(entries,next)
        assertTrue((first+second).containsAll(entries))
    }
    @Test fun optInSurvivesBackup(){
        val f=Favorite(Room(Platform.HUYA,"123"),notifyOnLive=true)
        assertEquals(listOf(f),FavoriteStore.decode(FavoriteStore.encode(listOf(f))))
    }
}
