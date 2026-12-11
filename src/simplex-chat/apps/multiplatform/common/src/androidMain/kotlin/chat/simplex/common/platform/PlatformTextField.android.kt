package chat.simplex.common.platform

import chat.simplex.common.PcBranding
import chat.simplex.common.keylineChatOpenSettled
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.InputType
import android.util.Log
import android.view.*
import android.view.inputmethod.*
import android.widget.EditText
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.children
import androidx.core.view.ViewCompat
import androidx.core.view.ContentInfoCompat
import chat.simplex.common.views.chat.keylineSplitPastedImages
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.widget.doOnTextChanged
import chat.simplex.common.R
import chat.simplex.common.helpers.toURI
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.model.ChatModel
import chat.simplex.common.ui.theme.CurrentColors
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.*
import chat.simplex.res.*
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import java.lang.reflect.Field
import java.net.URI

@Composable
actual fun PlatformTextField(
  composeState: MutableState<ComposeState>,
  sendMsgEnabled: Boolean,
  disabledText: String?,
  sendMsgButtonDisabled: Boolean,
  textStyle: MutableState<TextStyle>,
  showDeleteTextButton: MutableState<Boolean>,
  placeholder: String,
  showVoiceButton: Boolean,
  onMessageChange: (ComposeMessage) -> Unit,
  onUpArrow: () -> Unit,
  onFilesPasted: (List<URI>) -> Unit,
  focusRequester: FocusRequester?,
  onDone: () -> Unit,
) {
  val cs = composeState.value
  val textColor = MaterialTheme.colors.onBackground
  val hintColor = MaterialTheme.colors.secondary
  val padding = PaddingValues(0.dp, 7.dp, 50.dp, 0.dp)
  val paddingStart = 0
  val paddingTop = with(LocalDensity.current) { 7.dp.roundToPx() }
  val paddingEnd = with(LocalDensity.current) { 50.dp.roundToPx() }
  val paddingBottom = with(LocalDensity.current) { 7.dp.roundToPx() }
  var showKeyboard by remember { mutableStateOf(false) }
  var freeFocus by remember { mutableStateOf(false) }
  LaunchedEffect(cs.contextItem) {
    if (cs.contextItem is ComposeContextItem.QuotedItem) {
      delay(100)
      showKeyboard = true
    } else if (cs.contextItem is ComposeContextItem.EditingItem) {
      // Keyboard will not show up if we try to show it too fast
      delay(300)
      showKeyboard = true
    }
  }
  LaunchedEffect(sendMsgEnabled) {
    if (!sendMsgEnabled) {
      freeFocus = true
    }
  }
  // Keyline 1.0.2: open a chat with the keyboard up, WhatsApp style. Upstream never focused the field on open, and the
  // check below dropped focus whenever ANY start modal was open - in Keyline the New chat / Scan / connect sheets are
  // start modals that are still open when the new chat appears, so the field lost focus the moment it opened.
  val modalsAtOpen = remember { ModalManager.start.modalCount.value }
  LaunchedEffect(Unit) {
    if (PcBranding.KEYLINE && sendMsgEnabled && cs.preview !is ComposePreview.VoicePreview) {
      // 1.0.3-test: raise the keyboard only after the chat-open transition has finished, not after a fixed 350 ms
      val openedChatId = ChatModel.chatId.value
      snapshotFlow { keylineChatOpenSettled.value }.first { it == openedChatId }
      showKeyboard = true
    }
  }
  LaunchedEffect(Unit) {
    snapshotFlow { ModalManager.start.modalCount.value }
      .filter { if (PcBranding.KEYLINE) it > modalsAtOpen else it > 0 }
      .collect {
        freeFocus = true
      }
  }

  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  // The EditText is made once, so its editor-action listener must read the current values. Read
  // directly, it kept those of the first frame: the box was empty then, sending was disabled, and
  // the keyboard's Send never sent (reported 28 Nov 2026).
  val sendEnabledNow by rememberUpdatedState(sendMsgEnabled)
  val sendDisabledNow by rememberUpdatedState(sendMsgButtonDisabled)
  val sendNow by rememberUpdatedState(onDone)
  AndroidView(modifier = Modifier, factory = { context ->
    val editText = @SuppressLint("AppCompatCustomView") object: EditText(context) {
      override fun setOnReceiveContentListener(
        mimeTypes: Array<out String>?,
        listener: OnReceiveContentListener?
      ) {
        super.setOnReceiveContentListener(mimeTypes, listener)
      }

      override fun onCreateInputConnection(editorInfo: EditorInfo): InputConnection {
        val connection = super.onCreateInputConnection(editorInfo)
        EditorInfoCompat.setContentMimeTypes(editorInfo, arrayOf("image/*"))
        val onCommit = InputConnectionCompat.OnCommitContentListener { inputContentInfo, _, _ ->
          try {
            inputContentInfo.requestPermission()
          } catch (e: Exception) {
            return@OnCommitContentListener false
          }
          ChatModel.sharedContent.value = SharedContent.Media("", listOf(inputContentInfo.contentUri.toURI()))
          true
        }
        return InputConnectionCompat.createWrapper(connection, editorInfo, onCommit)
      }

      // KeyLine 2.2.12: Android 12+ sends a paste to the receive-content listener itself; below 12 a plain EditText
      // does not, so a pasted image is handed over here (developer.android.com/develop/ui/views/receive-rich-content).
      override fun onTextContextMenuItem(id: Int): Boolean {
        if (Build.VERSION.SDK_INT < 31 && (id == android.R.id.paste || id == android.R.id.pasteAsPlainText)) {
          val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
          if (clip != null && clip.description.hasMimeType("image/*")) {
            ViewCompat.performReceiveContent(this, ContentInfoCompat.Builder(clip, ContentInfoCompat.SOURCE_CLIPBOARD).build())
            return true
          }
        }
        return super.onTextContextMenuItem(id)
      }

      override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        val start = minOf(text.length, minOf(selStart, selEnd))
        val end = minOf(text.length, maxOf(selStart, selEnd))
        onMessageChange(ComposeMessage(text.toString(), TextRange(start, end)))
        super.onSelectionChanged(start, end)
      }
    }
    editText.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    // KeyLine 2.2.12: a pasted or dropped image is attached like a picked photo (same path as a keyboard image above).
    ViewCompat.setOnReceiveContentListener(editText, arrayOf("image/*")) { _, payload ->
      val (images, rest) = keylineSplitPastedImages(payload)
      if (images.isNotEmpty()) ChatModel.sharedContent.value = SharedContent.Media("", images.map { it.toURI() })
      rest
    }
    editText.maxLines = 16
    editText.inputType = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or editText.inputType
    editText.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
    editText.setOnEditorActionListener { _, actionId, _ ->
      if (actionId == EditorInfo.IME_ACTION_SEND) {
        if (sendEnabledNow && !sendDisabledNow && editText.text.isNotBlank()) sendNow()
        true
      } else false
    }
    editText.setTextColor(textColor.toArgb())
    editText.textSize = textStyle.value.fontSize.value * appPrefs.fontScale.get()
    editText.background = ColorDrawable(Color.Transparent.toArgb())
    editText.textDirection = if (isRtl) EditText.TEXT_DIRECTION_LOCALE else EditText.TEXT_DIRECTION_ANY_RTL
    editText.setPaddingRelative(paddingStart, paddingTop, paddingEnd, paddingBottom)
    editText.setText(cs.message.text)
    editText.setSelection(cs.message.selection.start, cs.message.selection.end)
    editText.hint = placeholder
    editText.setHintTextColor(hintColor.toArgb())
    if (Build.VERSION.SDK_INT >= 29) {
      editText.textCursorDrawable?.let { DrawableCompat.setTint(it, CurrentColors.value.colors.secondary.toArgb()) }
    } else {
      try {
        val f: Field = TextView::class.java.getDeclaredField("mCursorDrawableRes")
        f.isAccessible = true
        f.set(editText, R.drawable.edit_text_cursor)
      } catch (e: Exception) {
        Log.e(TAG, e.stackTraceToString())
      }
    }
    editText.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
      // shows keyboard when user had search field on ChatView focused before clicking on this text field
      // it still produce weird animation of closing/opening keyboard but the solution is to replace this Android EditText with Compose BasicTextField
      if (hasFocus) {
        showKeyboard = true
      }
    }
    editText.doOnTextChanged { text, _, _, _ ->
      if (!composeState.value.inProgress) {
        onMessageChange(ComposeMessage(text.toString(), TextRange(minOf(editText.selectionStart, editText.selectionEnd), maxOf(editText.selectionStart, editText.selectionEnd))))
      } else if (text.toString() != composeState.value.message.text) {
        editText.setText(composeState.value.message.text)
        editText.setSelection(composeState.value.message.selection.start, composeState.value.message.selection.end)
      }
    }
    editText.doAfterTextChanged { text -> if (composeState.value.preview is ComposePreview.VoicePreview && text.toString() != "") editText.setText("") }
    val workaround = WorkaroundFocusSearchLayout(context)
    workaround.addView(editText)
    workaround.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    workaround
  }) {
    val it = it.children.first() as EditText
    it.setTextColor(textColor.toArgb())
    it.setHintTextColor(hintColor.toArgb())
    it.hint = placeholder
    it.textSize = textStyle.value.fontSize.value * appPrefs.fontScale.get()
    // 2.2.12: keep the message box focusable while recording or previewing a voice message, so the keyboard stays open
    it.isFocusable = true
    it.isFocusableInTouchMode = it.isFocusable
    if (cs.message.text != it.text.toString() || cs.message.selection.start != it.selectionStart || cs.message.selection.end != it.selectionEnd) {
      it.setText(cs.message.text)
      it.setSelection(cs.message.selection.start, cs.message.selection.end)
    }
    if (showKeyboard) {
      it.requestFocus()
      val imm: InputMethodManager = androidAppContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
      imm.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT)
      showKeyboard = false
    }
    if (freeFocus) {
      it.clearFocus()
      hideKeyboard(it)
      freeFocus = false
    }
    showDeleteTextButton.value = it.lineCount >= 4 && !cs.inProgress
  }
  if (composeState.value.preview is ComposePreview.VoicePreview) {
    ComposeOverlay(generalGetString(MR.strings.voice_message_send_text), textStyle, padding)
  } else if (disabledText != null) {
    ComposeOverlay(disabledText, textStyle, padding)
  }
}

@Composable
private fun ComposeOverlay(text: String, textStyle: MutableState<TextStyle>, padding: PaddingValues) {
  Text(
    text,
    Modifier.padding(padding),
    color = MaterialTheme.colors.secondary,
    style = textStyle.value.copy(fontStyle = FontStyle.Italic)
  )
}
