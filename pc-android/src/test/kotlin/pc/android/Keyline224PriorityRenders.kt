package pc.android

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.HomeTab
import pc.android.home.KeylineBottomBar
import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.home.KeylineTopBar
import pc.android.home.KeylineSocial
import pc.android.home.KeylineTeamApps
import pc.android.home.MeUi
import java.io.File

/**
 * 2.2.4 proposed-UI renders (JVM Robolectric NATIVE, not a device).
 * Official A+ Social lines are from archonaerospace.com/software (fetched 29 Nov 2026)
 * and the already-approved KeylineTeamApps copy. Do not invent claims.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline224PriorityRenders {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = (System.getenv("PC_SCREENSHOT_DIR") ?: System.getenv("KEYLINE_SCREENSHOT_DIR"))
        ?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, content: @Composable () -> Unit) {
        Assume.assumeTrue("screenshot dir not set", out != null)
        rule.setContent {
            KeylineTheme {
                Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian, contentColor = KeylineColors.Text) {
                    content()
                }
            }
        }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(AndroidCanvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val me = MeUi("Sam", "sam", "sam-id", null, null)

    // ---- Social landing (More > Social, immediately right of Gear) ----
    @Test fun social_landing() = shot("2.2.4-social-landing-RENDER") {
        androidx.compose.material3.Scaffold(
            containerColor = KeylineColors.Obsidian,
            topBar = { KeylineTopBar(me, HomeTab.CONTACTS, onProfile = {}) },
            bottomBar = { KeylineBottomBar(HomeTab.CONTACTS, {}, 0, 0, showNumbers = false) },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                MoreChips(selected = "Social")
                SocialLandingBody()
            }
        }
    }

    // ---- WhatsApp-style contact info (Ava), full scrollable layout on a taller frame ----
    @Test
    @Config(qualifiers = "w411dp-h1800dp-night-xxhdpi")
    fun contact_info_ava() = shot("2.2.4-contact-info-ava-RENDER") {
        ContactInfoScreen(
            name = "Ava",
            about = "Usually around after six.",
            note = "Met at the airfield. Prefers calls after 6.",
            avatar = letterAvatar("Ava", 0xFF2F855A.toInt()),
            mediaCount = 8,
            groups = listOf("Weekend hike", "Book club"),
            favorite = false,
            muted = false,
            disappearing = "Off",
        )
    }

    @Test fun contact_photo_enlarged_ava() = shot("2.2.4-contact-photo-enlarged-ava-RENDER") {
        EnlargedPhoto(letterAvatar("Ava", 0xFF2F855A.toInt()), "Ava")
    }

    @Test fun contact_media_tabs_ava() = shot("2.2.4-contact-media-tabs-ava-RENDER") {
        MediaTabsScreen(name = "Ava")
    }

    @Test fun own_profile_about_sam() = shot("2.2.4-own-profile-about-sam-RENDER") {
        OwnProfileAbout(name = "Sam", about = "Building things. Slow replies after 10.")
    }

    // ---- Ringback / ringtone: on-device search + 30s trim ----
    @Test fun ringtone_search() = shot("2.2.4-ringtone-search-RENDER") {
        RingtoneSearchScreen(query = "har")
    }

    @Test fun ringtone_trim() = shot("2.2.4-ringtone-trim-RENDER") {
        RingtoneTrimScreen(title = "Harbor Lights", artist = "North Room", durationSec = 187, startSec = 12, endSec = 38)
    }
}

@Composable
private fun MoreChips(selected: String) {
    val items = listOf("Contacts", "Mesh", "Gear", "Social")
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { label ->
            val on = label == selected
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (on) KeylineColors.Accent else KeylineColors.SurfaceHigh)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("kl-more-chip-${label.lowercase().replace(' ', '-')}"),
            ) {
                Text(
                    label,
                    color = if (on) KeylineColors.AccentInk else KeylineColors.Text,
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun SocialLandingBody() {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(0.8f))
        Image(
            painterResource(pc.android.R.drawable.ic_aplus_social),
            contentDescription = KeylineTeamApps.APLUS_TITLE,
            modifier = Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)),
        )
        Spacer(Modifier.height(20.dp))
        Text(
            KeylineTeamApps.APLUS_TITLE,
            color = KeylineColors.Text,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("kl-social-headline"),
        )
        Spacer(Modifier.height(16.dp))
        // Live software-page highlights (29 Nov 2026), not invented.
        val lines = listOf(
            "See who's nearby on a map and chat right away — no swiping, no matching",
            "Find local events and meet people there",
            "Make friends, date, and buy and sell nearby, all free",
        )
        lines.forEach { line ->
            Text(
                line,
                color = KeylineColors.Muted,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 8.dp).fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(28.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(KeylineColors.Accent)
                .clickable { }
                .testTag("kl-social-download"),
            contentAlignment = Alignment.Center,
        ) {
            Text("Download", color = KeylineColors.AccentInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            KeylineSocial.downloadCaption(),
            color = KeylineColors.Dim,
            fontSize = 12.sp,
        )
        Spacer(Modifier.weight(1f))
        Text(
            "A project of Archon Aerospace Inc",
            color = KeylineColors.Dim,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 20.dp).testTag("kl-social-credit"),
        )
    }
}

@Composable
private fun ContactInfoScreen(
    name: String,
    about: String,
    avatar: android.graphics.Bitmap,
    mediaCount: Int,
    groups: List<String>,
    favorite: Boolean,
    muted: Boolean,
    disappearing: String,
    note: String,
) {
    // WhatsApp contact-info order (12:38), KeyLine colors/typography only.
    // Notes sit above Media. Body is a local-only draft; see report — do not store this in localAlias
    // (that field overrides the contact's display name via apiSetContactAlias).
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("kl-contact-info")) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp, start = 8.dp)) {
            IconButton(onClick = {}) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                avatar.asImageBitmap(),
                contentDescription = name,
                modifier = Modifier
                    .size(192.dp)
                    .clip(CircleShape)
                    .clickable { }
                    .testTag("kl-contact-photo"),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.height(16.dp))
            Text(name, color = KeylineColors.Text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                about,
                color = KeylineColors.Muted,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp).testTag("kl-contact-about"),
            )
            Text("About", color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            ActionCell("Audio") { Icon(Icons.Default.Call, null, tint = KeylineColors.Accent, modifier = Modifier.size(24.dp)) }
            ActionCell("Video") { VideoGlyph() }
            ActionCell("Search") { Icon(Icons.Default.Search, null, tint = KeylineColors.Accent, modifier = Modifier.size(24.dp)) }
        }
        Spacer(Modifier.height(22.dp))
        GroupCard {
            // Private local note, directly above Media (Zen 12:21). Tap-to-edit affordance.
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("kl-contact-notes"),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Notes", color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.Edit, contentDescription = "Edit note", tint = KeylineColors.Dim, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(6.dp))
                Text(note, color = KeylineColors.Text, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text("Private · only on this device", color = KeylineColors.Dim, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        GroupCard {
            InfoRow("Media, links and docs", "$mediaCount", chevron = true)
            LazyRow(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().testTag("kl-contact-media-strip"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val colors = listOf(
                    Color(0xFF2F855A), Color(0xFF2B6CB0), Color(0xFF9F7AEA), Color(0xFFDD6B20),
                    Color(0xFFD53F8C), Color(0xFF319795), Color(0xFF805AD5), Color(0xFF1B2230),
                )
                for (i in 0 until 8) {
                    item {
                        Box(
                            Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(colors[i]),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (i == 2 || i == 6) {
                                Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.PlayArrow, "Video", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        GroupCard {
            InfoRow("Mute notifications", if (muted) "On" else "Off")
            InfoRow("Custom notifications", "Harbor Lights", chevron = true)
            InfoRow("Media visibility", "Default", chevron = true)
            InfoRow("Starred messages", "3", chevron = true)
            InfoRow("Encryption", "Verify security code", leading = Icons.Default.Lock, chevron = true)
            InfoRow("Disappearing messages", disappearing, chevron = true)
        }
        Spacer(Modifier.height(10.dp))
        GroupCard {
            InfoRow("Groups in common", "${groups.size}", chevron = true)
            groups.forEach { g ->
                Row(Modifier.fillMaxWidth().clickable { }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                        Text(g.take(1), color = KeylineColors.Text, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(g, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Dim, modifier = Modifier.size(20.dp))
                }
            }
            InfoRow("Add to group", chevron = true)
            InfoRow("Favorite", if (favorite) "On" else "Off", leading = Icons.Default.Star)
        }
        Spacer(Modifier.height(10.dp))
        GroupCard {
            InfoRow("Export chat", chevron = true)
            InfoRow("Clear chat")
            InfoRow("Block", tint = KeylineColors.Red)
            InfoRow("Delete contact", leading = Icons.Default.Delete, tint = KeylineColors.Red)
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun EnlargedPhoto(avatar: android.graphics.Bitmap, name: String) {
    // Existing ImageFullScreenView style: black, tap/back to close, pinch/pan via imageZoomable (wired in production).
    Box(
        Modifier.fillMaxSize().background(Color.Black).clickable { }.testTag("kl-photo-zoom"),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            avatar.asImageBitmap(),
            contentDescription = name,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun OwnProfileAbout(name: String, about: String) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {}) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Profile", color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                letterAvatar(name, 0xFF2B6CB0.toInt()).asImageBitmap(),
                contentDescription = name,
                modifier = Modifier.size(128.dp).clip(CircleShape).clickable { },
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.height(12.dp))
            Text(name, color = KeylineColors.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(28.dp))
        Text("About", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh).padding(16.dp),
        ) {
            Text(about, color = KeylineColors.Text, fontSize = 16.sp)
        }
        Text(
            "${about.length} / 160",
            color = KeylineColors.Dim,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.End).padding(top = 6.dp),
        )
        Text(
            "Shown on your profile. Friends see this under your name.",
            color = KeylineColors.Dim,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun RingtoneSearchScreen(query: String) {
    val all = listOf(
        "Harbor Lights" to "North Room",
        "Open Road" to "Cedar & Co",
        "First Light" to "Harbor Trio",
        "Night Bus" to "Local recording",
        "Hold Music" to "Voice memo",
    )
    val shown = all.filter { query.isBlank() || it.first.contains(query, true) || it.second.contains(query, true) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {}) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Column(Modifier.weight(1f)) {
                Text("Choose a song", color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("Music on this phone", color = KeylineColors.Dim, fontSize = 12.sp)
            }
        }
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .fillMaxWidth()
                .height(48.dp)
                .clip(CircleShape)
                .background(KeylineColors.SurfaceHigh)
                .padding(horizontal = 14.dp)
                .testTag("kl-ringtone-search"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Search, null, tint = KeylineColors.Muted, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(query, color = KeylineColors.Text, fontSize = 15.sp)
        }
        Text(
            "On-device only. No online catalog.",
            color = KeylineColors.Dim,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        )
        shown.forEach { (title, artist) ->
            Row(
                Modifier.fillMaxWidth().clickable { }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(KeylineColors.SurfaceHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = KeylineColors.Accent)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = KeylineColors.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(artist, color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RingtoneTrimScreen(title: String, artist: String, durationSec: Int, startSec: Int, endSec: Int) {
    val sel = endSec - startSec
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {}, modifier = Modifier.offset(x = (-12).dp)) {
                Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text)
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(artist, color = KeylineColors.Muted, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("Trim to 30 seconds or less", color = KeylineColors.Muted, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))
        WaveformTrim(startFrac = startSec / durationSec.toFloat(), endFrac = endSec / durationSec.toFloat())
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmt(startSec), color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("${sel}s selected", color = KeylineColors.Text, fontSize = 13.sp)
            Text(fmt(endSec), color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(KeylineColors.Accent).clickable { },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, "Preview", tint = KeylineColors.AccentInk, modifier = Modifier.size(36.dp))
            }
        }
        Text("Preview selection", color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(KeylineColors.Accent)
                .clickable { }
                .testTag("kl-ringtone-save"),
            contentAlignment = Alignment.Center,
        ) {
            Text("Save", color = KeylineColors.AccentInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WaveformTrim(startFrac: Float, endFrac: Float) {
    val bars = 64
    // Distinct bar heights (not a single blob) — same idea as the 2.2.4 waveform fix.
    val heights = listOf(
        0.25f, 0.4f, 0.7f, 0.55f, 0.9f, 0.35f, 0.6f, 0.8f, 0.45f, 0.3f, 0.75f, 0.95f, 0.5f, 0.2f, 0.65f, 0.85f,
        0.4f, 0.55f, 0.3f, 0.7f, 0.9f, 0.6f, 0.35f, 0.8f, 0.5f, 0.25f, 0.7f, 0.45f, 0.85f, 0.55f, 0.4f, 0.75f,
    )
    Box(Modifier.fillMaxWidth().height(128.dp).clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface).padding(horizontal = 8.dp, vertical = 12.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val gap = 3f
            val bw = (w - gap * (bars - 1)) / bars
            val mid = h / 2f
            for (i in 0 until bars) {
                val frac = i / bars.toFloat()
                val inSel = frac >= startFrac && frac <= endFrac
                val amp = heights[i % heights.size]
                val bh = (h * 0.12f) + amp * (h * 0.38f)
                val x = i * (bw + gap)
                val color = if (inSel) Color(0xFF2EFF9A) else Color(0xFF3A4558)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, mid - bh),
                    size = androidx.compose.ui.geometry.Size(bw, bh * 2),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(bw / 2, bw / 2),
                )
            }
            fun handle(frac: Float) {
                val x = frac * w
                drawLine(Color(0xFFECF2FF), Offset(x, 0f), Offset(x, h), strokeWidth = 3f)
                drawCircle(Color(0xFF2EFF9A), radius = 14f, center = Offset(x, 0f + 14f))
                drawCircle(Color(0xFF2EFF9A), radius = 14f, center = Offset(x, h - 14f))
            }
            handle(startFrac)
            handle(endFrac)
        }
    }
}

@Composable
private fun ActionCell(label: String, icon: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(88.dp)) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh).clickable { },
            contentAlignment = Alignment.Center,
        ) { icon() }
        Spacer(Modifier.height(6.dp))
        Text(label, color = KeylineColors.Text, fontSize = 13.sp)
    }
}

@Composable
private fun VideoGlyph() {
    Canvas(Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = Color(0xFF2EFF9A),
            topLeft = Offset(0f, h * 0.22f),
            size = androidx.compose.ui.geometry.Size(w * 0.62f, h * 0.56f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
        )
        val p = Path().apply {
            moveTo(w * 0.64f, h * 0.32f)
            lineTo(w, h * 0.18f)
            lineTo(w, h * 0.82f)
            lineTo(w * 0.64f, h * 0.68f)
            close()
        }
        drawPath(p, Color(0xFF2EFF9A))
    }
}

@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp)),
        content = content,
    )
}

@Composable
private fun InfoRow(title: String, value: String? = null, leading: ImageVector? = null, tint: Color = KeylineColors.Text, chevron: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clickable { }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Icon(leading, null, tint = if (tint == KeylineColors.Red) tint else KeylineColors.Muted, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(title, color = tint, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(end = if (chevron) 4.dp else 0.dp))
        if (chevron) Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Dim, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun MediaTabsScreen(name: String) {
    val tabs = listOf("Media", "Links", "Docs")
    val selected = "Media"
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {}) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Media, links and docs", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(name, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 72.dp, end = 0.dp, bottom = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            tabs.forEach { t ->
                val on = t == selected
                Column(
                    Modifier.weight(1f).clickable { }.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(t, color = if (on) KeylineColors.Accent else KeylineColors.Muted, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) KeylineColors.Accent else Color.Transparent))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val colors = listOf(
            Color(0xFF2F855A), Color(0xFF2B6CB0), Color(0xFF9F7AEA), Color(0xFFDD6B20),
            Color(0xFFD53F8C), Color(0xFF319795), Color(0xFF805AD5), Color(0xFF1B2230),
        )
        Column(Modifier.padding(horizontal = 2.dp)) {
            for (row in 0 until 3) {
                Row(Modifier.fillMaxWidth()) {
                    for (col in 0 until 3) {
                        val i = row * 3 + col
                        if (i >= 8) {
                            Spacer(Modifier.weight(1f).aspectRatio(1f).padding(1.dp))
                        } else {
                            Box(
                                Modifier.weight(1f).aspectRatio(1f).padding(1.dp).background(colors[i]),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (i == 2 || i == 6) {
                                    Icon(Icons.Default.PlayArrow, "Video", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fmt(sec: Int): String = "%d:%02d".format(sec / 60, sec % 60)

private fun letterAvatar(name: String, color: Int, size: Int = 512): android.graphics.Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    c.drawColor(color)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        textSize = size * 0.42f
        textAlign = Paint.Align.CENTER
    }
    val y = size / 2f - (p.ascent() + p.descent()) / 2f
    c.drawText(name.take(1).uppercase(), size / 2f, y, p)
    return bmp
}
