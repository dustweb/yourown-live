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
class LiveFlvExtractor(private val filterDouyuAac:Boolean=false):Extractor{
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
    private val fileHeader=ByteArray(9)
    private val previousTag=ByteArray(4)
    private val payload=ParsableByteArray(ByteArray(65536),0)
    private val startCode=ParsableByteArray(byteArrayOf(0,0,0,1))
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
    override fun release(){payload.reset(ByteArray(0),0)}
    override fun read(input:ExtractorInput,seekPosition:PositionHolder):Int{
        try{
            if(!headerRead){
                val h=fileHeader
                if(!input.readFully(h,0,9,true))return Extractor.RESULT_END_OF_INPUT
                require(validHeader(h)){"Invalid FLV header"}
                if(!tracksDeclared){
                    if(u(h[4]) and 4!=0)audio=output.track(8,C.TRACK_TYPE_AUDIO)
                    if(u(h[4]) and 1!=0)video=output.track(9,C.TRACK_TYPE_VIDEO)
                    require(audio!=null||video!=null){"FLV has no declared tracks"}
                    output.endTracks();output.seekMap(SeekMap.Unseekable(C.TIME_UNSET));tracksDeclared=true
                }
                input.skipFully((uint32(h,5)-9).toInt())
                input.readFully(previousTag,0,4);require(uint32(previousTag,0)==0L)
                headerRead=true
                return Extractor.RESULT_CONTINUE
            }
            if(!input.readFully(tag,0,11,true))return Extractor.RESULT_END_OF_INPUT
            val size=uint24(tag,1)
            require(size<=8*1024*1024){"FLV tag too large"}
            require(u(tag[0]) and 0xe0==0&&uint24(tag,8)==0){"Unsupported encrypted/reserved FLV tag"}
            val type=u(tag[0]) and 31
            val ms=uint24(tag,4).toLong() or (u(tag[7]).toLong() shl 24)
            val consume=(type==8&&audio!=null)||(type==9&&video!=null)
            if(consume){
                if(size>payload.capacity()){
                    val capacity=maxOf(size,payload.capacity()*2).coerceAtMost(8*1024*1024)
                    payload.reset(ByteArray(capacity),size)
                }else{payload.setPosition(0);payload.setLimit(size)}
                input.readFully(payload.data,0,size)
            }else input.skipFully(size)
            input.readFully(previousTag,0,4)
            require(uint32(previousTag,0)==size.toLong()+11){"Invalid FLV previous-tag size"}
            if(consume&&size>0){
                if(baseMs==null)baseMs=ms
                val timestamp=(ms-(baseMs?:ms))*1000L
                if(type==8)audio?.let{readAudio(it,payload.data,size,timestamp)}
                else video?.let{readVideo(it,payload.data,size,timestamp)}
            }
            return Extractor.RESULT_CONTINUE
        }catch(e:IllegalArgumentException){throw ParserException.createForMalformedContainer(e.message?:"Invalid FLV",e)}
        catch(e:IndexOutOfBoundsException){throw ParserException.createForMalformedContainer("Truncated FLV tag",e)}
    }
    private fun readAudio(out:TrackOutput,data:ByteArray,size:Int,time:Long){
        when(u(data[0]) ushr 4){
            10->{
                require(size>=2)
                when(u(data[1])){
                    0->{
                        val config=data.copyOfRange(2,size);require(config.size in 2..512)
                        val parsed=AacUtil.parseAudioSpecificConfig(config)
                        out.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setCodecs(parsed.codecs)
                            .setChannelCount(parsed.channelCount).setSampleRate(parsed.sampleRateHz).setInitializationData(listOf(config)).build())
                        audioFormat=true
                    }
                    1->if(audioFormat&&size>2&&(!filterDouyuAac||!DouyuAac.metadataOnly(data,2,size-2))){
                        samplePayload(out,2,size-2,time,true)
                    }
                }
            }
            2->{
                if(!audioFormat){
                    val rates=intArrayOf(5512,11025,22050,44100)
                    out.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_MPEG)
                        .setSampleRate(rates[(u(data[0]) ushr 2) and 3]).setChannelCount(if(u(data[0]) and 1!=0)2 else 1).build())
                    audioFormat=true
                }
                if(size>1)samplePayload(out,1,size-1,time,true)
            }
            else->throw ParserException.createForUnsupportedContainerFeature("Enhanced FLV audio codec not supported")
        }
    }
    private fun readVideo(out:TrackOutput,data:ByteArray,size:Int,time:Long){
        val h=FlvVideoPacket.parse(data,size)?:return
        if(h.type==0){
            val config=data.copyOfRange(h.offset,size)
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
            val total=FlvVideoPacket.nalOutputSize(data,h.offset,size,nalLength)
            FlvVideoPacket.visitNal(data,h.offset,size,nalLength){offset,length->
                startCode.setPosition(0);out.sampleData(startCode,4)
                payload.setPosition(offset);out.sampleData(payload,length)
            }
            out.sampleMetadata(time+h.compositionMs*1000L,if(h.key)C.BUFFER_FLAG_KEY_FRAME else 0,total,0,null)
            firstKey=true
        }
    }
    private fun samplePayload(out:TrackOutput,offset:Int,size:Int,time:Long,key:Boolean){
        payload.setPosition(offset);out.sampleData(payload,size)
        out.sampleMetadata(time,if(key)C.BUFFER_FLAG_KEY_FRAME else 0,size,0,null)
    }
}
@OptIn(UnstableApi::class)
object PlaybackSources{
    enum class Mode(val targetMiB:Int,val minMs:Int,val maxMs:Int){
        SINGLE(48,5000,20000),DUAL(24,4000,14000),AUDIO(12,5000,18000)
    }
    fun builder(context:android.content.Context,data:DataSource.Factory,stream:Stream,mode:Mode=Mode.SINGLE,profile:BufferProfile=BufferProfile.BALANCED,decoderMode:DecoderMode=DecoderMode.DEFAULT,delayMs:Int=0):androidx.media3.exoplayer.ExoPlayer.Builder{
        val renderers=androidx.media3.exoplayer.DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        if(decoderMode==DecoderMode.SOFTWARE_FIRST){
            // Keep the full compatible decoder list, including hardware fallback.
            renderers.setMediaCodecSelector(androidx.media3.exoplayer.mediacodec.MediaCodecSelector{mime,secure,tunnel->
                val available=androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime,secure,tunnel)
                if(mime.startsWith("video/"))PlaybackPolicy.decoderOrder(available,decoderMode){it.softwareOnly}else available
            })
        }
        val min=if(mode==Mode.SINGLE)profile.minMs else mode.minMs
        val max=if(mode==Mode.SINGLE)profile.maxMs else mode.maxMs
        val start=if(mode==Mode.SINGLE)profile.startMs else 1000
        val rebuffer=if(mode==Mode.SINGLE)profile.rebufferMs else 2500
        // For an unseekable FLV, retain compressed samples before starting.
        // Keep the byte ceiling so high bitrate streams can start early.
        val extra=if(mode==Mode.SINGLE&&!stream.hls)delayMs.coerceIn(0,30000) else 0
        val load=androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(min+extra,max+extra,start+extra,rebuffer)
            .setTargetBufferBytes(mode.targetMiB*1024*1024)
            .setPrioritizeTimeOverSizeThresholds(false).build()
        return androidx.media3.exoplayer.ExoPlayer.Builder(context,renderers).setMediaSourceFactory(factory(data,stream)).setLoadControl(load)
    }
    fun factory(data:DataSource.Factory,stream:Stream):DefaultMediaSourceFactory=
        if((stream.enhancedFlv||stream.douyuFlv)&&!stream.hls)
            DefaultMediaSourceFactory(data,ExtractorsFactory{arrayOf<Extractor>(LiveFlvExtractor(stream.douyuFlv))})
        else DefaultMediaSourceFactory(data)
    fun item(stream:Stream,profile:BufferProfile=BufferProfile.BALANCED,replay:Boolean=false,direct:Boolean=false,delayMs:Int=0):androidx.media3.common.MediaItem{
        return androidx.media3.common.MediaItem.Builder().setUri(stream.url).apply{
            if(stream.hls)setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
            // HLS chooses a position in its sliding window. Do not add the
            // FLV startup hold again or let live speed control erase the offset.
            if(stream.hls&&!replay&&!direct&&delayMs>0){
                setLiveConfiguration(androidx.media3.common.MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(3000L+delayMs.coerceAtMost(30000))
                    .setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
            }else PlaybackPolicy.targetLiveOffsetMs(profile,stream.hls,replay,direct)?.let{target->
                setLiveConfiguration(androidx.media3.common.MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(target).setMinPlaybackSpeed(0.98f).setMaxPlaybackSpeed(1.05f).build())
            }
        }.build()
    }
    fun source(stream:Stream,profile:BufferProfile=BufferProfile.BALANCED,replay:Boolean=false,direct:Boolean=false,delayMs:Int=0):androidx.media3.exoplayer.source.MediaSource{
        val data=androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(LiveResolver.client)
            .setDefaultRequestProperties(stream.headers)
        return factory(data,stream).createMediaSource(item(stream,profile,replay,direct,delayMs))
    }
}
