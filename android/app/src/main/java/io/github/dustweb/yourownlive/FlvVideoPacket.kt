package io.github.dustweb.yourownlive

/** Legacy AVC/HEVC FLV and single-track Enhanced RTMP video tags. */
object FlvVideoPacket {
    data class Header(val hevc:Boolean,val type:Int,val key:Boolean,val offset:Int,val compositionMs:Int)
    private fun u(b:Byte)=b.toInt() and 255
    private fun signed24(a:ByteArray,offset:Int,size:Int):Int{
        require(offset>=0&&size-offset>=3){"Truncated composition time"}
        val value=(u(a[offset]) shl 16) or (u(a[offset+1]) shl 8) or u(a[offset+2])
        return if(value and 0x800000!=0)value-0x1000000 else value
    }
    fun parse(a:ByteArray,size:Int=a.size):Header?{
        require(size in 1..a.size){"Empty video tag"}
        val flag=u(a[0])
        if(flag and 0x80!=0){
            // Enhanced RTMP single-track video header, FourCC hvc1/hev1/avc1.
            val frame=(flag ushr 4) and 7
            val type=flag and 15
            if(frame==5||type==2||type==4||type==5)return null
            require((type==0||type==1||type==3)&&size>=5){"Unsupported enhanced FLV packet"}
            val fourcc=(u(a[1]) shl 24) or (u(a[2]) shl 16) or (u(a[3]) shl 8) or u(a[4])
            require(fourcc==0x68766331||fourcc==0x68657631||fourcc==0x61766331){"Unsupported FLV FourCC"}
            val cts=if(type==1)signed24(a,5,size)else 0
            return Header(fourcc!=0x61766331,if(type==0)0 else 1,frame==1,if(type==1)8 else 5,cts)
        }
        val frame=flag ushr 4
        if(frame==5)return null
        val codec=flag and 15
        require(codec==7||codec==12){"Unsupported legacy FLV codec"}
        require(size>=5){"Truncated FLV video packet"}
        val type=u(a[1])
        if(type==2)return null
        require(type==0||type==1)
        return Header(codec==12,type,frame==1,5,signed24(a,2,size))
    }
    // Validate the entire access unit before the extractor writes any sample
    // bytes, then visit NAL payloads directly from the reusable tag buffer.
    private inline fun walk(data:ByteArray,offset:Int,size:Int,lengthBytes:Int,visit:(Int,Int)->Unit):Int{
        require(size in 1..data.size&&offset in 0 until size&&lengthBytes in 1..4)
        require(size<=8*1024*1024)
        var pos=offset;var total=0L
        while(pos<size){
            require(size-pos>=lengthBytes){"Truncated NAL size"}
            var length=0L
            repeat(lengthBytes){length=(length shl 8) or u(data[pos++]).toLong()}
            require(length>0&&length<=size-pos){"Invalid NAL size"}
            total+=4+length;require(total<=12L*1024*1024){"NAL output too large"}
            visit(pos,length.toInt());pos+=length.toInt()
        }
        require(total>0)
        return total.toInt()
    }
    fun nalOutputSize(data:ByteArray,offset:Int,size:Int,lengthBytes:Int)=walk(data,offset,size,lengthBytes){_,_->}
    fun visitNal(data:ByteArray,offset:Int,size:Int,lengthBytes:Int,visit:(Int,Int)->Unit)=walk(data,offset,size,lengthBytes,visit)
    fun annexB(data:ByteArray,offset:Int,lengthBytes:Int):ByteArray{
        val size=nalOutputSize(data,offset,data.size,lengthBytes)
        val out=ByteArray(size)
        var at=0
        visitNal(data,offset,data.size,lengthBytes){pos,len->
            out[at+3]=1;at+=4
            data.copyInto(out,at,pos,pos+len);at+=len
        }
        return out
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
