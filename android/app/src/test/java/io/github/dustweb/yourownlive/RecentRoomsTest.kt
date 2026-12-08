package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class RecentRoomsTest{
    @Test fun movesNewestToTopAndKeepsStableIds(){
        val a=Room(Platform.HUYA,"123");val b=Room(Platform.BILIBILI,"456")
        val entries=RecentRooms.push(RecentRooms.push(RecentRooms.push(emptyList(),a,"old"),b,"b"),a,"new")
        assertEquals(listOf(a,b),entries.map{it.room})
        assertEquals("new",entries.first().title)
        assertEquals(entries,RecentRooms.decode(RecentRooms.encode(entries)))
    }
    @Test fun ignoresDirectAndHome(){
        val direct=Room(Platform.DIRECT,"https://example.invalid/test.flv?token=secret")
        assertTrue(RecentRooms.push(emptyList(),direct,"x").isEmpty())
        assertTrue(RecentRooms.push(emptyList(),Room(Platform.XIAOHONGSHU,"home"),"x").isEmpty())
    }
}
