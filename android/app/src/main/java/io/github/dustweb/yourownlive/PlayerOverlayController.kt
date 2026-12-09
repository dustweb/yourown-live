package io.github.dustweb.yourownlive

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout

/** Owns player overlay/HUD/gesture lifetime. Activity owns playback and navigation. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlayerOverlayController(
    private val activity:Activity,
    private val ui:MobileUi,
    private val playerSource:()->ExoPlayer?,
    private val resultSource:()->Resolved?,
    private val roomSource:()->Room?,
    private val lineIndex:()->Int,
    private val wide:()->Boolean,
    private val voiceOnly:()->Boolean,
    private val watchVisible:()->Boolean,
    private val chatEnabled:()->Boolean,
    private val isFavorite:(Room)->Boolean,
    private val onFavorite:(Room)->Unit,
    private val onBack:()->Unit,
    private val onRotate:()->Unit,
    private val onChat:()->Unit,
    private val onQuality:()->Unit,
    private val onTimer:()->Unit,
    private val canCapture:()->Boolean,
    private val technicalInfo:()->PlaybackTechnicalInfo?,
    private val onSettingsChanged:()->Unit,
    private val showNotice:(String)->Unit
){
    private val prefs=activity.getPreferences(Context.MODE_PRIVATE)
    private val handler=Handler(Looper.getMainLooper())
    private val player get()=playerSource()
    private val result get()=resultSource()
    private val current get()=roomSource()
    private val index get()=lineIndex()
    private lateinit var playerFrame:FrameLayout
    private lateinit var video:PlayerView
    private lateinit var aspectAction:Button
    private lateinit var timerAction:Button
    private lateinit var overlayAspect:ImageButton
    private lateinit var overlayTimer:Button
    private lateinit var overlayCapture:ImageButton
    private lateinit var captureAction:Button
    private val hideOverlay=Runnable{setOverlayVisible(false)}
    private var rememberedVolume=1f
    var playerVolume=1f
        private set
    var aspectMode=VideoAspectMode.fromName(prefs.getString("videoAspectMode","FIT"))
        private set
    private fun dp(n:Int)=ui.dp(n)
    private fun column()=ui.column()
    private fun row()=ui.row()
    private lateinit var overlayFavorite:ImageButton
    private lateinit var overlayTop:LinearLayout
    private lateinit var overlayBottom:LinearLayout
    private lateinit var overlayTitle:TextView
    private lateinit var overlayPlay:ImageButton
    private lateinit var overlayMute:ImageButton
    private lateinit var overlayFull:ImageButton
    private lateinit var overlayChat:ImageButton
    private lateinit var overlayQuality:ImageButton
    var overlayVisible=false
        private set
    private var overlayAnimationEpoch=0
    var playerLocked=false
    private lateinit var overlayLock:ImageButton
    private lateinit var overlayDetails:TextView
    private lateinit var geekInfo:TextView
    var geekEnabled=prefs.getBoolean("geekInfo",false)
        private set
    private var geekInsetTop=0
    private var geekInsetRight=0
    private lateinit var gestureHud:LinearLayout
    private lateinit var hudLabel:TextView
    private lateinit var hudValue:TextView
    private lateinit var hudProgress:ProgressBar
    private var gestureAxis=0
    private val hideHud=Runnable{if(::gestureHud.isInitialized){
        gestureHud.animate().cancel();gestureHud.animate().alpha(0f).setDuration(180L).withEndAction{gestureHud.visibility=View.GONE}.start()
    }}

    fun bind(frame:FrameLayout,view:PlayerView){
        playerFrame=frame;video=view
        applyAspectMode();buildGeekOverlay();buildPlayerOverlay();buildGestureHud()
        ViewCompat.setOnApplyWindowInsetsListener(frame){_,insets->applyOverlayInsets(insets);insets}
        installGestures()
    }
    private fun buildGeekOverlay(){
        geekInfo=ui.label("",10f,Color.WHITE).apply{
            background=ui.shape(0x99000000.toInt(),6)
            setPadding(dp(7),dp(4),dp(7),dp(4));maxLines=2
            ellipsize=TextUtils.TruncateAt.END
            isClickable=false;isFocusable=false;visibility=View.GONE
        }
        playerFrame.addView(geekInfo,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.RIGHT))
    }
    fun setGeekEnabled(enabled:Boolean){
        geekEnabled=enabled;prefs.edit().putBoolean("geekInfo",enabled).apply()
        updateGeek()
    }
    fun updateGeek(){
        if(!::geekInfo.isInitialized)return
        val info=if(geekEnabled&&watchVisible()&&!voiceOnly()&&!activity.isInPictureInPictureMode)technicalInfo()else null
        if(info==null){geekInfo.visibility=View.GONE;return}
        val text=info.summary()
        if(geekInfo.text.toString()!=text)geekInfo.text=text
        geekInfo.visibility=View.VISIBLE
        val lp=geekInfo.layoutParams as FrameLayout.LayoutParams
        val top=geekInsetTop+dp(if(overlayVisible)68 else 6)
        val right=geekInsetRight+dp(6)
        if(lp.topMargin!=top||lp.rightMargin!=right){
            lp.topMargin=top;lp.rightMargin=right;geekInfo.layoutParams=lp
        }
    }
    fun localControls():LinearLayout{
        val row=row()
        aspectAction=ui.button("画面："+aspectMode.label,compact=true){cycleAspectMode()}
        timerAction=ui.button(SleepTimer.label(),compact=true){onTimer()}
        captureAction=ui.button("截图",compact=true){captureFrame()}.apply{isEnabled=false}
        ui.addWeight(row,aspectAction);ui.addWeight(row,timerAction);ui.addWeight(row,captureAction)
        return row
    }
    fun captureFrame(){
        if(!::video.isInitialized||!canCapture()){showNotice("当前没有可截图的视频画面");return}
        val surface=video.videoSurfaceView as? android.view.SurfaceView
        if(surface==null){showNotice("当前视频输出不支持截图");return}
        val target=player;val room=current
        FrameCapture.capture(activity,surface,{!activity.isDestroyed&&player===target&&current==room&&canCapture()}){message->
            if(!activity.isDestroyed&&!activity.isFinishing)showNotice(message)
        }
    }
    fun updateTimerUi(){
        if(::timerAction.isInitialized)timerAction.text=SleepTimer.label()
        if(::overlayTimer.isInitialized)overlayTimer.text=SleepTimer.label()
        updateOverlay()
    }
    fun setChatEnabled(on:Boolean){
        if(::overlayChat.isInitialized)overlayChat.setColorFilter(if(on)MobileUi.videoAccent else MobileUi.videoText)
    }
    fun updateFavorite(){
        if(!::overlayFavorite.isInitialized)return
        val saved=current?.let(isFavorite)==true
        overlayFavorite.setImageResource(if(saved)R.drawable.ic_bookmark_filled else R.drawable.ic_nav_favorite)
        overlayFavorite.setColorFilter(if(saved)MobileUi.videoAccent else MobileUi.videoText)
        overlayFavorite.contentDescription=if(saved)"取消收藏" else "收藏直播间"
    }
    fun close(){
        handler.removeCallbacksAndMessages(null)
        clearHud()
        if(::video.isInitialized)video.setOnTouchListener(null)
        if(::playerFrame.isInitialized)ViewCompat.setOnApplyWindowInsetsListener(playerFrame,null)
        if(::overlayTop.isInitialized){overlayTop.animate().cancel();overlayBottom.animate().cancel()}
    }
    private fun buildPlayerOverlay(){
        overlayTop=row().apply{
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(MobileUi.videoTopScrim,Color.TRANSPARENT))
            setPadding(dp(6),dp(4),dp(6),dp(10));visibility=View.GONE
        }
        overlayTop.addView(ui.iconButton(R.drawable.ic_back,"返回",MobileUi.videoText,MobileUi.videoControl){onBack()},LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayTitle=ui.label("",13f,Color.WHITE,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)}
        val heading=column().apply{addView(overlayTitle);addView(ui.gap(3))}
        overlayDetails=ui.label("",11f,MobileUi.videoMuted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)}
        heading.addView(overlayDetails)
        overlayTop.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
        overlayCapture=ui.iconButton(R.drawable.ic_capture,"截图",MobileUi.videoText,MobileUi.videoControl){captureFrame()}
        overlayTop.addView(overlayCapture,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayFavorite=ui.iconButton(R.drawable.ic_nav_favorite,"收藏",MobileUi.videoText,MobileUi.videoControl){current?.let(onFavorite)}
        overlayTop.addView(overlayFavorite,LinearLayout.LayoutParams(dp(44),dp(44)))
        playerFrame.addView(overlayTop,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        overlayBottom=row().apply{
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,intArrayOf(MobileUi.videoBottomScrim,Color.TRANSPARENT))
            setPadding(dp(8),dp(10),dp(8),dp(5));visibility=View.GONE
        }
        overlayPlay=ui.iconButton(R.drawable.ic_play,"播放 / 暂停",MobileUi.videoText,MobileUi.videoControl){player?.let{if(it.playWhenReady)it.pause()else it.play()};showOverlay()}
        overlayBottom.addView(overlayPlay,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayMute=ui.iconButton(R.drawable.ic_volume,"静音 / 恢复",MobileUi.videoText,MobileUi.videoControl){toggleMute();showOverlay()}
        overlayBottom.addView(overlayMute,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        overlayBottom.addView(View(activity),LinearLayout.LayoutParams(0,1,1f))
        overlayChat=ui.iconButton(R.drawable.ic_chat,"弹幕",MobileUi.videoText,MobileUi.videoControl){onChat();showOverlay()}
        overlayBottom.addView(overlayChat,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayQuality=ui.iconButton(R.drawable.ic_quality,"画质和线路",MobileUi.videoText,MobileUi.videoControl){onQuality()}
        overlayBottom.addView(overlayQuality,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        overlayAspect=ui.iconButton(R.drawable.ic_expand,"画面比例",MobileUi.videoText,MobileUi.videoControl){cycleAspectMode();showOverlay()}
        overlayBottom.addView(overlayAspect,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayTimer=ui.button(SleepTimer.label(),compact=true){onTimer()}
        overlayBottom.addView(overlayTimer,LinearLayout.LayoutParams(-2,dp(44)))
        overlayFull=ui.iconButton(R.drawable.ic_expand,"全屏",MobileUi.videoText,MobileUi.videoControl){onRotate()}
        overlayBottom.addView(overlayFull,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        playerFrame.addView(overlayBottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        overlayLock=ui.iconButton(R.drawable.ic_unlock,"锁定全屏",MobileUi.videoText,MobileUi.videoControl){togglePlayerLock()}.apply{visibility=View.GONE}
        playerFrame.addView(overlayLock,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.CENTER_VERTICAL or Gravity.START).apply{marginStart=dp(12)})
    }
    fun updateOverlay(){
        if(!::overlayPlay.isInitialized)return
        val p=player
        val capture=canCapture()
        overlayCapture.isEnabled=capture;overlayCapture.alpha=if(capture)1f else 0.4f
        if(::captureAction.isInitialized)captureAction.isEnabled=capture
        overlayTitle.text=result?.title?:current?.platform?.label.orEmpty()
        val format=p?.videoFormat
        val quality=format?.let{if(it.width>0&&it.height>0)minOf(it.width,it.height).toString()+"P" else ""}.orEmpty()
        val protocol=result?.streams?.getOrNull(index)?.let{if(it.hls)"HLS" else if(it.enhancedFlv)"HEVC-FLV" else if(current?.platform==Platform.DIRECT)"媒体" else "FLV"}.orEmpty()
        val clock=java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date())
        overlayDetails.text=listOf(clock,quality,protocol,SleepTimer.minutes().takeIf{it>0}?.let{"定时 "+it+"m"}.orEmpty()).filter{it.isNotBlank()}.joinToString(" · ")
        overlayAspect.visibility=if(wide())View.VISIBLE else View.GONE
        overlayAspect.contentDescription="画面比例："+aspectMode.label
        overlayTimer.visibility=if(wide())View.VISIBLE else View.GONE
        overlayTimer.text=SleepTimer.label()
        overlayLock.setImageResource(if(playerLocked)R.drawable.ic_lock else R.drawable.ic_unlock)
        overlayLock.contentDescription=if(playerLocked)"解除全屏锁定" else "锁定全屏"
        overlayLock.setColorFilter(if(playerLocked)MobileUi.videoAccent else MobileUi.videoText)
        overlayPlay.setImageResource(if(p?.playWhenReady==true)R.drawable.ic_pause else R.drawable.ic_play)
        overlayMute.setImageResource(if(playerVolume<=0.001f)R.drawable.ic_muted else R.drawable.ic_volume)
        overlayFull.setImageResource(if(wide())R.drawable.ic_collapse else R.drawable.ic_expand)
        overlayFull.contentDescription=if(wide())"退出全屏" else "全屏"
        overlayChat.setColorFilter(if(chatEnabled())MobileUi.videoAccent else MobileUi.videoText)
        overlayQuality.isEnabled=result!=null
        overlayQuality.alpha=if(result!=null)1f else 0.4f
        updateFavorite();updateGeek()
    }
    fun setOverlayVisible(visible:Boolean){
        if(!::overlayTop.isInitialized)return
        val usable=player?.mediaItemCount?.let{it>0}==true&&!voiceOnly()&&watchVisible()&&!activity.isInPictureInPictureMode
        if(!usable)playerLocked=false
        val show=visible&&usable&&!playerLocked
        val epoch=++overlayAnimationEpoch
        overlayVisible=show
        listOf(overlayTop,overlayBottom).forEach{v->
            v.animate().cancel()
            if(show){
                if(v.visibility!=View.VISIBLE){v.alpha=0f;v.visibility=View.VISIBLE}
                v.animate().alpha(1f).setDuration(180).start()
            }else if(usable&&v.visibility==View.VISIBLE&&!playerLocked){
                v.animate().alpha(0f).setDuration(180).withEndAction{
                    if(epoch==overlayAnimationEpoch&&!overlayVisible)v.visibility=View.GONE
                }.start()
            }else{v.alpha=0f;v.visibility=View.GONE}
        }
        overlayLock.visibility=if(usable&&wide()&&(show||playerLocked))View.VISIBLE else View.GONE
        handler.removeCallbacks(hideOverlay)
        if(show&&player?.playWhenReady==true)handler.postDelayed(hideOverlay,3500)
        updateOverlay()
    }
    fun showOverlay(){setOverlayVisible(true)}
    fun togglePlayerLock(){
        if(!wide()||player?.mediaItemCount?.let{it>0}!=true)return
        playerLocked=!playerLocked
        setOverlayVisible(!playerLocked)
        if(playerLocked)showNotice("全屏已锁定，点击左侧锁图标解锁")
    }
    fun applyOverlayInsets(insets:WindowInsetsCompat?){
        if(!::overlayLock.isInitialized)return
        val safe=if(wide()&&!activity.isInPictureInPictureMode)insets?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout()) else null
        val left=safe?.left?:0;val right=safe?.right?:0
        geekInsetTop=safe?.top?:0;geekInsetRight=right;updateGeek()
        fun margins(view:View,top:Int,bottom:Int){
            val lp=view.layoutParams as FrameLayout.LayoutParams
            if(lp.leftMargin!=left||lp.rightMargin!=right||lp.topMargin!=top||lp.bottomMargin!=bottom){
                lp.leftMargin=left;lp.rightMargin=right;lp.topMargin=top;lp.bottomMargin=bottom;view.layoutParams=lp
            }
        }
        margins(overlayTop,safe?.top?:0,0);margins(overlayBottom,0,safe?.bottom?:0)
        val lock=overlayLock.layoutParams as FrameLayout.LayoutParams
        if(lock.leftMargin!=left+dp(12)){lock.leftMargin=left+dp(12);overlayLock.layoutParams=lock}
    }
    private fun buildGestureHud(){
        gestureHud=column().apply{
            gravity=Gravity.CENTER;background=ui.shape(MobileUi.hudBackground,18)
            setPadding(dp(18),dp(14),dp(18),dp(14));visibility=View.GONE
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        hudLabel=ui.label("",13f,MobileUi.videoMuted,true);gestureHud.addView(hudLabel);gestureHud.addView(ui.gap(6))
        hudValue=ui.label("",24f,MobileUi.videoText,true);gestureHud.addView(hudValue);gestureHud.addView(ui.gap(10))
        hudProgress=ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=100;progressTintList=ColorStateList.valueOf(MobileUi.videoAccent)
        }
        gestureHud.addView(hudProgress,LinearLayout.LayoutParams(dp(112),dp(5)))
        playerFrame.addView(gestureHud,FrameLayout.LayoutParams(dp(164),-2,Gravity.CENTER))
    }
    private fun showHud(label:String,value:Float){
        handler.removeCallbacks(hideHud);gestureHud.animate().cancel()
        hudLabel.text=label;val percent=(value*100+0.5f).toInt().coerceIn(0,100)
        hudValue.text=percent.toString()+"%";hudProgress.progress=percent
        gestureHud.alpha=1f;gestureHud.visibility=View.VISIBLE
    }
    fun clearHud(){
        handler.removeCallbacks(hideHud)
        if(::gestureHud.isInitialized){gestureHud.animate().cancel();gestureHud.visibility=View.GONE}
        gestureAxis=0
    }
    private fun toggleMute(){
        if(playerVolume>0.001f){rememberedVolume=playerVolume;playerVolume=0f}
        else playerVolume=rememberedVolume.coerceIn(0.1f,1f)
        player?.volume=playerVolume;updateOverlay()
    }
    fun applyAspectMode(){
        if(!::video.isInitialized)return
        video.resizeMode=when(aspectMode.effective(activity.isInPictureInPictureMode)){
            VideoAspectMode.FIT->AspectRatioFrameLayout.RESIZE_MODE_FIT
            VideoAspectMode.FILL->AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            VideoAspectMode.STRETCH->AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
    }
    fun cycleAspectMode(){
        aspectMode=aspectMode.next()
        prefs.edit().putString("videoAspectMode",aspectMode.name).apply()
        applyAspectMode()
        if(::aspectAction.isInitialized)aspectAction.text="画面："+aspectMode.label
        updateOverlay();onSettingsChanged()
        showNotice("画面："+aspectMode.label)
    }
    private fun installGestures(){
        val detector=GestureDetector(activity,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent):Boolean{gestureAxis=0;return true}
            override fun onSingleTapConfirmed(e:MotionEvent):Boolean{
                if(playerLocked)return true
                if(overlayVisible)setOverlayVisible(false)else showOverlay()
                return true
            }
            override fun onDoubleTap(e:MotionEvent):Boolean{
                if(!activity.isInPictureInPictureMode&&!playerLocked)onRotate()
                return true
            }
            override fun onScroll(e1:MotionEvent?,e2:MotionEvent,distanceX:Float,distanceY:Float):Boolean{
                if(playerLocked||e1==null||video.height<=0)return false
                if(gestureAxis==0){
                    val x=kotlin.math.abs(e2.x-e1.x);val y=kotlin.math.abs(e2.y-e1.y)
                    if(y<x)return false
                    gestureAxis=if(e1.x<video.width/2)1 else 2
                    video.parent?.requestDisallowInterceptTouchEvent(true)
                }
                val delta=distanceY/video.height.toFloat()
                if(gestureAxis==1){
                    val attributes=activity.window.attributes
                    val brightness=attributes.screenBrightness.takeIf{it>=0f}?:runCatching{
                        android.provider.Settings.System.getInt(activity.contentResolver,android.provider.Settings.System.SCREEN_BRIGHTNESS)/255f
                    }.getOrDefault(0.5f)
                    val value=(brightness+delta).coerceIn(0.05f,1f)
                    attributes.screenBrightness=value;activity.window.attributes=attributes;showHud("亮度",value)
                }else{
                    playerVolume=(playerVolume+delta).coerceIn(0f,1f);player?.volume=playerVolume
                    if(playerVolume>0.001f)rememberedVolume=playerVolume
                    showHud("音量",playerVolume)
                    overlayMute.setImageResource(if(playerVolume<=0.001f)R.drawable.ic_muted else R.drawable.ic_volume)
                }
                return true
            }
        })
        video.setOnTouchListener{_,event->
            if(activity.isInPictureInPictureMode||player?.mediaItemCount?.let{it>0}!=true)return@setOnTouchListener false
            // Start ownership before a ScrollView can intercept the first move;
            // controls outside the video retain ordinary scrolling.
            if(event.actionMasked==MotionEvent.ACTION_DOWN)video.parent?.requestDisallowInterceptTouchEvent(true)
            val handled=if(playerLocked)true else detector.onTouchEvent(event)
            if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL){
                video.parent?.requestDisallowInterceptTouchEvent(false)
                if(gestureAxis!=0){handler.removeCallbacks(hideHud);handler.postDelayed(hideHud,800)}
                gestureAxis=0
            }
            handled||event.actionMasked==MotionEvent.ACTION_DOWN
        }
    }
}
