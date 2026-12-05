package chat.simplex.common.platform

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import chat.simplex.common.model.CryptoFile
import chat.simplex.common.views.helpers.*
import chat.simplex.res.*
import SectionItemView
import dev.icerock.moko.resources.compose.stringResource
import java.io.File
import java.net.URI

/** Shown when the player cannot decode a received video. Open it in another app or share it out; nothing is deleted. */
fun showVideoCantPlayAlert(uri: URI) {
  val name = uri.path?.let { File(it).name }
  AlertManager.shared.showAlertDialogButtonsColumn(
    title = "Can't play this video",
    text = "This phone can't decode it.",
  ) {
    Column {
      if (name != null) {
        SectionItemView({
          AlertManager.shared.hideAlert()
          openFile(CryptoFile.plain(name))
        }) { Text("Open with", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary) }
        SectionItemView({
          AlertManager.shared.hideAlert()
          shareFile("", CryptoFile.plain(name))
        }) { Text("Share", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary) }
      }
      SectionItemView({ AlertManager.shared.hideAlert() }) {
        Text(stringResource(MR.strings.ok), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary)
      }
    }
  }
}
