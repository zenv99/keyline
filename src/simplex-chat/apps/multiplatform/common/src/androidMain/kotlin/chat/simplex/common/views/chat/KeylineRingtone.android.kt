package chat.simplex.common.views.chat

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import chat.simplex.common.helpers.SoundPlayer
import chat.simplex.common.platform.ColumnWithScrollBar
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.views.helpers.AppBarTitle
import kotlinx.coroutines.*

private var customPlayer: MediaPlayer? = null
private var customJob: Job? = null
@Volatile private var customPlaying = false

actual fun keylineStartIncomingRing(scope: CoroutineScope, sound: Boolean, contactId: Long?) {
  keylineStopIncomingRing()
  val choice = KeylineRingtones.resolved(contactId)
  if (choice.uri.isNullOrBlank()) {
    SoundPlayer.start(scope, sound)
    return
  }
  if (!sound) {
    SoundPlayer.start(scope, sound = false)
    return
  }
  try {
    val player = MediaPlayer().apply {
      setAudioAttributes(
        AudioAttributes.Builder()
          .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
          .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
          .build()
      )
      setDataSource(androidAppContext, Uri.parse(choice.uri))
      prepare()
      seekTo(choice.startMs)
    }
    customPlayer = player
    customPlaying = true
    val vibrator = ContextCompat.getSystemService(androidAppContext, Vibrator::class.java)
    val effect = VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE)
    val clip = choice.durationMs.coerceIn(500, KeylineRingtoneChoice.MAX_CLIP_MS).toLong()
    customJob = scope.launch {
      while (customPlaying && isActive) {
        try {
          player.seekTo(choice.startMs)
          player.start()
        } catch (_: Exception) {}
        vibrator?.vibrate(effect)
        delay(clip)
        try { if (player.isPlaying) player.pause() } catch (_: Exception) {}
      }
    }
  } catch (_: Exception) {
    SoundPlayer.start(scope, sound)
  }
}

actual fun keylineStopIncomingRing() {
  customPlaying = false
  customJob?.cancel()
  customJob = null
  try { customPlayer?.stop() } catch (_: Exception) {}
  try { customPlayer?.release() } catch (_: Exception) {}
  customPlayer = null
  SoundPlayer.stop()
}

private data class SongRow(val uri: String, val title: String, val durationMs: Int)

@Composable
actual fun KeylineRingtonePicker(contactId: Long?, close: () -> Unit) {
  val key = contactId?.toString() ?: KeylineRingtones.GLOBAL_KEY
  KeylineRingtones.revision
  var current by remember { mutableStateOf(KeylineRingtones.get(key)) }
  val systemTones = remember { systemRingtones() }
  var songs by remember { mutableStateOf<List<SongRow>>(emptyList()) }
  var permissionDenied by remember { mutableStateOf(false) }
  var trimUri by remember { mutableStateOf<SongRow?>(null) }

  val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
  val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) songs = loadSongs() else permissionDenied = true
  }

  if (trimUri != null) {
    KeylineRingtoneTrim(trimUri!!, current) { choice ->
      current = choice
      KeylineRingtones.set(key, choice)
      trimUri = null
    }
    return
  }

  ColumnWithScrollBar {
    AppBarTitle(if (contactId == null) "Default ringtone" else "Custom notification")
    SectionItem("Default (KeyLine ring)", current.uri == null) {
      current = KeylineRingtoneChoice.DEFAULT
      KeylineRingtones.set(key, current)
    }
    Text("Phone ringtones", Modifier.padding(start = DEFAULT_PADDING, top = 16.dp, bottom = 8.dp), color = MaterialTheme.colors.secondary)
    systemTones.forEach { row ->
      SectionItem(row.title, current.uri == row.uri) {
        trimUri = row
      }
    }
    Text("Song on this phone", Modifier.padding(start = DEFAULT_PADDING, top = 16.dp, bottom = 8.dp), color = MaterialTheme.colors.secondary)
    TextButton(onClick = {
      val granted = ContextCompat.checkSelfPermission(androidAppContext, perm) == PackageManager.PERMISSION_GRANTED
      if (granted) songs = loadSongs() else permLauncher.launch(perm)
    }) { Text("Choose a song") }
    if (permissionDenied) {
      Text("Permission needed to list songs on this phone.", Modifier.padding(DEFAULT_PADDING), color = MaterialTheme.colors.error)
    }
    songs.forEach { row ->
      SectionItem(row.title, current.uri == row.uri) { trimUri = row }
    }
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = close, modifier = Modifier.padding(DEFAULT_PADDING)) { Text("Done") }
  }
}

@Composable
private fun SectionItem(title: String, selected: Boolean, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = DEFAULT_PADDING, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(title, Modifier.weight(1f))
    if (selected) Text("✓", color = MaterialTheme.colors.primary)
  }
}

@Composable
private fun KeylineRingtoneTrim(row: SongRow, previous: KeylineRingtoneChoice, onSave: (KeylineRingtoneChoice) -> Unit) {
  val maxStart = (row.durationMs - 500).coerceAtLeast(0)
  val initialStart = if (previous.uri == row.uri) previous.startMs.coerceIn(0, maxStart) else 0
  var start by remember { mutableStateOf(initialStart.toFloat()) }
  var dur by remember { mutableStateOf(
    (if (previous.uri == row.uri) previous.durationMs else KeylineRingtoneChoice.MAX_CLIP_MS)
      .coerceIn(500, KeylineRingtoneChoice.MAX_CLIP_MS.coerceAtMost((row.durationMs - initialStart).coerceAtLeast(500)))
      .toFloat()
  ) }
  Column(Modifier.fillMaxSize().padding(DEFAULT_PADDING)) {
    AppBarTitle("Trim ringtone")
    Text(row.title, style = MaterialTheme.typography.subtitle1)
    Spacer(Modifier.height(16.dp))
    Text("Start ${(start / 1000f).let { "%.1f".format(it) }}s")
    Slider(value = start, onValueChange = {
      start = it
      val remain = (row.durationMs - start.toInt()).coerceAtLeast(500)
      if (dur > remain) dur = remain.toFloat().coerceAtMost(KeylineRingtoneChoice.MAX_CLIP_MS.toFloat())
    }, valueRange = 0f..maxStart.toFloat().coerceAtLeast(1f))
    Text("Length ${(dur / 1000f).let { "%.1f".format(it) }}s (max 30s)")
    val remain = (row.durationMs - start.toInt()).coerceAtLeast(500)
    Slider(value = dur, onValueChange = { dur = it }, valueRange = 500f..remain.toFloat().coerceAtMost(KeylineRingtoneChoice.MAX_CLIP_MS.toFloat()).coerceAtLeast(500f))
    Spacer(Modifier.height(16.dp))
    Button(onClick = {
      onSave(KeylineRingtoneChoice(row.uri, start.toInt(), dur.toInt(), row.title))
    }) { Text("Save") }
  }
}

private fun systemRingtones(): List<SongRow> {
  val out = mutableListOf<SongRow>()
  try {
    val rm = RingtoneManager(androidAppContext)
    rm.setType(RingtoneManager.TYPE_RINGTONE)
    val c = rm.cursor
    while (c.moveToNext()) {
      val title = c.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue
      val uri = rm.getRingtoneUri(c.position)?.toString() ?: continue
      out.add(SongRow(uri, title, KeylineRingtoneChoice.MAX_CLIP_MS))
    }
  } catch (_: Exception) {}
  return out
}

private fun loadSongs(): List<SongRow> {
  val out = mutableListOf<SongRow>()
  try {
    val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.DURATION)
    androidAppContext.contentResolver.query(collection, projection, "${MediaStore.Audio.Media.IS_MUSIC}!=0", null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC")?.use { c ->
      val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
      val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
      val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
      while (c.moveToNext()) {
        val id = c.getLong(idCol)
        val title = c.getString(titleCol) ?: continue
        val dur = c.getLong(durCol).toInt().coerceAtLeast(500)
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
        out.add(SongRow(uri, title, dur))
      }
    }
  } catch (_: Exception) {}
  return out
}
