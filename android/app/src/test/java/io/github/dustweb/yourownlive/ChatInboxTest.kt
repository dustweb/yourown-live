package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class ChatInboxTest{
    @Test fun latestAndOnlyOneScheduled(){
        val q=ChatInbox(4);q.reset(3)
        assertTrue(q.offer(3,ChatMessage("a","0")))
        for(i in 1..8)assertFalse(q.offer(3,ChatMessage("a",i.toString())))
        assertEquals(listOf("7","8"),q.drain(3,2).map{it.text})
        assertTrue(q.offer(3,ChatMessage("a","9")))
    }
    @Test fun oldGenerationCannotTouchNewBatch(){
        val q=ChatInbox();q.reset(1);q.offer(1,ChatMessage("a","old"));q.reset(2)
        assertTrue(q.offer(2,ChatMessage("b","new")))
        assertFalse(q.offer(1,ChatMessage("a","late")))
        assertTrue(q.drain(1,10).isEmpty())
        assertEquals(listOf("new"),q.drain(2,10).map{it.text})
    }
}
