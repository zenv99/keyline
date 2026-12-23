package chat.simplex.app

import chat.simplex.app.Keyline2237WaJoinTest.Mp4Reader
import chat.simplex.common.platform.RecorderInterface
import chat.simplex.common.platform.VoiceRecordingLevels
import chat.simplex.common.views.chat.*
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Real audio end to end on the computer: a voice message made of 2, 3 and 5 recorded parts goes through the real VoiceCaptureSession,
 * the real SampleJoiner and the real Mp4AacWriter. The recorder is a stand-in that "records" prepared AAC files (16 kHz mono 24 kbps,
 * the app's settings); everything after it is the production code. The joined file is then decoded end to end with ffmpeg and compared
 * with the parts and with the same parts joined by ffmpeg itself (these checks are skipped only where ffmpeg is not installed). Not covered here,
 * because it cannot run on a computer: Android's MediaRecorder output and MediaExtractor reading it.
 */
class Keyline2237WaClipsTest {
  private lateinit var dir: File
  private lateinit var refs: File        // reference copies of the prepared parts and ffmpeg's messages: outside the folder the app writes to
  private val ffmpeg: Boolean = run { runCatching { ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start().also { it.inputStream.readBytes(); it.waitFor() }.exitValue() == 0 }.getOrDefault(false) }

  @Before fun setUp() {
    refs = Files.createTempDirectory("kl2237-refs").toFile()
    dir = Files.createTempDirectory("kl2237-clips").toFile()
    VoiceRecordingLevels.levels.value = emptyList(); RecorderInterface.stopRecording = null; VoiceCapture.active.value = null
  }
  @After fun tearDown() { RecorderInterface.stopRecording = null; VoiceCapture.active.value = null; dir.deleteRecursively(); refs.deleteRecursively() }

  private fun fixture(name: String) = Keyline2237WaClipsTest::class.java.getResourceAsStream("/kl2237/$name")!!.readBytes()
  private fun files() = dir.listFiles()!!.map { it.name }.sorted()
  private fun frames(f: File) = Mp4Reader(f.readBytes()).frameCount

  /** A recorder that "records" the next prepared file: the file appears when it starts, the length is reported when it stops. */
  inner class FileRec(private val clip: String, private val ms: Int) : RecorderInterface {
    var cb: ((Int?, Boolean) -> Unit)? = null
    override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
      cb = onProgressUpdate
      val f = File.createTempFile("voice_", ".m4a_part.tmp", dir); f.writeBytes(if (clip == "junk") ByteArray(400) { 7 } else fixture(clip))
      VoiceRecordingLevels.filePath.value = f.absolutePath
      VoiceRecordingLevels.levels.value = priorLevels + List(ms / 100) { 0.4f }
      return f.absolutePath
    }
    override fun stop(): Int { RecorderInterface.stopRecording = null; cb?.invoke(ms, true); return ms }
  }

  private fun realJoiner() = SampleJoiner(open = { Mp4Reader(File(it).readBytes()) }, newWriter = { Mp4AacWriter(it) })

  private fun session(vararg parts: Pair<String, Int>, joiner: AudioJoiner? = realJoiner(), durationOf: (String) -> Int? = { frames(File(it)) * 1024 * 1000 / 16000 }): VoiceCaptureSession {
    val q = ArrayDeque(parts.toList())
    return VoiceCaptureSession(
      newRecorder = { q.removeFirst().let { (c, ms) -> FileRec(c, ms) } },
      joiner = joiner,
      newPath = { File.createTempFile("voice_", ".m4a_joined.tmp", dir).absolutePath },
      durationOf = durationOf,
      fileSize = { File(it).length() },
      deleteFile = { File(it).delete() }
    )
  }

  private val events = object : VoiceCaptureListener {
    val ended = ArrayList<Pair<VoiceDraft?, VoiceEnd>>()
    override fun progress(path: String, ms: Int) {}
    override fun ended(draft: VoiceDraft?, reason: VoiceEnd) { ended.add(draft to reason) }
  }

  // ---- ffmpeg helpers ----
  private fun run(vararg cmd: String): ByteArray {
    val p = ProcessBuilder(*cmd).redirectError(ProcessBuilder.Redirect.to(File(refs, "stderr.log"))).start()
    val out = p.inputStream.readBytes()
    assertTrue("timed out: ${cmd.toList()}", p.waitFor(60, TimeUnit.SECONDS))
    assertEquals("${cmd.toList()} failed: ${File(refs, "stderr.log").readText()}", 0, p.exitValue())
    assertEquals("decoder reported problems", "", File(refs, "stderr.log").readText().trim())
    return out
  }
  private fun pcm(f: File, vararg extra: String): ShortArray {
    val raw = run("ffmpeg", "-v", "error", *extra, "-i", f.absolutePath, "-f", "s16le", "-ac", "1", "-ar", "16000", "-")
    return ShortArray(raw.size / 2) { ((raw[2 * it + 1].toInt() shl 8) or (raw[2 * it].toInt() and 0xff)).toShort() }
  }
  /** Decode a recorded part with its edit list ignored, so every frame counts (the joined file has none). */
  private fun pcmAllFrames(f: File) = pcm(f, "-ignore_editlist", "1")
  private fun probe(f: File, entries: String): String = String(run("ffprobe", "-v", "error", "-select_streams", "a:0", "-count_packets", "-show_entries", entries, "-of", "default=nw=1", f.absolutePath)).trim()

  /** (size, checksum) of every packet, in order. */
  private fun packets(f: File, vararg extra: String): List<String> =
    String(run("ffmpeg", "-v", "error", *extra, "-i", f.absolutePath, "-c", "copy", "-f", "framecrc", "-")).lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> l.split(",").map { it.trim() }.let { it[4] + "/" + it[5] } }

  private fun writePart(name: String): File = File(refs, name).also { it.writeBytes(fixture(name)) }

  /** Records [parts] through the real session with a Pause between each, finishes, and returns the joined file. */
  private fun makeClip(vararg parts: Pair<String, Int>): Pair<File, VoiceDraft> {
    val s = session(*parts); s.start(events)
    for (i in 1 until parts.size) { assertNotNull("pause $i gives a playable draft", s.pause()); assertTrue(s.resume().isNotEmpty()) }
    val d = s.finish()!!
    return File(d.path) to d
  }

  @Test fun two_parts_join_into_one_ordinary_playable_file_that_has_every_frame() {
    val (f, d) = makeClip("seg-a.m4a" to 1500, "seg-b.m4a" to 1000)
    assertEquals("only the joined file is left", listOf(f.name), files())
    val r = Mp4Reader(f.readBytes()); val r2 = Mp4Reader(f.readBytes())
    assertEquals(25 + 17, r.frameCount)
    assertEquals("the length the message carries is the file's real length", (25 + 17) * 1024 * 1000 / 16000, d.ms)
    // ordinary single-track MPEG-4 audio: moov before mdat, M4A brand, AAC 16 kHz mono
    val head = f.readBytes().copyOf(64).toString(Charsets.ISO_8859_1)
    assertTrue(head.substring(4, 12) == "ftypM4A ")
    assertTrue(f.readBytes().toString(Charsets.ISO_8859_1).let { it.indexOf("moov") < it.indexOf("mdat") })
    assertEquals(16000, r.sampleRate); assertEquals(1, r.channels)
    assertArrayEquals(Mp4Reader(fixture("seg-a.m4a")).config, r.config)
    // every frame is byte for byte a recorded frame, in order, on a clock that never jumps
    val inputs = listOf("seg-a.m4a", "seg-b.m4a").flatMap { n -> Mp4Reader(fixture(n)).let { m -> generateSequence { m.next() }.toList() } }
    val out = generateSequence { r2.next() }.toList()
    assertEquals(inputs.size, out.size)
    inputs.indices.forEach { assertArrayEquals("frame $it", inputs[it].data, out[it].data) }
    out.zipWithNext().forEach { (x, y) -> assertEquals(64_000L, y.timeUs - x.timeUs) }
  }

  @Test fun ffmpeg_decodes_the_joined_file_end_to_end_and_it_matches_the_parts() {
    assumeTrue("ffmpeg not installed", ffmpeg)
    val a = writePart("seg-a.m4a"); val b = writePart("seg-b.m4a"); val c = writePart("seg-c.m4a")
    val (f, d) = makeClip("seg-a.m4a" to 1500, "seg-b.m4a" to 1000, "seg-c.m4a" to 250)
    val total = frames(a) + frames(b) + frames(c)
    assertEquals(total, frames(f))
    // one audio stream, AAC, every packet counted
    val info = probe(f, "stream=codec_name,sample_rate,channels,nb_read_packets,duration")
    assertTrue(info, "codec_name=aac" in info && "sample_rate=16000" in info && "channels=1" in info && "nb_read_packets=$total" in info)
    val seconds = Regex("duration=([0-9.]+)").find(info)!!.groupValues[1].toDouble()
    assertEquals("decoded length is the sum of the parts", total * 1024 / 16000.0, seconds, 0.001)
    assertEquals("the length sent with the message is within a frame of the real one", seconds * 1000, d.ms.toDouble(), 64.0)
    // full decode: same number of samples as the parts decoded one by one, and the same audio outside the 1024 samples at each join
    val joined = pcm(f)
    val pa = pcmAllFrames(a); val pb = pcmAllFrames(b); val pc = pcmAllFrames(c)
    assertEquals(pa.size + pb.size + pc.size, joined.size)
    // every packet of the joined file is the packet of a part, same size and checksum, in order (ffmpeg's own per-packet CRC)
    assertEquals(listOf(a, b, c).flatMap { packets(it, "-ignore_editlist", "1") }, packets(f))
    // the same parts joined by ffmpeg itself (stream copy, no re-encoding) decode to exactly the same audio, sample for sample
    val list = File(refs, "list.txt"); list.writeText(listOf(a, b, c).joinToString("\n") { "file '${it.absolutePath}'" })
    val ref = File(refs, "ffmpeg-concat.m4a")
    run("ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", list.absolutePath, "-c", "copy", ref.absolutePath)
    assertArrayEquals("same audio as ffmpeg's own join", pcmAllFrames(ref), joined)
    assertTrue("not silent", joined.any { Math.abs(it.toInt()) > 1000 })
  }

  @Test fun seeking_in_the_joined_file_lands_on_the_right_audio_inside_and_across_the_join() {
    assumeTrue("ffmpeg not installed", ffmpeg)
    writePart("seg-a.m4a"); writePart("seg-b.m4a")
    val (f, _) = makeClip("seg-a.m4a" to 1500, "seg-b.m4a" to 1000)
    val full = pcm(f)
    for (startSec in listOf(0.5, 1.5, 1.7, 2.2)) {      // before the join (1.6 s), just before it, after it, near the end
      val part = pcm(f, "-ss", startSec.toString(), "-t", "0.3")
      val from = (startSec * 16000).toInt()
      assertEquals("0.3 s after seeking to $startSec s", 4800, part.size)
      // a decoder that starts cold needs a frame or two to settle; after that it agrees with the full decode to within 0.15% of full scale
      for (i in 1024 until part.size) assertTrue("seek to $startSec s, sample $i: ${full[from + i]} vs ${part[i]}", Math.abs(full[from + i] - part[i]) <= 40)
    }
  }

  @Test fun several_pauses_in_one_clip_lose_no_audio() {
    assumeTrue("ffmpeg not installed", ffmpeg)
    val names = listOf("seg-a.m4a", "seg-c.m4a", "seg-b.m4a", "seg-e.m4a", "seg-c.m4a")
    val (f, d) = makeClip(*names.map { it to 1000 }.toTypedArray())
    assertEquals("only the joined file is left", listOf(f.name), files())
    val total = names.sumOf { frames(writePart(it)) }
    assertEquals(total, frames(f))
    assertEquals(total * 1024, pcm(f).size)
    assertEquals(total * 1024 * 1000 / 16000, d.ms)
  }

  @Test fun a_very_short_second_part_is_kept_and_joined() {
    assumeTrue("ffmpeg not installed", ffmpeg)
    val a = writePart("seg-a.m4a"); val c = writePart("seg-c.m4a")
    val (f, d) = makeClip("seg-a.m4a" to 1500, "seg-c.m4a" to 250)
    assertEquals(frames(a) + frames(c), frames(f))
    assertEquals((frames(a) + frames(c)) * 1024, pcm(f).size)
    assertTrue("the short part is in the clip", d.ms > 1500 + 200)
    assertEquals(listOf(f.name), files())
  }

  @Test fun a_blip_under_150ms_second_part_is_dropped_but_the_first_part_is_whole() {
    val a = writePart("seg-a.m4a")
    val s = session("seg-a.m4a" to 1500, "seg-d.m4a" to 120); s.start(events)
    assertNotNull(s.pause()); s.resume()
    val d = s.finish()!!
    assertEquals(frames(a), frames(File(d.path)))
    assertEquals("nothing but the clip is left", listOf(File(d.path).name), files())
  }

  @Test fun a_call_while_locked_keeps_the_audio_then_continue_and_send_join_everything() {
    assumeTrue("ffmpeg not installed", ffmpeg)
    val a = writePart("seg-a.m4a"); val b = writePart("seg-b.m4a")
    val s = session("seg-a.m4a" to 1500, "seg-b.m4a" to 1000); s.start(events); s.locked.value = true
    s.interrupt()                                           // the call comes in
    assertEquals(VoiceCaptureSession.Mode.Paused, s.mode.value)
    val first = events.ended.single().first!!
    assertEquals("the audio so far is a playable draft", frames(a), frames(File(first.path)))
    assertTrue(s.resume().isNotEmpty())                      // back from the call: continue
    val d = s.finish()!!
    assertEquals(frames(a) + frames(b), frames(File(d.path)))
    assertEquals((frames(a) + frames(b)) * 1024, pcm(File(d.path)).size)
  }

  @Test fun the_screen_locking_while_holding_keeps_everything_as_a_draft_and_nothing_is_lost() {
    val a = writePart("seg-a.m4a")
    val s = session("seg-a.m4a" to 1500); s.start(events)   // not locked: a hold
    s.interrupt()
    val d = events.ended.single().first!!
    assertEquals(VoiceEnd.Interrupted, events.ended.single().second)
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
    assertEquals(frames(a), frames(File(d.path)))
    assertEquals("the draft is the only file left", listOf(File(d.path).name), files())
  }

  @Test fun several_calls_and_a_lock_in_one_clip_lose_no_audio() {
    assumeTrue("ffmpeg not installed", ffmpeg)
    val names = listOf("seg-a.m4a", "seg-c.m4a", "seg-b.m4a")
    val s = session(*names.map { it to 1000 }.toTypedArray()); s.start(events); s.locked.value = true
    s.interrupt(); s.resume(); s.interrupt(); s.resume()
    val d = s.finish()!!
    val total = names.sumOf { frames(writePart(it)) }
    assertEquals(total, frames(File(d.path)))
    assertEquals(total * 1024, pcm(File(d.path)).size)
  }

  // ---- no leftovers ----
  @Test fun send_leaves_only_the_sent_file() {
    val s = session("seg-a.m4a" to 1500, "seg-b.m4a" to 1000); VoiceCapture.active.value = s; s.start(events)
    s.pause(); s.resume(); val d = s.finish()!!
    VoiceCapture.end(keep = d.path)                        // what ComposeView does when the clip is sent
    assertEquals(listOf(File(d.path).name), files())
  }
  @Test fun delete_and_slide_cancel_leave_nothing_in_every_state() {
    for (state in listOf("recording", "paused", "paused twice", "locked and interrupted")) {
      dir.listFiles()!!.forEach { it.delete() }
      val s = session("seg-a.m4a" to 1500, "seg-b.m4a" to 1000, "seg-c.m4a" to 250); VoiceCapture.active.value = s; s.start(events)
      when (state) {
        "paused" -> s.pause()
        "paused twice" -> { s.pause(); s.resume(); s.pause() }
        "locked and interrupted" -> { s.locked.value = true; s.interrupt() }
      }
      VoiceCapture.cancelAll()
      assertEquals("after delete while $state", emptyList<String>(), files())
    }
  }
  @Test fun a_clip_that_is_too_short_leaves_nothing() {
    val s = session("seg-d.m4a" to 120); VoiceCapture.active.value = s; s.start(events)
    assertNull(s.finish()); VoiceCapture.cancelAll()
    assertEquals(emptyList<String>(), files())
  }

  @Test fun leaving_the_chat_keeps_one_draft_and_removes_the_parts() {
    // ComposeView on a chat switch: finish the session (joins the parts into one draft), save the draft, release everything else
    val s = session("seg-a.m4a" to 1500, "seg-b.m4a" to 1000, "seg-c.m4a" to 250); VoiceCapture.active.value = s; s.start(events)
    s.pause(); s.resume(); s.pause(); s.resume()
    val d = VoiceCapture.active.value!!.finish()!!
    VoiceCapture.end(keep = d.path)
    assertEquals(listOf(File(d.path).name), files())
    File(d.path).delete()   // the draft is later sent or deleted by the user: nothing else refers to the parts
    assertEquals(emptyList<String>(), files())
  }

  @Test fun every_voice_file_is_made_in_the_app_temp_folder_which_is_emptied_when_the_app_starts() {
    // app kill or restart: the recorder and the joiner write only into tmpDir, and SimplexApp.onCreate empties tmpDir before anything records.
    // A voice draft is not stored anywhere else (it lives in memory), so after a restart nothing refers to those files.
    val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
    val rec = File(mp, "common/src/androidMain/kotlin/chat/simplex/common/platform/RecAndPlay.android.kt").readText()
    val cap = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/chat/VoiceCapture.kt").readText()
    val app = File(mp, "android/src/main/java/chat/simplex/app/SimplexApp.kt").readText()
    val make = "File.createTempFile(generateNewFileName(\"voice\", \"" + "$" + "{RecorderInterface.extension}_\", tmpDir), \".tmp\", tmpDir)"
    assertTrue("the recorder makes its files in tmpDir", rec.contains(make))
    assertTrue("the joiner output is made in tmpDir", cap.contains(make))
    assertTrue(app.indexOf("tmpDir.deleteRecursively()") in 1 until app.indexOf("initChatControllerOnStart()"))
    // a clip that is sent leaves the temp folder (moved or encrypted into the app's files) before the message is queued, and a draft is memory only
    val compose = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeView.kt").readText()
    assertTrue(compose.contains("Files.move(tmpFile.toPath(), actualFile.toPath())") && compose.contains("encryptCryptoFile(tmpFile.absolutePath, actualFile.absolutePath)"))
    assertTrue(File(mp, "common/src/commonMain/kotlin/chat/simplex/common/model/ChatModel.kt").readText().contains("var draft = mutableStateOf(null as ComposeState?)"))
    assertFalse("no other folder is used for recordings", cap.contains("cacheDir") || cap.contains("filesDir"))
  }

  // ---- a join that fails never loses or sends partial audio ----
  @Test fun a_part_that_cannot_be_read_keeps_every_file_offers_the_earlier_draft_and_delete_then_removes_all() {
    val a = writePart("seg-a.m4a")
    val s = session("seg-a.m4a" to 1500, "seg-b.m4a" to 1000, joiner = SampleJoiner(
      open = { p -> Mp4Reader(File(p).readBytes()) },         // a damaged file makes this throw
      newWriter = { Mp4AacWriter(it) }
    ))
    VoiceCapture.active.value = s; s.start(events)
    s.pause()                                                // part 1 alone: a playable draft
    val firstDraft = s.currentDraft!!
    assertEquals(frames(a), frames(File(firstDraft.path)))
    s.resume()
    // the second part gets damaged on disk before the join
    val second = dir.listFiles()!!.filter { it.name.endsWith("part.tmp") && it.absolutePath != File(firstDraft.path).absolutePath }.maxByOrNull { it.lastModified() }!!
    second.writeBytes(byteArrayOf(1, 2, 3))
    val after = s.finish()!!
    assertTrue("the join failed and says so", after.joinFailed)
    assertEquals("the earlier complete clip is offered, not a partial join", firstDraft.path, after.path)
    assertEquals(frames(a), frames(File(after.path)))
    assertTrue("no half-written joined file is left behind", files().none { it.contains("joined") })
    assertTrue("the damaged part is kept, not deleted", second.exists())
    VoiceCapture.cancelAll()
    assertEquals("delete removes parts, draft and leftovers", emptyList<String>(), files())
  }

  // ---- a tiny part nothing can read (a recorder stopped that early can leave one) ----

  @Test fun pause_continue_instant_pause_continue_send_drops_only_the_unreadable_tiny_part() {
    val a = writePart("seg-a.m4a"); val c = writePart("seg-c.m4a")
    val s = session("seg-a.m4a" to 1500, "junk" to 200, "seg-c.m4a" to 250)
    VoiceCapture.active.value = s; s.start(events)
    assertNotNull(s.pause()); assertTrue(s.resume().isNotEmpty())
    val mid = s.pause()
    assertNotNull("the instant pause still gives the earlier clip", mid); assertEquals(1500, mid!!.ms)
    assertTrue(s.resume().isNotEmpty())
    val d = s.finish()!!
    assertFalse("the join works", d.joinFailed)
    assertEquals("every frame of the good parts", frames(a) + frames(c), frames(File(d.path)))
    assertEquals("only the joined clip is left: the unreadable part is gone too", listOf(File(d.path).name), files())
    assertTrue(events.ended.isEmpty())
  }

  @Test fun a_tiny_part_that_can_be_read_is_kept_and_joined() {
    val a = writePart("seg-a.m4a"); val c = writePart("seg-c.m4a")
    val s = session("seg-a.m4a" to 1500, "seg-c.m4a" to 250)
    VoiceCapture.active.value = s; s.start(events); s.pause(); s.resume()
    val d = s.finish()!!
    assertFalse(d.joinFailed); assertEquals(frames(a) + frames(c), frames(File(d.path)))
  }

  @Test fun when_every_part_is_unreadable_nothing_is_offered_or_sent_and_nothing_is_left() {
    val s = session("junk" to 200)
    VoiceCapture.active.value = s; s.start(events)
    assertNull("let go: no clip", s.finish()); assertEquals(emptyList<String>(), files())
    val s2 = session("junk" to 250, "junk" to 220)
    VoiceCapture.active.value = s2; s2.start(events)
    assertNull("pause: no clip, the screen is told to drop it", s2.pause())
    assertEquals(1, events.ended.size); assertNull(events.ended[0].first)
    assertEquals(emptyList<String>(), files())
    assertTrue("nothing to continue with", s2.resume().isEmpty())
  }

  @Test fun the_tiny_limit_is_300ms_a_damaged_part_at_300ms_still_fails_the_join_and_keeps_the_parts() {
    writePart("seg-a.m4a")
    val s = session("seg-a.m4a" to 1500, "junk" to 300)
    VoiceCapture.active.value = s; s.start(events); s.pause(); s.resume()
    val d = s.finish()!!
    assertTrue("a damaged part that is not tiny is never dropped silently", d.joinFailed)
    assertEquals("both parts stay on disk", 2, files().size)
    VoiceCapture.cancelAll(); assertEquals(emptyList<String>(), files())
  }

  @Test fun a_damaged_part_just_under_300ms_is_dropped_and_the_rest_is_sent() {
    writePart("seg-a.m4a")
    val s = session("seg-a.m4a" to 1500, "junk" to 299)
    VoiceCapture.active.value = s; s.start(events); s.pause(); s.resume()
    val d = s.finish()!!
    assertFalse(d.joinFailed); assertEquals(listOf(File(d.path).name), files())
  }

  @Test fun a_different_codec_setup_in_a_later_part_keeps_the_parts_as_an_unsendable_draft() {
    val a = writePart("seg-a.m4a"); writePart("seg-b.m4a")
    var opened = 0   // the join is tried twice, each time opening the first part, then the second
    val joiner = SampleJoiner(
      open = { p -> Mp4Reader(File(p).readBytes()).also { if (++opened % 2 == 0) it.config = it.config.copyOf().also { c -> c[c.size - 1] = (c[c.size - 1].toInt() xor 0x08).toByte() } } },
      newWriter = { Mp4AacWriter(it) })
    val s = session("seg-a.m4a" to 1500, "seg-b.m4a" to 1000, joiner = joiner)
    VoiceCapture.active.value = s; s.start(events); s.pause(); s.resume()
    val d = s.finish()!!
    assertTrue(d.joinFailed); assertEquals(frames(a), frames(File(d.path)))
    assertEquals("no half-written joined file", emptyList<String>(), files().filter { it.contains("joined") })
    assertEquals("both parts stay", 2, files().size)
    VoiceCapture.cancelAll(); assertEquals(emptyList<String>(), files())
  }

}
