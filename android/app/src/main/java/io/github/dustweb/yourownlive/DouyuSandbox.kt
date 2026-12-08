package io.github.dustweb.yourownlive

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextAction
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.security.MessageDigest

// Upstream uses Node vm. The mobile equivalent exposes only a digest function,
// no Java packages, Android context, network, file access, or application objects.
object DouyuSandbox {
    fun sign(script:String,rid:String,did:String,time:Long):String {
        require(script.length<=256*1024){"斗鱼签名脚本过大"}
        val deadline=System.nanoTime()+1_500_000_000L
        val factory=object:ContextFactory(){
            override fun makeContext():Context=super.makeContext().apply{
                optimizationLevel=-1
                languageVersion=Context.VERSION_ES6
                instructionObserverThreshold=10000
                setClassShutter{false}
            }
            override fun observeInstructionCount(cx:Context,count:Int){
                if(System.nanoTime()>deadline||Thread.currentThread().isInterrupted)throw EvaluatorException("签名脚本超时")
            }
        }
        return factory.call(ContextAction<String>{cx->
            val scope=cx.initSafeStandardObjects(null,false)
            val crypto=cx.newObject(scope)
            ScriptableObject.putProperty(crypto,"MD5",object:BaseFunction(){
                override fun call(cx:Context,scope:Scriptable,thisObj:Scriptable,args:Array<out Any>):Any{
                    val value=if(args.isEmpty())"" else Context.toString(args[0])
                    require(value.length<=256*1024)
                    return MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
                }
            })
            ScriptableObject.putProperty(scope,"CryptoJS",crypto)
            ScriptableObject.putProperty(scope,"__rid",rid)
            ScriptableObject.putProperty(scope,"__did",did)
            ScriptableObject.putProperty(scope,"__tt",time.toDouble())
            cx.evaluateString(scope,script,"douyu-signer",1,null)
            Context.toString(cx.evaluateString(scope,"String(ub98484234(__rid,__did,__tt))","douyu-call",1,null))
        })
    }
}
