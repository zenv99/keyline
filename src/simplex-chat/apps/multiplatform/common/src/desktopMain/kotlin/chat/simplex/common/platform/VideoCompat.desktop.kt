package chat.simplex.common.platform

import java.net.URI

actual suspend fun prepareVideoForSend(uri: URI): VideoPrep = VideoPrep.Use(uri)
