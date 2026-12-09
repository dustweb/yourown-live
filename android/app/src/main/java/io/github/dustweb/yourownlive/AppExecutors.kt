package io.github.dustweb.yourownlive

import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Activity-owned workers. Keep player requests separate from discovery
 * and slow APK downloads so scrolling cannot starve an active room switch.
 * Favorite refresh retains its own rate-limited scheduler. */
internal class AppExecutors{
    val playback=Executors.newSingleThreadExecutor()
    val io=(Executors.newFixedThreadPool(4) as ThreadPoolExecutor).apply{
        setKeepAliveTime(20,TimeUnit.SECONDS);allowCoreThreadTimeOut(true)
    }
    val storage=Executors.newSingleThreadExecutor()
    fun close(){
        playback.shutdownNow();io.shutdownNow();storage.shutdownNow()
    }
}
