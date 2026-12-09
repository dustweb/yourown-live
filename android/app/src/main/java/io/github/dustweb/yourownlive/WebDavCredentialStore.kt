package io.github.dustweb.yourownlive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** No backup, plaintext preferences or export. The non-exportable AES key
 * belongs to this app's Android Keystore; the local file is authenticated. */
internal class WebDavCredentialStore(context:Context){
    private val file=AtomicFile(File(context.applicationContext.noBackupFilesDir,"webdav-credentials.v1"))
    private val alias="yourownlive.webdav.aes.v1"
    private fun keystore()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    private fun key(create:Boolean):SecretKey{
        val ks=keystore()
        (ks.getKey(alias,null) as? SecretKey)?.let{return it}
        check(create){"WebDAV 凭据密钥不可用"}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    fun save(config:WebDavConfig)=synchronized(lock){
        val bytes=JSONObject().put("directory",config.directory.toString()).put("username",config.username).put("password",config.password).toString().toByteArray(Charsets.UTF_8)
        try{
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key(true))
            val iv=cipher.iv
            require(iv.size in 12..32)
            val sealed=cipher.doFinal(bytes)
            val output=file.startWrite()
            try{
                output.write(byteArrayOf(1,iv.size.toByte()));output.write(iv);output.write(sealed)
                file.finishWrite(output)
            }catch(e:Exception){file.failWrite(output);throw e}
        }finally{bytes.fill(0)}
    }
    fun load():WebDavConfig?=synchronized(lock){
        val blob=try{file.openRead().use{stream->
            val buffer=ByteArray(16385);var used=0
            while(used<buffer.size){
                val n=stream.read(buffer,used,buffer.size-used)
                if(n<0)break
                if(n==0)throw java.io.IOException("凭据读取失败")
                used+=n
            }
            require(used<=16384){"凭据文件过大"}
            buffer.copyOf(used)
        }}catch(_:java.io.FileNotFoundException){return@synchronized null}
        require(blob.size in 30..16384&&blob[0].toInt()==1)
        val size=blob[1].toInt() and 255
        require(size in 12..32&&blob.size>2+size+16)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,blob.copyOfRange(2,2+size)))
        val plain=cipher.doFinal(blob,2+size,blob.size-2-size)
        try{
            val json=JSONObject(plain.toString(Charsets.UTF_8))
            WebDavConfig.parse(json.getString("directory"),json.getString("username"),json.getString("password"))
        }finally{plain.fill(0)}
    }
    fun clear()=synchronized(lock){file.delete();keystore().deleteEntry(alias)}
    companion object{private val lock=Any()}
}
