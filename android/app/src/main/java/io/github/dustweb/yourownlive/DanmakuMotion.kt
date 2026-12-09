package io.github.dustweb.yourownlive

/** All items use the same pixels/ms for a given viewport, so checking the
 * newest item in a lane also guarantees the preceding items cannot be caught. */
internal object DanmakuMotion{
    fun speed(width:Int)=width.coerceAtLeast(1)/7000f
    fun x(width:Int,start:Long,now:Long)=width-speed(width)*(now-start).coerceAtLeast(0L)
    fun canEnter(width:Int,start:Long,textWidth:Float,now:Long,gap:Float)=x(width,start,now)+textWidth<=width-gap
    fun exited(width:Int,start:Long,textWidth:Float,now:Long)=x(width,start,now)+textWidth<=0f
}
