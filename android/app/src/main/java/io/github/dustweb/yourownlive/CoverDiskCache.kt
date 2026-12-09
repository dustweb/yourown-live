package io.github.dustweb.yourownlive

import java.io.File
import java.security.MessageDigest

/** Bounded public-cover cache. File names are hashes, never URLs or credentials.
 * All calls are made by cover workers, not the UI thread. */
internal class CoverDiskCache(
    private val directory:File,
    private val maxBytes:Long=24L*1024*1024,
    private val ttlMs:Long=6L*60*60*1000,
    private val clock:()->Long={System.currentTimeMillis()}
){
    companion object{
        const val MAX_IMAGE=2*1024*1024
        private const val MAX_FILES=256
        private const val HEADER=8
    }
    private fun key(url:String)=MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
    private fun validFiles()=directory.listFiles()?.filter{it.isFile&&it.name.matches(Regex("[a-f0-9]{64}\\.cover"))}.orEmpty()
    @Synchronized fun read(url:String):ByteArray?=runCatching{
        val f=File(directory,key(url)+".cover")
        if(!f.isFile)return null
        if(f.length() !in (HEADER+1L)..(HEADER+MAX_IMAGE.toLong())){f.delete();return null}
        val bytes=java.io.DataInputStream(f.inputStream().buffered()).use{input->
            val created=input.readLong()
            if(clock()-created !in 0..ttlMs){f.delete();return null}
            ByteArray((f.length()-HEADER).toInt()).also{input.readFully(it)}
        }
        f.setLastModified(clock());bytes
    }.getOrNull()
    @Synchronized fun write(url:String,bytes:ByteArray){
        if(bytes.isEmpty()||bytes.size>MAX_IMAGE||bytes.size+HEADER>maxBytes)return
        runCatching{
            if(!directory.isDirectory&&!directory.mkdirs())return
            val name=key(url)+".cover"
            val dst=File(directory,name)
            val tmp=File(directory,name+".tmp")
            try{
                java.io.DataOutputStream(tmp.outputStream().buffered()).use{it.writeLong(clock());it.write(bytes)}
                if(!tmp.renameTo(dst)){dst.delete();if(!tmp.renameTo(dst))return}
                dst.setLastModified(clock())
            }finally{tmp.delete()}
            trim()
        }
    }
    private fun trim(){
        val entries=validFiles().sortedBy{it.lastModified()}
        var total=entries.sumOf{it.length()};var count=entries.size
        for(entry in entries){
            if(total<=maxBytes&&count<=MAX_FILES)break
            val n=entry.length()
            if(entry.delete()){total-=n;count--}
        }
    }
    @Synchronized fun clear(){validFiles().forEach{it.delete()};directory.listFiles()?.filter{it.name.endsWith(".cover.tmp")}?.forEach{it.delete()}}
}
