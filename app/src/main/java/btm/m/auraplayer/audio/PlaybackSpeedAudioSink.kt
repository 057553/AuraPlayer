package btm.m.auraplayer.audio

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

@UnstableApi
internal class PlaybackSpeedAudioSink private constructor(
    private val output: Output,
    private val sink: DefaultAudioSink,
) : ForwardingAudioSink(sink) {
    private class Output(context: Context) {
        var requested = PlaybackParameters.DEFAULT
        var useSoftware = false
        private val provider = AudioTrackAudioOutputProvider.Builder(context)
            .setAudioTrackBufferSizeProvider(EffectsAudioBufferSizeProvider())
            .build()

        val sink: DefaultAudioSink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(true)
            .setEnableAudioOutputPlaybackParameters(true)
            .setAudioOutputProvider(object : AudioOutputProvider by provider {
                override fun getOutputConfig(config: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
                    val outputConfig = provider.getOutputConfig(config)
                    return if (useSoftware) outputConfig.buildUpon().setUsePlaybackParameters(false).build()
                    else outputConfig
                }
            })
            .setAudioProcessorChain(object : DefaultAudioSink.DefaultAudioProcessorChain() {
                // DefaultAudioSink clamps the request before passing it to the software chain.
                override fun applyPlaybackParameters(parameters: PlaybackParameters): PlaybackParameters =
                    super.applyPlaybackParameters(if (useSoftware) requested else parameters)
            })
            .build()
    }

    constructor(context: Context) : this(Output(context))
    private constructor(output: Output) : this(output, output.sink)

    private val pcmConverter = ToInt16PcmAudioProcessor()
    private var inputFormat: Format? = null
    private var bufferSize = 0
    private var channelMap: IntArray? = null
    private var pendingBuffer: ByteBuffer? = null

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        this.inputFormat = inputFormat
        bufferSize = specifiedBufferSize
        channelMap = outputChannels
        configureOutput(inputFormat)
    }

    private fun configureOutput(format: Format) {
        output.useSoftware = output.requested.speed !in .5f..2f
        val outputFormat = if (output.useSoftware && format.pcmEncoding != C.ENCODING_PCM_16BIT) {
            pcmConverter.configure(AudioProcessor.AudioFormat(format))
            pcmConverter.flush(AudioProcessor.StreamMetadata.DEFAULT)
            format.buildUpon().setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        } else {
            pcmConverter.reset()
            format
        }
        sink.configure(outputFormat, bufferSize, channelMap)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        output.requested = playbackParameters
        if (!output.useSoftware && playbackParameters.speed !in .5f..2f && inputFormat != null) return
        sink.setPlaybackParameters(playbackParameters)
    }

    override fun getPlaybackParameters(): PlaybackParameters = output.requested

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (pendingBuffer == null) {
            val format = checkNotNull(inputFormat)
            if (output.useSoftware != (output.requested.speed !in .5f..2f)) {
                configureOutput(format.buildUpon().setEncoderDelay(0).build())
                // The software chain reads the original request when the configuration takes effect.
                val parameters = if (output.useSoftware) PlaybackParameters.DEFAULT else output.requested
                sink.setPlaybackParameters(parameters)
            }
            pendingBuffer = if (pcmConverter.isActive) {
                pcmConverter.queueInput(buffer.duplicate().order(buffer.order()))
                pcmConverter.output
            } else buffer
        }
        if (!sink.handleBuffer(checkNotNull(pendingBuffer), presentationTimeUs, encodedAccessUnitCount)) return false
        pendingBuffer = null
        buffer.position(buffer.limit())
        return true
    }

    override fun flush() {
        pendingBuffer = null
        super.flush()
    }

    override fun reset() {
        pendingBuffer = null
        inputFormat = null
        pcmConverter.reset()
        super.reset()
    }
}
