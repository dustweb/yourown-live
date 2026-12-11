package io.github.dustweb.yourownlive

/** One scheduled UI batch per generation, bounded, newest-first backlog policy. */
class ChatInbox(private val capacity:Int=96){
    init{require(capacity>0)}
    private val queue=ArrayDeque<ChatMessage>()
    private val paidQueue=ArrayDeque<ChatMessage>()
    private var generation=0
    private var pending=false
    @Synchronized fun reset(ticket:Int){generation=ticket;queue.clear();paidQueue.clear();pending=false}
    @Synchronized fun offer(ticket:Int,message:ChatMessage):Boolean{
        if(ticket!=generation)return false
        val target=if(message.paid!=null||message.paidDeleteId!=null)paidQueue else queue
        val limit=if(target===paidQueue)50 else capacity
        if(target.size>=limit)target.removeFirst()
        target.addLast(message.copy(user=message.user.take(40),text=message.text.take(180)))
        if(pending)return false
        pending=true
        return true
    }
    @Synchronized fun drain(ticket:Int,max:Int):List<ChatMessage>{
        require(max>0)
        if(ticket!=generation)return emptyList()
        while(queue.size>max)queue.removeFirst()
        val result=paidQueue.toList()+queue.toList()
        paidQueue.clear();queue.clear();pending=false
        return result
    }
}
