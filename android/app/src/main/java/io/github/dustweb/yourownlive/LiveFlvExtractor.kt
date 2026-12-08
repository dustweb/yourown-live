package io.github.dustweb.yourownlive

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.AacUtil
import androidx.media3.extractor.AvcConfig
import androidx.media3.extractor.HevcConfig
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * Live-only, unseekable FLV extractor for legacy codec 12 and single-track
 * enhanced HEVC tags. Hardware decoding remains Media3/MediaCodec's job.
 * H.264/ordinary FLV uses Media3's normal extractor unless the user opts in.
 */
@OptIn(UnstableApi::class)
class LiveFlvExtractor:Extractor{
    private lateinit var output:ExtractorOutput
    private var video:TrackOutput?=null
    private var audio:TrackOutput?=null
    private var headerRead=false
    private var tracksDeclared=false
    private var audioFormat=false
    private var videoFormat=false
    private var videoHevc=false
    private var nalLength=4
    private var firstKey=false
    private var baseMs:Long?=null
    private val tag=ByteArray(11)
    private fun u(a:Byte)=a.toInt() and 255
    private fun uint24(a:ByteArray,o:Int)=(u(a[o]) shl 16) or (u(a[o+1]) shl 8) or u(a[o+2])
    private fun uint32(a:ByteArray,o:Int)=(u(a[o]).toLong() shl 24) or (u(a[o+1]).toLong() shl 16) or (u(a[o+2]).toLong() shl 8) or u(a[o+3]).toLong()
    override fun sniff(input:ExtractorInput):Boolean{
        val header=ByteArray(9)
        return try{input.peekFully(header,0,9,true)&&validHeader(header)}finally{input.resetPeekPosition()}
    }
    private fun validHeader(h:ByteArray)=h.size==9&&h[0]==70.toByte()&&h[1]==76.toByte()&&h[2]==86.toByte()&&u(h[3])==1&&u(h[4]) and 0xfa==0&&uint32(h,5) in 9L..65536L
    override fun init(output:ExtractorOutput){this.output=output}
    override fun seek(position:Long,timeUs:Long){headerRead=position!=0L;firstKey=false;baseMs=null}
    override fun release(){}
    override fun read(input:ExtractorInput,seekPosition:PositionHolder):Int{
        try{
            if(!headerRead){
                val h=ByteArray(9)
                if(!input.readFully(h,0,9,true))return Extractor.RESULT_END_OF_INPUT
                require(validHeader(h)){"Invalid FLV header"}
                if(!tracksDeclared){
                    if(u(h[4]) and 4!=0)audio=output.track(8,C.TRACK_TYPE_AUDIO)
                    if(u(h[4]) and 1!=0)video=output.track(9,C.TRACK_TYPE_VIDEO)
                    require(audio!=null||video!=null){"FLV has no declared tracks"}
                    output.endTracks();output.seekMap(SeekMap.Unseekable(C.TIME_UNSET));tracksDeclared=true
                }
                input.skipFully((uint32(h,5)-9).toInt())
                val prev=ByteArray(4);input.readFully(prev,0,4);require(uint32(prev,0)==0L)
                headerRead=true
                return Extractor.RESULT_CONTINUE
            }
            if(!input.readFully(tag,0,11,true))return Extractor.RESULT_END_OF_INPUT
            val size=uint24(tag,1)
            require(size<=8*1024*1024){"FLV tag too large"}
            require(u(tag[0]) and 0xe0==0&&uint24(tag,8)==0){"Unsupported encrypted/reserved FLV tag"}
            val type=u(tag[0]) and 31
            val ms=uint24(tag,4).toLong() or (u(tag[7]).toLong() shl 24)
            if(type==8||type==9){
                val data=ByteArray(size);input.readFully(data,0,size)
                if(data.isNotEmpty()){
                    if(baseMs==null)baseMs=ms
                    val timestamp=(ms-(baseMs?:ms))*1000L
                    if(type==8)audio?.let{readAudio(it,data,timestamp)}
                    else video?.let{readVideo(it,data,timestamp)}
                }
            }else input.skipFully(size)
            val prev=ByteArray(4);input.readFully(prev,0,4)
            require(uint32(prev,0)==size.toLong()+11){"Invalid FLV previous-tag size"}
            return Extractor.RESULT_CONTINUE
        }catch(e:IllegalArgumentException){throw ParserException.createForMalformedContainer(e.message?:"Invalid FLV",e)}
        catch(e:IndexOutOfBoundsException){throw ParserException.createForMalformedContainer("Truncated FLV tag",e)}
    }
    private fun readAudio(out:TrackOutput,data:ByteArray,time:Long){
        when(u(data[0]) ushr 4){
            10->{
                require(data.size>=2)
                when(u(data[1])){
                    0->{
                        val config=data.copyOfRange(2,data.size);require(config.size in 2..512)
                        val parsed=AacUtil.parseAudioSpecificConfig(config)
                        out.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setCodecs(parsed.codecs)
                            .setChannelCount(parsed.channelCount).setSampleRate(parsed.sampleRateHz).setInitializationData(listOf(config)).build())
                        audioFormat=true
                    }
                    1->if(audioFormat&&data.size>2)sample(out,data.copyOfRange(2,data.size),time,true)
                }
            }
            2->{
                if(!audioFormat){
                    val rates=intArrayOf(5512,11025,22050,44100)
                    out.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_MPEG)
                        .setSampleRate(rates[(u(data[0]) ushr 2) and 3]).setChannelCount(if(u(data[0]) and 1!=0)2 else 1).build())
                    audioFormat=true
                }
                if(data.size>1)sample(out,data.copyOfRange(1,data.size),time,true)
            }
            else->throw ParserException.createForUnsupportedContainerFeature("Enhanced FLV audio codec not supported")
        }
    }
    private fun readVideo(out:TrackOutput,data:ByteArray,time:Long){
        val h=FlvVideoPacket.parse(data)?:return
        if(h.type==0){
            val config=data.copyOfRange(h.offset,data.size)
            require(config.size in 7..262144)
            val format=Format.Builder()
            if(h.hevc){
                FlvVideoPacket.checkHevcConfig(config)
                val parsed=HevcConfig.parse(ParsableByteArray(config))
                nalLength=parsed.nalUnitLengthFieldLength
                format.setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs(parsed.codecs)
                    .setWidth(parsed.width).setHeight(parsed.height).setPixelWidthHeightRatio(parsed.pixelWidthHeightRatio)
                    .setInitializationData(parsed.initializationData)
            }else{
                val parsed=AvcConfig.parse(ParsableByteArray(config))
                nalLength=parsed.nalUnitLengthFieldLength
                format.setSampleMimeType(MimeTypes.VIDEO_H264).setCodecs(parsed.codecs)
                    .setWidth(parsed.width).setHeight(parsed.height).setPixelWidthHeightRatio(parsed.pixelWidthHeightRatio)
                    .setInitializationData(parsed.initializationData)
            }
            require(nalLength in 1..4)
            out.format(format.build());videoFormat=true;videoHevc=h.hevc;firstKey=false
        }else if(videoFormat&&h.hevc==videoHevc&&(firstKey||h.key)){
            val bytes=FlvVideoPacket.annexB(data,h.offset,nalLength)
            sample(out,bytes,time+h.compositionMs*1000L,h.key);firstKey=true
        }
    }
    private fun sample(out:TrackOutput,bytes:ByteArray,time:Long,key:Boolean){
        out.sampleData(ParsableByteArray(bytes),bytes.size)
        out.sampleMetadata(time,if(key)C.BUFFER_FLAG_KEY_FRAME else 0,bytes.size,0,null)
    }
}
@OptIn(UnstableApi::class)
object PlaybackSources{
    fun builder(context:android.content.Context,data:DataSource.Factory,stream:Stream):androidx.media3.exoplayer.ExoPlayer.Builder{
        val renderers=androidx.media3.exoplayer.DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        val load=androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(5000,20000,1000,2500).build()
        return androidx.media3.exoplayer.ExoPlayer.Builder(context,renderers).setMediaSourceFactory(factory(data,stream)).setLoadControl(load)
    }
    fun factory(data:DataSource.Factory,stream:Stream):DefaultMediaSourceFactory=
        if(stream.enhancedFlv&&!stream.hls)DefaultMediaSourceFactory(data,ExtractorsFactory{arrayOf<Extractor>(LiveFlvExtractor())})
        else DefaultMediaSourceFactory(data)
}
