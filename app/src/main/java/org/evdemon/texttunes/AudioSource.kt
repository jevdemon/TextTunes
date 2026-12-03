package org.evdemon.texttunes

import android.net.Uri
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.source.dash.DashMediaSource
import com.google.android.exoplayer2.source.dash.DefaultDashChunkSource
import com.google.android.exoplayer2.source.dash.manifest.DashManifestParser
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * Turns a YouTube URL into an audio-only ExoPlayer source. No video stream is ever requested.
 * Follows NewPipe's PlaybackResolver: progressive audio is wrapped in a generated DASH
 * manifest; if that fails it falls back to plain progressive playback.
 */
object AudioSource {

    private val dashDataSource = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(true)
        .setRnParameterEnabled(true)

    private val progressiveDataSource = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(false)
        .setRnParameterEnabled(true)

    /** Blocking network call: run off the main thread. */
    fun build(url: String): MediaSource {
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val stream = pickAudio(info.audioStreams)
            ?: throw IOException("No audio stream available")
        if (stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) {
            throw IOException("Unsupported stream type: ${stream.deliveryMethod}")
        }

        val item = MediaItem.Builder().setUri(Uri.parse(stream.content)).build()
        val itag = stream.itagItem
        if (itag != null) {
            try {
                val manifestText = YoutubeProgressiveDashManifestCreator
                    .fromProgressiveStreamingUrl(stream.content, itag, info.duration)
                val manifest = DashManifestParser().parse(
                    Uri.parse(stream.manifestUrl ?: ""),
                    ByteArrayInputStream(manifestText.toByteArray(Charsets.UTF_8))
                )
                return DashMediaSource.Factory(
                    DefaultDashChunkSource.Factory(dashDataSource), dashDataSource
                ).createMediaSource(manifest, item)
            } catch (e: Exception) {
                // fall through to progressive
            }
        }
        return ProgressiveMediaSource.Factory(progressiveDataSource).createMediaSource(item)
    }

    /**
     * Original-language track only; prefer M4A/AAC (safest decoder on an old phone),
     * highest bitrate within the chosen format.
     */
    private fun pickAudio(streams: List<AudioStream>): AudioStream? {
        val usable = streams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                (it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL)
        }.ifEmpty { streams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP } }

        val m4a = usable.filter { it.format == MediaFormat.M4A }
        val pool = m4a.ifEmpty { usable }
        return pool.maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }
    }
}
