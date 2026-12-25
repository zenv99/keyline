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

private var previewPlayer: MediaPlayer? = null
private var previewRingtone: android.media.Ringtone? = null
private var previewJob: Job? = null

private fun stopRingtonePreview() {
  previewPlaying = false
  previewJob?.cancel()
  previewJob = null
  try { previewPlayer?.stop() } catch (_: Exception) {}
  try { previewPlayer?.release() } catch (_: Exception) {}
  previewPlayer = null
  try { previewRingtone?.stop() } catch (_: Exception) {}
  previewRingtone = null
  SoundPlayer.stop()
}

private fun startRingtonePreview(
  scope: CoroutineScope,
  uri: String?,
  startMs: Int,
  durationMs: Int,
  onFinished: () -> Unit,
) {
  stopRingtonePreview()
  val clipMs = durationMs.coerceIn(500, KeylineRingtoneChoice.MAX_CLIP_MS).toLong()
  if (uri.isNullOrBlank()) {
    // 2.2.41: a missing or unreadable default ring must not crash the picker on Play.
    try {
      SoundPlayer.start(scope, sound = true)
    } catch (_: Exception) {
      runCatching { SoundPlayer.stop() }
      onFinished()
      return
    }
    previewPlaying = true
    previewJob = scope.launch {
      delay(clipMs.coerceAtMost(4_000L))
      stopRingtonePreview()
      onFinished()
    }
    return
  }
  val startedMedia = try {
    val player = MediaPlayer().apply {
      setAudioAttributes(
        AudioAttributes.Builder()
          .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
          .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
          .build()
      )
      setDataSource(androidAppContext, Uri.parse(uri))
      prepare()
      if (startMs > 0) seekTo(startMs)
      start()
    }
    previewPlayer = player
    true
  } catch (_: Exception) {
    false
  }
  if (!startedMedia) {
    try {
      val rt = RingtoneManager.getRingtone(androidAppContext, Uri.parse(uri))
      rt?.play()
      previewRingtone = rt
    } catch (_: Exception) {
      onFinished()
      return
    }
  }
  previewPlaying = true
  previewJob = scope.launch {
    delay(clipMs)
    stopRingtonePreview()
    onFinished()
  }
}

@Composable
actual fun KeylineRingtonePicker(contactId: Long?, close: () -> Unit) {
  val key = contactId?.toString() ?: KeylineRingtones.GLOBAL_KEY
  KeylineRingtones.revision
  var current by remember { mutableStateOf(KeylineRingtones.get(key)) }
  val systemTones = remember { systemRingtones() }
  var songs by remember { mutableStateOf<List<SongRow>>(emptyList()) }
  var permissionDenied by remember { mutableStateOf(false) }
  var trimUri by remember { mutableStateOf<SongRow?>(null) }
  var playingId by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()

  DisposableEffect(Unit) {
    onDispose { stopRingtonePreview() }
  }

  fun togglePreview(id: String, uri: String?, startMs: Int = 0, durationMs: Int = 5_000) {
    if (playingId == id) {
      stopRingtonePreview()
      playingId = null
    } else {
      playingId = id
      startRingtonePreview(scope, uri, startMs, durationMs) {
        previewPlaying = false
        if (playingId == id) playingId = null
      }
    }
  }

  val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
  val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) songs = loadSongs() else permissionDenied = true
  }

  if (trimUri != null) {
    KeylineRingtoneTrim(trimUri!!, current) { choice ->
      stopRingtonePreview()
      playingId = null
      current = choice
      KeylineRingtones.set(key, choice)
      trimUri = null
    }
    return
  }

  ColumnWithScrollBar {
    Spacer(Modifier.height(12.dp))
    AppBarTitle(if (contactId == null) "Default ringtone" else "Custom notification")
    SectionItem(
      title = "Default (KeyLine ring)",
      selected = current.uri == null,
      playing = playingId == "default",
      onPreview = { togglePreview("default", null, 0, 4_000) },
    ) {
      current = KeylineRingtoneChoice.DEFAULT
      KeylineRingtones.set(key, current)
    }
    Text("Phone ringtones", Modifier.padding(start = DEFAULT_PADDING, top = 16.dp, bottom = 8.dp), color = MaterialTheme.colors.secondary)
    systemTones.forEach { row ->
      SectionItem(
        title = row.title,
        selected = current.uri == row.uri,
        playing = playingId == row.uri,
        onPreview = { togglePreview(row.uri, row.uri, 0, row.durationMs.coerceAtMost(5_000)) },
      ) {
        stopRingtonePreview()
        playingId = null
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
      SectionItem(
        title = row.title,
        selected = current.uri == row.uri,
        playing = playingId == row.uri,
        onPreview = { togglePreview(row.uri, row.uri, 0, row.durationMs.coerceAtMost(5_000)) },
      ) {
        stopRingtonePreview()
        playingId = null
        trimUri = row
      }
    }
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = { stopRingtonePreview(); close() }, modifier = Modifier.padding(DEFAULT_PADDING)) { Text("Done") }
  }
}

@Composable
private fun SectionItem(
  title: String,
  selected: Boolean,
  playing: Boolean,
  onPreview: () -> Unit,
  onClick: () -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = DEFAULT_PADDING, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(title, Modifier.weight(1f))
    if (selected) Text("✓", color = MaterialTheme.colors.primary, modifier = Modifier.padding(end = 8.dp))
    TextButton(onClick = onPreview) {
      Text(if (playing) "Stop" else "Play")
    }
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
  var playing by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()

  DisposableEffect(row.uri) {
    onDispose { stopRingtonePreview() }
  }

  ColumnWithScrollBar(Modifier.padding(horizontal = DEFAULT_PADDING)) {
    Spacer(Modifier.height(12.dp))
    AppBarTitle("Trim ringtone", withPadding = false)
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
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      OutlinedButton(onClick = {
        if (playing) {
          stopRingtonePreview()
          playing = false
        } else {
          playing = true
          startRingtonePreview(scope, row.uri, start.toInt(), dur.toInt()) { playing = false }
        }
      }) { Text(if (playing) "Stop" else "Play") }
      Button(onClick = {
        stopRingtonePreview()
        playing = false
        onSave(KeylineRingtoneChoice(row.uri, start.toInt(), dur.toInt(), row.title))
      }) { Text("Save") }
    }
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


actual val keylineMessageSoundRevision: State<Int>
  get() = messageSoundRevHolder

private val messageSoundRevHolder = mutableStateOf(0)

actual fun keylineMessageSoundLabel(): String =
  runCatching { pc.android.sounds.KeylineSoundChoices.messageSound(androidAppContext).let { if (it.uri == null) "Default" else it.label } }.getOrDefault("Default")

/** For tests: true while a picker sample is playing. */
fun keylineSoundPreviewPlaying(): Boolean = previewPlaying

@Volatile private var previewPlaying = false

private fun notificationSounds(): List<SongRow> {
  val out = mutableListOf<SongRow>()
  try {
    val rm = RingtoneManager(androidAppContext)
    rm.setType(RingtoneManager.TYPE_NOTIFICATION)
    val c = rm.cursor
    while (c.moveToNext()) {
      val title = c.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue
      val uri = rm.getRingtoneUri(c.position)?.toString() ?: continue
      out.add(SongRow(uri, title, 5_000))
    }
  } catch (_: Exception) {}
  return out
}

@Composable
actual fun KeylineMessageSoundPicker(close: () -> Unit) {
  val ctx = androidAppContext
  var current by remember { mutableStateOf(runCatching { pc.android.sounds.KeylineSoundChoices.messageSound(ctx).uri }.getOrNull()) }
  val tones = remember { notificationSounds() }
  var playingId by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val phoneDefault = remember { runCatching { RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_NOTIFICATION)?.toString() }.getOrNull() }

  DisposableEffect(Unit) {
    onDispose { stopRingtonePreview(); previewPlaying = false }
  }

  fun toggle(id: String, uri: String?) {
    if (playingId == id) {
      stopRingtonePreview()
      previewPlaying = false
      playingId = null
    } else {
      playingId = id
      startRingtonePreview(scope, uri, 0, 4_000) {
        previewPlaying = false
        if (playingId == id) playingId = null
      }
    }
  }

  fun choose(uri: String?, label: String) {
    stopRingtonePreview()
    previewPlaying = false
    playingId = null
    runCatching { pc.android.sounds.KeylineSoundChoices.setMessageSound(ctx, pc.android.sounds.KeylineSoundChoice(uri, label = label)) }
    current = uri
    messageSoundRevHolder.value++
  }

  ColumnWithScrollBar {
    Spacer(Modifier.height(12.dp))
    AppBarTitle("Message sound")
    SectionItem(
      title = "Default",
      selected = current == null,
      playing = playingId == "default",
      onPreview = { toggle("default", phoneDefault) },
    ) { choose(null, "Default") }
    tones.forEach { row ->
      SectionItem(
        title = row.title,
        selected = current == row.uri,
        playing = playingId == row.uri,
        onPreview = { toggle(row.uri, row.uri) },
      ) { choose(row.uri, row.title) }
    }
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = { stopRingtonePreview(); previewPlaying = false; close() }, modifier = Modifier.padding(DEFAULT_PADDING)) { Text("Done") }
  }
}
