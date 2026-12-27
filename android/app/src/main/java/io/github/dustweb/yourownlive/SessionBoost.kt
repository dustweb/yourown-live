package io.github.dustweb.yourownlive

import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/** A positive session id is mandatory. Never attach to the global output mix. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SessionBoost(private val notifyFailure:()->Unit):Player.Listener{
    private var player:ExoPlayer?=null
    private var effect:LoudnessEnhancer?=null
    var percent=100
        private set
    fun attach(next:ExoPlayer?){
        if(player===next)return
        player?.removeListener(this)
        release()
        player=next
        next?.addListener(this)
        update(next?.audioSessionId?:0)
    }
    fun choose(value:Int){
        percent=if(ViewingOptions.gainMb(value)>0)value else 100
        update(player?.audioSessionId?:0)
    }
    override fun onAudioSessionIdChanged(audioSessionId:Int){update(audioSessionId)}
    private fun release(){
        runCatching{effect?.release()}
        effect=null
    }
    private fun update(id:Int){
        release()
        if(id<=0||percent==100)return
        try{
            val enhancer=LoudnessEnhancer(id)
            effect=enhancer
            enhancer.setTargetGain(ViewingOptions.gainMb(percent))
            check(enhancer.setEnabled(true)==android.media.audiofx.AudioEffect.SUCCESS)
        }catch(e:RuntimeException){
            release();percent=100;notifyFailure()
        }
    }
}
