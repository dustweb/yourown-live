package io.github.dustweb.yourownlive

/** Douyu FLV can interleave non-audio AAC blocks. Do not submit these as
 * samples to the decoder. Only skip an entire, well-formed FIL/DSE ... END
 * block. Unknown, truncated and mixed payloads pass through unchanged.
 * See Gyf0402/yourown-live v0.1.24, douyu-flv-sanitizer.ts (MIT). */
internal object DouyuAac{
    fun metadataOnly(data:ByteArray,offset:Int,size:Int):Boolean{
        if(offset<0||size !in 1..65536||offset>data.size-size)return false
        val first=(data[offset].toInt() and 255) ushr 5
        if(first!=6&&first!=4)return false
        var pos=0
        val end=size*8
        fun bits(n:Int):Int{
            if(pos+n>end)return -1
            var result=0
            repeat(n){
                result=(result shl 1) or ((data[offset+pos/8].toInt() ushr (7-pos%8)) and 1)
                pos++
            }
            return result
        }
        while(pos<end){
            when(bits(3)){
                7->return (pos+7)/8==size
                6->{
                    var count=bits(4)
                    if(count<0)return false
                    if(count==15){
                        val extra=bits(8)
                        if(extra<0)return false
                        count=14+extra
                    }
                    pos+=count*8
                }
                4->{
                    if(bits(4)<0)return false
                    val align=bits(1)
                    var count=bits(8)
                    if(count<0)return false
                    if(count==255){
                        val extra=bits(8)
                        if(extra<0)return false
                        count+=extra
                    }
                    if(align==1)pos=((pos+7)/8)*8
                    pos+=count*8
                }
                else->return false
            }
        }
        return false
    }
}
