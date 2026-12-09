package io.github.dustweb.yourownlive

/** Changing options clears the queue so faster new messages cannot
 * catch older messages in a lane. */
internal object DanmakuMotion{
    fun speed(width:Int,speedPercent:Int=100)=width.coerceAtLeast(1)/7000f*speedPercent.coerceIn(60,160)/100f
    fun x(width:Int,start:Long,now:Long,speedPercent:Int=100)=width-speed(width,speedPercent)*(now-start).coerceAtLeast(0L)
    fun canEnter(width:Int,start:Long,textWidth:Float,now:Long,gap:Float,speedPercent:Int=100)=x(width,start,now,speedPercent)+textWidth<=width-gap
    fun exited(width:Int,start:Long,textWidth:Float,now:Long,speedPercent:Int=100)=x(width,start,now,speedPercent)+textWidth<=0f
    fun laneSpacing(density:Int)=1.45f+(100-density.coerceIn(25,100))*0.012f
    fun gap(textSize:Float,density:Int)=textSize*(1f+(100-density.coerceIn(25,100))*0.018f)
    fun maxItems(density:Int)=(48*density.coerceIn(25,100)/100).coerceAtLeast(12)
}
