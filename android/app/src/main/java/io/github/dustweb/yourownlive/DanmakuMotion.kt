package io.github.dustweb.yourownlive

import kotlin.math.pow

/** Native adaptation of upstream v0.1.19 viewport motion policy.
 * Preserve normal phone speed. Above 700dp use sublinear scaling and a
 * bounded viewport velocity, in density-independent coordinates.
 * All bullets in a lane share velocity, preventing length-based catch-up. */
internal object DanmakuMotion{
    private fun safeDensity(value:Float)=value.takeIf{it.isFinite()&&it>0f}?:1f
    fun speed(width:Int,speedPercent:Int=100,density:Float=1f):Float{
        val d=safeDensity(density)
        val dp=width.coerceAtLeast(1)/d
        val baseline=if(dp<=700f)dp/7000f else (0.1f*(dp/700f).pow(.42f)).coerceAtMost(.18f)
        return baseline*d*speedPercent.coerceIn(60,160)/100f
    }
    fun x(width:Int,start:Long,now:Long,speedPercent:Int=100,density:Float=1f)=width-speed(width,speedPercent,density)*(now-start).coerceAtLeast(0L)
    fun canEnter(width:Int,start:Long,textWidth:Float,now:Long,gap:Float,speedPercent:Int=100,density:Float=1f)=x(width,start,now,speedPercent,density)+textWidth<=width-gap
    fun exited(width:Int,start:Long,textWidth:Float,now:Long,speedPercent:Int=100,density:Float=1f)=x(width,start,now,speedPercent,density)+textWidth<=0f
    fun fontScale(width:Int,density:Float):Float{
        val dp=width.coerceAtLeast(0)/safeDensity(density)
        return when{
            dp<=0f->1f
            dp<320f->(dp/320f).coerceIn(.8f,1f)
            dp>700f->(dp/700f).pow(.42f).coerceAtMost(1.45f)
            else->1f
        }
    }
    /** Reflow keeps visible progress and off-left glyph progress, then
     * enforces the final measured preceding tail. No off-right queue. */
    fun resizedX(oldX:Float,oldWidth:Int,newWidth:Int,fontRatio:Float,textWidth:Float,previousTail:Float?,gap:Float):Float?{
        if(oldWidth<=0||newWidth<=0||!oldX.isFinite()||!textWidth.isFinite()||textWidth<=0f)return null
        val remapped=if(oldX>=0f)oldX/oldWidth*newWidth else oldX*(fontRatio.takeIf{it.isFinite()&&it>0f}?:1f)
        if(remapped+textWidth<=0f)return null
        val safe=if(previousTail!=null)maxOf(remapped,previousTail+gap)else remapped
        return safe.takeIf{it<=newWidth&&it+textWidth>0f}
    }
    fun laneSpacing(density:Int)=1.45f+(100-density.coerceIn(25,100))*0.012f
    fun gap(textSize:Float,density:Int)=textSize*(1f+(100-density.coerceIn(25,100))*0.018f)
    fun maxItems(density:Int)=(48*density.coerceIn(25,100)/100).coerceAtLeast(12)
}
