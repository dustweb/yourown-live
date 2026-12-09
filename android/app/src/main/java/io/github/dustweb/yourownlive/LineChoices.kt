package io.github.dustweb.yourownlive

/** Only the current resolved deferred stream is retained; other alternatives
 * remain descriptors and get new signatures when selected. */
data class LineChoice(val label:String,val index:Int?=null,val deferred:DeferredLine?=null)
object LineChoices{
    fun choices(result:Resolved):List<LineChoice>{
        val direct=result.streams.mapIndexedNotNull{i,stream->
            if(stream.deferredLine==null)LineChoice(stream.label,index=i)else null
        }
        return direct+result.deferred.map{LineChoice(it.label+" · 按需解析",deferred=it)}
    }
    fun selected(result:Resolved,index:Int,choices:List<LineChoice>):Int{
        val stream=result.streams.getOrNull(index)?:return -1
        return choices.indexOfFirst{it.index==index||(stream.deferredLine!=null&&it.deferred==stream.deferredLine)}
    }
    fun withFreshStream(result:Resolved,stream:Stream):Resolved=
        result.copy(streams=result.streams.filter{it.deferredLine==null&&it.url!=stream.url}+stream)
    fun nextKnown(result:Resolved,index:Int):Int?=
        (index+1 until result.streams.size).firstOrNull{result.streams[it].deferredLine==null}
}
