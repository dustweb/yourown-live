package io.github.dustweb.yourownlive
import java.nio.ByteBuffer
import kotlin.random.Random

// Kotlin port of the upstream MIT-licensed src/main/douyin-abogus.ts.
// Only public guest playback request construction; no account token is used.
object DouyinSigner {
    private const val S3="ckdp1h4ZKsUB80/Mfvw36XIgR25+WQAlEi7NLboqYTOPuzmFjJnryx9HVGDaStCe"
    private const val S4="Dkdpgh2ZmsQB80/MfvV36XI1R45-WUAlEixNLwoqYTOPuzKFjJnry79HbGcaStCe"
    private const val INFO="1920|947|1920|1032|1920|1032|1920|1080|Win32"
    private val order=intArrayOf(34,44,56,61,73,29,70,45,35,49,38,66,51,68,28,48,64,47,30,71,26,55,31,69,59,40,62,63,27,72,41,74,57,52,42,39,33,67,53,43,65,46,36,24,60,32,79,80,84,85)
    private fun rot(x:Int,n:Int)=Integer.rotateLeft(x,n)
    fun sm3(input:ByteArray):ByteArray{
        val state=intArrayOf(0x7380166f,0x4914b2b9,0x172442d7,0xda8a0600.toInt(),0xa96f30bc.toInt(),0x163138aa,0xe38dee4d.toInt(),0xb0fb0e4e.toInt())
        val length=((input.size+9+63)/64)*64
        val padded=input.copyOf(length)
        padded[input.size]=0x80.toByte()
        val buf=ByteBuffer.wrap(padded);buf.putLong(length-8,input.size.toLong()*8)
        val w=IntArray(68)
        for(off in 0 until length step 64){
            for(i in 0..15)w[i]=buf.getInt(off+i*4)
            for(j in 16..67){
                val x=w[j-16] xor w[j-9] xor rot(w[j-3],15)
                w[j]=x xor rot(x,15) xor rot(x,23) xor rot(w[j-13],7) xor w[j-6]
            }
            var a=state[0];var b=state[1];var c=state[2];var d=state[3]
            var e=state[4];var f=state[5];var g=state[6];var h=state[7]
            for(j in 0..63){
                val t=if(j<16)0x79cc4519 else 0x7a879d8a
                val ff=if(j<16)a xor b xor c else (a and b) or (a and c) or (b and c)
                val gg=if(j<16)e xor f xor g else (e and f) or (e.inv() and g)
                val a12=rot(a,12)
                val ss1=rot(a12+e+rot(t,j),7);val ss2=ss1 xor a12
                val tt1=ff+d+ss2+(w[j] xor w[j+4]);val tt2=gg+h+ss1+w[j]
                d=c;c=rot(b,9);b=a;a=tt1
                h=g;g=rot(f,19);f=e;e=tt2 xor rot(tt2,9) xor rot(tt2,17)
            }
            val next=intArrayOf(a,b,c,d,e,f,g,h)
            for(i in 0..7)state[i]=state[i] xor next[i]
        }
        val out=ByteBuffer.allocate(32);state.forEach{out.putInt(it)};return out.array()
    }
    private fun u(b:Byte)=b.toInt() and 255
    private fun bytes(s:String):ByteArray{
        val result=ArrayList<Byte>()
        for(ch in s){val n=ch.code;if(n and 0xff00 != 0)result.add((n ushr 8).toByte());result.add(n.toByte())}
        return result.toByteArray()
    }
    private fun rc4(key:ByteArray,data:ByteArray):ByteArray{
        val box=IntArray(256){255-it};var j=0
        for(i in 0..255){j=(j*box[i]+j+u(key[i%key.size]))%256;val x=box[i];box[i]=box[j];box[j]=x}
        var ii=0;var jj=0
        return ByteArray(data.size){n->
            ii=(ii+1)%256;jj=(jj+box[ii])%256;val x=box[ii];box[ii]=box[jj];box[jj]=x
            (u(data[n]) xor box[(box[ii]+box[jj])%256]).toByte()
        }
    }
    private fun b64(data:ByteArray,alphabet:String):String{
        val out=StringBuilder()
        for(i in data.indices step 3){
            val len=minOf(3,data.size-i)
            val v=(u(data[i]) shl 16) or (if(len>1)u(data[i+1]) shl 8 else 0) or (if(len>2)u(data[i+2]) else 0)
            for(k in 0..len)out.append(alphabet[(v ushr (18-k*6)) and 63])
        }
        while(out.length%4!=0)out.append('=')
        return out.toString()
    }
    private fun digest(s:String)=sm3(sm3((s+"dhzx").toByteArray(Charsets.UTF_8)))
    private fun mask(a:Int,b:Int,low:Int=-1,high:Int=-1):List<Int>{
        val noise=Random.nextInt(65535)
        val l=(if(low<0)noise and 255 else low) and 255
        val h=(if(high<0)(noise ushr 8) and 255 else high) and 255
        return listOf((l and 0xaa) or (a and 0x55),(l and 0x55) or (a and 0xaa),(h and 0xaa) or (b and 0x55),(h and 0x55) or (b and 0xaa))
    }
    private fun probe():Int{var n=Random.nextInt(240);if(n>109)n+=n%2+1;return n and 255}
    private fun expand(data:List<Int>):List<Int>{
        val out=ArrayList<Int>()
        for(i in data.indices step 3){
            val rem=data.size-i
            if(rem<3){out.add(data[i]);if(rem>1&&data[i+1]!=0)out.add(data[i+1]);continue}
            val a=data[i];val b=data[i+1];val c=data[i+2];val noise=Random.nextInt(1000) and 255
            out.add((noise and 0x91) or (a and 0x6e));out.add((noise and 0x42) or (b and 0xbd));out.add((noise and 0x2c) or (c and 0xd3))
            out.add((a and 0x91) or (b and 0x42) or (c and 0x2c))
        }
        return out
    }
    fun sign(query:String,ua:String,now:Long=System.currentTimeMillis()):String{
        val q=digest(query);val body=digest("")
        val user=sm3(b64(rc4(byteArrayOf(0,1,14),bytes(ua.trim())),S3).toByteArray(Charsets.UTF_8))
        val info=bytes(INFO);val tail=bytes(((now+3) and 255).toString()+",")
        val f=IntArray(86)
        f[24]=41;f[26]=(((now-1721836800000L)/1209600000L) and 255).toInt();f[27]=6;f[28]=3;f[35]=1;f[38]=0x21;f[66]=3
        f[79]=info.size and 255;f[80]=(info.size ushr 8) and 255;f[84]=tail.size and 255;f[85]=(tail.size ushr 8) and 255
        fun setLE(first:Int,v:Long,n:Int){for(i in 0 until n)f[first+i]=((v ushr (8*i)) and 255).toInt()}
        setLE(29,now,6);setLE(44,14,4);setLE(40,0,4);setLE(60,now-1,6);setLE(67,6241,4);setLE(71,6383,4)
        fun chain(d:ByteArray,a:Int,b:Int,c:Int,i0:Int,i1:Int,offset:Int,sentinel:Int,fallback:Int){
            f[a]=u(d[i0]);f[b]=u(d[i1]);f[c]=(offset until d.size).map{u(d[it])}.firstOrNull{it!=sentinel}?:fallback
        }
        chain(q,48,49,51,9,18,3,11,12);chain(body,52,53,55,10,19,4,8,9);chain(user,56,57,59,11,21,5,12,13)
        val version=mask(1,0)+mask(1,0,probe(),(Random.nextInt(255) and 0x4d) or 0xb2)
        var checksum=version.fold(0){a,b->a xor b}
        val plain=ArrayList<Int>()
        for(k in order){val v=f[k] and 255;checksum=checksum xor v;plain.add(v)}
        plain.addAll(info.map{u(it)});plain.addAll(tail.map{u(it)});plain.add(checksum and 255)
        val header=mask(3,82,-1,Random.nextInt(40)).map{it.toByte()}.toByteArray()
        val sealed=rc4(byteArrayOf(0xd3.toByte()),(version+expand(plain)).map{it.toByte()}.toByteArray())
        return b64(header+sealed,S4)
    }
}
