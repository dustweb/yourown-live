package io.github.dustweb.yourownlive

import java.io.File
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/** Bounded public-cover cache. No URLs stored on disk. All I/O is on cover workers.
 * Share a process-wide lock/revision so overlapping Activity lifetimes do not
 * maintain independent, stale capacity estimates for the same directory. */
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
        private val lock=Any()
        private var revision=0L
        private val filePattern=Regex("[a-f0-9]{64}\\.cover")
    }
    private var localRevision=-1L
    private var writes=0
    private var bytesOnDisk=0L
    private var count=0
    private fun key(url:String)=MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
    private fun files()=directory.listFiles()?.filter{it.isFile&&filePattern.matches(it.name)}.orEmpty()
    private fun mutated(){revision++;localRevision=revision}
    private fun reconcile(){
        val entries=files()
        bytesOnDisk=entries.sumOf{it.length()};count=entries.size
        writes=0;localRevision=revision
    }
    private fun ready(){if(localRevision!=revision||writes>=16)reconcile()}
    private fun remove(f:File):Boolean{
        val n=f.length()
        if(!f.delete())return false
        bytesOnDisk=(bytesOnDisk-n).coerceAtLeast(0L);count=(count-1).coerceAtLeast(0)
        mutated();return true
    }
    private fun fit(extraBytes:Long,extraCount:Int,except:File?=null):Boolean{
        if(bytesOnDisk+extraBytes<=maxBytes&&count+extraCount<=MAX_FILES)return true
        reconcile()
        for(entry in files().sortedWith(compareBy<File>{it.lastModified()}.thenBy{it.name})){
            if(bytesOnDisk+extraBytes<=maxBytes&&count+extraCount<=MAX_FILES)break
            if(entry!=except)remove(entry)
        }
        return bytesOnDisk+extraBytes<=maxBytes&&count+extraCount<=MAX_FILES
    }
    fun read(url:String):ByteArray?=synchronized(lock){
        runCatching{
            ready();fit(0,0)
            val f=File(directory,key(url)+".cover")
            if(!f.isFile)return@synchronized null
            if(f.length() !in (HEADER+1L)..(HEADER+MAX_IMAGE.toLong())){remove(f);return@synchronized null}
            val value=DataInputStream(f.inputStream().buffered()).use{input->
                val created=input.readLong()
                if(clock()-created !in 0..ttlMs)null
                else ByteArray((f.length()-HEADER).toInt()).also{input.readFully(it)}
            }
            if(value==null){remove(f);return@synchronized null}
            f.setLastModified(clock());value
        }.getOrNull()
    }
    fun write(url:String,bytes:ByteArray)=synchronized(lock){
        if(bytes.isEmpty()||bytes.size>MAX_IMAGE||bytes.size.toLong()+HEADER>maxBytes)return@synchronized
        runCatching{
            if(!directory.isDirectory&&!directory.mkdirs())return@synchronized
            ready()
            val name=key(url)+".cover"
            val dst=File(directory,name);val tmp=File(directory,name+".tmp")
            val existed=dst.isFile;val old=if(existed)dst.length()else 0L
            val delta=bytes.size.toLong()+HEADER-old
            if(!fit(delta,if(existed)0 else 1,dst))return@synchronized
            try{
                DataOutputStream(tmp.outputStream().buffered()).use{it.writeLong(clock());it.write(bytes)}
                if(!tmp.renameTo(dst)){
                    if(dst.isFile&&!remove(dst))return@synchronized
                    if(!tmp.renameTo(dst))return@synchronized
                    reconcile();mutated()
                }else{
                    bytesOnDisk+=delta;if(!existed)count++
                    mutated()
                }
                dst.setLastModified(clock());writes++
                // External cache deletion is reconciled periodically; capacity
                // and file-count checks are still enforced for every write.
                if(writes>=16)reconcile()
                fit(0,0)
            }finally{tmp.delete()}
        }
        Unit
    }
    fun clear()=synchronized(lock){
        ready();files().forEach{remove(it)}
        directory.listFiles()?.filter{it.name.endsWith(".cover.tmp")}?.forEach{it.delete()}
        reconcile();mutated()
    }
}
