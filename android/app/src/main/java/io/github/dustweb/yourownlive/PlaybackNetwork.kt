package io.github.dustweb.yourownlive

import android.content.Context
import android.net.ConnectivityManager

/** Metered includes cellular and user-marked metered Wi-Fi. No active
 * network is not mistaken for a metered connection. Consent is process-only. */
internal object PlaybackNetwork{
    @Volatile private var accepted=false
    fun metered(context:Context):Boolean=runCatching{
        val cm=context.getSystemService(ConnectivityManager::class.java)
        cm.activeNetwork!=null&&cm.isActiveNetworkMetered
    }.getOrDefault(false)
    fun needsConsent(mode:CellularGuardMode,metered:Boolean)=metered&&mode==CellularGuardMode.ASK&&!accepted
    fun accept(){accepted=true}
    fun resetConsent(){accepted=false}
}
