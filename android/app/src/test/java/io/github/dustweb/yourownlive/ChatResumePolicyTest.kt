package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class ChatResumePolicyTest{
    private val room=Room(Platform.BILIBILI,"123")
    @Test fun resumesSameRoomForShortAndLongReturn(){
        val saved=ChatResumePolicy.capture(room,true,true)
        assertEquals(room,saved)
        for(time in listOf(100L,31000L)){
            assertNotEquals(ResumeAction.NONE,ResumeSnapshot(true,0).action(time,true))
            assertTrue(ChatResumePolicy.canRestore(saved,room,true,true,true))
        }
    }
    @Test fun explicitDisablePauseAndWrongRoomNeverRestore(){
        assertNull(ChatResumePolicy.capture(room,false,true))
        assertNull(ChatResumePolicy.capture(room,true,false))
        assertNull(ChatResumePolicy.capture(Room(Platform.XIAOHONGSHU,"123"),true,true))
        assertFalse(ChatResumePolicy.canRestore(room,Room(Platform.BILIBILI,"456"),true,true,true))
        assertFalse(ChatResumePolicy.canRestore(room,room,false,true,true))
        assertFalse(ChatResumePolicy.canRestore(room,room,true,false,true))
        assertFalse(ChatResumePolicy.canRestore(room,room,true,true,false))
    }
}
