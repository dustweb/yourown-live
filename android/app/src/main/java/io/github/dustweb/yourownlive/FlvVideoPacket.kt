package io.github.dustweb.yourownlive

import java.io.ByteArrayOutputStream

/** Legacy AVC/HEVC FLV and single-track Enhanced RTMP video tags. */
object FlvVideoPacket {
    data class Header(val hevc:Boolean,val type:Int,val key:Boolean,val offset:Int,val compositionMs:Int)
    private fun u(b:Byte)=b.toInt() and 255
    private fun signed24(a:ByteArray,offset:Int):Int{
        require(offset>=0&&a.size-offset>=3){"Truncated composition time"}
        val value=(u(a[offset]) shl 16) or (u(a[offset+1]) shl 8) or u(a[offset+2])
        return if(value and 0x800000!=0)value-0x1000000 else value
    }
    fun parse(a:ByteArray):Header?{
        require(a.isNotEmpty()){"Empty video tag"}
        val flag=u(a[0])
        if(flag and 0x80!=0){
            // Enhanced RTMP single-track video header, FourCC hvc1/hev1/avc1.
            val frame=(flag ushr 4) and 7
            val type=flag and 15
            if(frame==5||type==2||type==4||type==5)return null
            require(type in setOf(0,1,3)&&a.size>=5){"Unsupported enhanced FLV packet"}
            val codec=String(a,1,4,Charsets.US_ASCII)
            require(codec in setOf("hvc1","hev1","avc1")){"Unsupported FLV FourCC"}
            val cts=if(type==1)signed24(a,5)else 0
            return Header(codec!="avc1",if(type==0)0 else 1,frame==1,if(type==1)8 else 5,cts)
        }
        val frame=flag ushr 4
        if(frame==5)return null
        val codec=flag and 15
        require(codec==7||codec==12){"Unsupported legacy FLV codec"}
        require(a.size>=5){"Truncated FLV video packet"}
        val type=u(a[1])
        if(type==2)return null
        require(type==0||type==1)
        return Header(codec==12,type,frame==1,5,signed24(a,2))
    }
    fun annexB(data:ByteArray,offset:Int,lengthBytes:Int):ByteArray{
        require(offset in 0..data.size&&lengthBytes in 1..4)
        require(data.size<=8*1024*1024)
        val out=ByteArrayOutputStream()
        var pos=offset
        while(pos<data.size){
            require(data.size-pos>=lengthBytes){"Truncated NAL size"}
            var length=0L
            repeat(lengthBytes){length=(length shl 8) or u(data[pos++]).toLong()}
            require(length>0&&length<=data.size-pos){"Invalid NAL size"}
            require(out.size().toLong()+4+length<=12*1024*1024){"NAL output too large"}
            out.write(byteArrayOf(0,0,0,1));out.write(data,pos,length.toInt());pos+=length.toInt()
        }
        require(out.size()>0)
        return out.toByteArray()
    }
    // Preflight parameter-set lengths so the decoder config parser only sees bounded, complete input.
    fun checkHevcConfig(data:ByteArray){
        require(data.size in 23..262144&&u(data[0])==1){"Invalid hvcC"}
        var pos=23
        val count=u(data[22]);require(count in 1..64)
        repeat(count){
            require(data.size-pos>=3)
            pos++
            val n=(u(data[pos]) shl 8) or u(data[pos+1]);pos+=2
            require(n<=256)
            repeat(n){
                require(data.size-pos>=2)
                val length=(u(data[pos]) shl 8) or u(data[pos+1]);pos+=2
                require(length>=2&&length<=data.size-pos)
                pos+=length
            }
        }
        require(pos==data.size){"Invalid hvcC trailing bytes"}
    }
}
