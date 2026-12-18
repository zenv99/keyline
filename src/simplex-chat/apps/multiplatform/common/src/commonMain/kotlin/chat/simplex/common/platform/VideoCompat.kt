package chat.simplex.common.platform

import java.net.URI

/**
 * KeyLine 2.2.10: videos are made playable on every phone before they are sent.
 * Android re-encodes to H.264 SDR (720p, 30 fps, about 1.6 Mbps, AAC 96k; 2.2.22) when the picked file is HEVC, HDR, large, high fps or over 2 Mbps.
 * Result is [VideoPrep.Use] (the file to send: the original when it is already fine or conversion failed) or [VideoPrep.Cancelled].
 */
sealed class VideoPrep {
  data class Use(val uri: URI): VideoPrep()
  object Cancelled: VideoPrep()
}

expect suspend fun prepareVideoForSend(uri: URI): VideoPrep
