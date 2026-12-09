package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow
class PaletteContrastTest{
    private fun luminance(color:Int):Double{
        fun c(shift:Int):Double{
            val v=((color ushr shift) and 255)/255.0
            return if(v<=0.04045)v/12.92 else ((v+0.055)/1.055).pow(2.4)
        }
        return c(16)*0.2126+c(8)*0.7152+c(0)*0.0722
    }
    private fun contrast(a:Int,b:Int):Double{
        val l=luminance(a);val r=luminance(b)
        return (maxOf(l,r)+0.05)/(minOf(l,r)+0.05)
    }
    @Test fun readableNormalTextAndInputs(){
        for(dark in listOf(true,false)){
            val p=MobileUi.paletteFor(dark)
            listOf(p.text to p.surface,p.text to p.raised,p.muted to p.surface,p.hint to p.raised,p.accentInk to p.accent,p.accent to p.surface).forEach{(fg,bg)->
                assertTrue("dark="+dark+" contrast="+contrast(fg,bg),contrast(fg,bg)>=4.5)
            }
        }
    }
    @Test fun videoOverlaysAreIndependentOfLightTheme(){
        assertTrue(contrast(MobileUi.videoMuted,MobileUi.hudBackground)>=4.5)
        assertTrue(contrast(MobileUi.videoAccent,MobileUi.coverBadge)>=4.5)
    }
}
