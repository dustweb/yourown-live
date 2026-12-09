package io.github.dustweb.yourownlive

import android.app.Activity
import android.graphics.Color
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** Explicit edge-to-edge layout; keep controls, scrolling content and IME
 * inside the system-bar and display-cutout safe area. The video itself may
 * extend to the edge in immersive/PiP mode. */
internal object ScreenInsets{
    fun bind(activity:Activity,root:View,immersive:()->Boolean={false}){
        val w=activity.window
        WindowCompat.setDecorFitsSystemWindows(w,false)
        @Suppress("DEPRECATION")
        run{
            w.statusBarColor=Color.TRANSPARENT;w.navigationBarColor=Color.TRANSPARENT
            w.isStatusBarContrastEnforced=false;w.isNavigationBarContrastEnforced=false
        }
        val left=root.paddingLeft;val top=root.paddingTop;val right=root.paddingRight;val bottom=root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root){v,insets->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime=insets.getInsets(WindowInsetsCompat.Type.ime())
            val full=immersive()
            val l=left+if(full)0 else safe.left
            val t=top+if(full)0 else safe.top
            val r=right+if(full)0 else safe.right
            val b=bottom+if(full)0 else maxOf(safe.bottom,ime.bottom)
            if(v.paddingLeft!=l||v.paddingTop!=t||v.paddingRight!=r||v.paddingBottom!=b)v.setPadding(l,t,r,b)
            appearance(activity,v,full)
            insets
        }
        appearance(activity,root,immersive())
        ViewCompat.requestApplyInsets(root)
    }
    fun appearance(activity:Activity,view:View,immersive:Boolean){
        val controller=WindowCompat.getInsetsController(activity.window,view)
        controller.isAppearanceLightStatusBars=!MobileUi.dark&&!immersive
        controller.isAppearanceLightNavigationBars=!MobileUi.dark&&!immersive
    }
}
internal object LayoutPolicy{
    fun wideDevice(widthDp:Int,heightDp:Int,smallestDp:Int)=smallestDp>=600||(widthDp>=720&&heightDp>=540)
    fun splitWatch(widthDp:Int,full:Boolean)=!full&&widthDp>=720
    fun gridColumns(widthDp:Int)=(widthDp/180).coerceIn(2,4)
}
