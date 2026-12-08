package io.github.dustweb.yourownlive
import android.content.Context
import android.view.View
import android.widget.FrameLayout
/** Measure actual column width, keeping each live cover at 16:9. */
class AspectCover(context:Context):FrameLayout(context){
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val w=View.MeasureSpec.getSize(widthMeasureSpec)
        if(w>0)super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec((w*9/16).coerceAtLeast(1),View.MeasureSpec.EXACTLY))
        else super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }
}
