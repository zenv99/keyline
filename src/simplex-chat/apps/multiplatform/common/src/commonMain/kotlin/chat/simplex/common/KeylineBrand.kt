package chat.simplex.common

import chat.simplex.res.*

/**
 * Keyline display layer for the upstream core's OWN preset data: the preset operator, its preset chat relays and relay host
 * names. Keyline 1.0.5 (27 Nov): nothing that another person sends (messages, contact / group / member names, profile
 * descriptions, links, event texts built from them) is rewritten any more. The earlier blanket brand -> "Keyline" replace
 * turned the upstream support bot's welcome into a false "Keyline team ... crowdfunding" message; it is gone.
 *
 * Preset third-party infrastructure is named honestly with Legal's wording: "SimpleX Chat relay (third party)".
 * Protocol identifiers are NOT touched: links, URI schemes and server addresses sent to the core stay exactly as they are.
 *
 * The brand word is assembled from characters so the APK guard can ban the literal everywhere else in the customer code.
 */
object KeylineBrand {
  private val B = charArrayOf('s', 'i', 'm', 'p', 'l', 'e', 'x').concatToString()
  private val UB = charArrayOf('S', 'i', 'm', 'p', 'l', 'e', 'X').concatToString()

  /** Legal-approved name for the upstream operator's preset relays (the only allowed brand text outside Settings -> Legal). */
  val THIRD_PARTY_RELAY = "$UB Chat relay (third party)"

  private val ANY_BRAND = Regex("(?i)simple\\s?x")
  /** Preset relay hosts: smp8.<brand>.im, xftp3.<brand>.im, ntf3.<brand>.im, stun.<brand>.im, smp6.<brand>.im ... */
  private val PRESET_HOST = Regex("(?i)\\b([a-z0-9-]+)\\.$B\\.im\\b")
  private val FLUX_HOST = Regex("(?i)\\b([a-z0-9-]+)\\.${B}onflux\\.com\\b")
  /** Names of the core's preset chat relays (Operators/Presets.hs mkRelayProfile "<brand> Chat Relay N"). */
  private val PRESET_RELAY_NAME = Regex("\\b$UB Chat Relay (\\d+)\\b")

  /** Keyline's public site, used instead of upstream docs/blog/help pages opened from Keyline's own screens. */
  const val SITE = "https://keyline.tech"

  fun containsBrand(s: String?): Boolean = s != null && ANY_BRAND.containsMatchIn(s)

  /** Display form of one relay host name. Onion and non-preset hosts are returned unchanged. */
  fun host(h: String): String {
    if (!PcBranding.KEYLINE) return h
    return h
      .replace(PRESET_HOST) { "$THIRD_PARTY_RELAY ${it.groupValues[1].lowercase()}" }
      .replace(FLUX_HOST) { "Flux relay ${it.groupValues[1].lowercase()}" }
  }

  /** Core preset relay names only ("<brand> Chat Relay 1" -> "<brand> Chat relay (third party) 1"); every other name is shown as sent. */
  fun presetName(s: String): String {
    if (!PcBranding.KEYLINE || s.isEmpty()) return s
    return s.replace(PRESET_RELAY_NAME) { "$THIRD_PARTY_RELAY ${it.groupValues[1]}" }
  }

  /**
   * Core-generated system text (feature / e2ee / event items). Only the preset relay names and preset relay hosts are mapped;
   * names of real people, groups and bots inside event texts are shown exactly as they arrived.
   */
  fun text(s: String): String = if (!PcBranding.KEYLINE || s.isEmpty()) s else host(presetName(s)).replace(CORE_LINKS_FEATURE, "KeyLine links")

  /** The core's own group-feature item text "<brand> links: on/off" (Preferences.hs GFSimplexLinks), same name as the app's feature row. */
  private val CORE_LINKS_FEATURE = Regex("^$UB links(?=:)")

  @kotlin.jvm.JvmName("textOrNull") fun text(s: String?): String? = s?.let { text(it) }

  /** Message bubbles: shown exactly as the sender wrote them (1.0.5: the brand rewrite of received text was removed). */
  fun messageText(text: CharSequence, formatted: List<chat.simplex.common.model.FormattedText>?): Pair<CharSequence, List<chat.simplex.common.model.FormattedText>?> =
    text to formatted

  /** Chat-list / notification preview of a message: exactly the sender's text (1.0.5: no rewrite). */
  fun messagePreview(s: String): String = s

  /** Public names are registered under the upstream ".<brand>" TLD; Keyline shows only the name part. */
  fun publicName(s: String): String =
    if (!PcBranding.KEYLINE) s else s.replace(Regex("(?i)^$B:/name[/#]?"), "").replace(Regex("(?i)\\.$B\\b"), "")

  /** Contact / group / member / relay / operator names: only the core's preset names are mapped (see [presetName]). */
  fun name(s: String): String = presetName(s)

  /** Avatar of the core's preset team card and preset relays is the upstream logo (core simplexChatImage): not drawn. */
  fun presetImage(image: String?): String? = if (PcBranding.KEYLINE && isUpstreamPresetImage(image)) null else image

  /**
   * What the earlier versions' display layer (1.3.6 .. 1.0.4) turned a name into. Used only by the 1.0.5 migration to find
   * local aliases that the old brand migration wrote automatically (alias == legacyRename(name) != name) and clear them.
   */
  fun legacyRename(s: String): String {
    if (s.isEmpty() || !ANY_BRAND.containsMatchIn(s) && !s.contains(B, ignoreCase = true)) return s
    return s
      .replace(PRESET_HOST) { "KeyLine relay ${it.groupValues[1].lowercase()}" }
      .replace(FLUX_HOST) { "Flux relay ${it.groupValues[1].lowercase()}" }
      .replace(Regex("(?i)github\\.com/$B-chat/[A-Za-z0-9_.-]+"), "keyline.tech")
      .replace(Regex("(?i)\\b(?:[a-z0-9-]+\\.)?$B\\.(?:chat|domains)\\b"), "keyline.tech")
      .replace(Regex("(?i)simple\\s?x(?:\\s+chat)?(?:\\s+ltd\\.?)?"), "KeyLine")
  }

  /**
   * Help, docs, blog, crowdfunding and badge pages of the upstream project, opened from Keyline's OWN screens, open Keyline's
   * site instead. Never applied to links inside received messages (they open where the sender pointed them, after the
   * usual "open external link" confirmation). Connection links are returned unchanged.
   */
  fun helpLink(url: String): String {
    if (!PcBranding.KEYLINE) return url
    val u = url.lowercase()
    val upstreamSite = u.contains("://$B.chat") || u.contains("://www.$B.chat") || u.contains("://badges.$B.chat") ||
        u.contains("://$B.domains") || u.contains("github.com/$B-chat") || u.contains("wefunder.com/$B") ||
        u.contains("runonflux.io/apps/marketplace?q=$B")
    if (!upstreamSite) return url
    // The preset operator's conditions of use / privacy policy are legal documents: they open as published.
    if (u.contains("/privacy.md")) return url
    val isConnectionLink = Regex("(?i)://(?:www\\.)?$B\\.chat/(?:contact|invitation|a|c|g|i|r|file)(?:[/#?]|$)").containsMatchIn(url)
    return if (isConnectionLink) url else SITE
  }

  // ---------------- the upstream team preset contact ----------------

  /** Server keys / link ids of the upstream team address and its short link (core Internal.hs adminContactReq, SettingsView simplexTeamUri). */
  // 1.0.1: only the team address's own queue id and short-link id. The relay key "PQUV2eL0…" was dropped: it identifies the
  // preset relay smp6 itself, so it also matched any real person whose address happens to live on that relay.
  val TEAM_LINK_IDS = listOf(
    "K1rslx-m5bpXVIdMZg9NLUZ_8JBm8xTt",
    "lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw",
  )
  /**
   * 1.0.5: queue / short-link ids of every upstream preset BOT address the upstream app offers: the team support bot (above),
   * the directory bot (docs/DIRECTORY.md short link and the older full link), and the crowdfunding contact (WhatsNewView).
   * Matched against links and member profiles, never against display names.
   */
  val UPSTREAM_BOT_LINK_IDS = TEAM_LINK_IDS + listOf(
    "lXUjJW5vHYQzoLYgmi8GbxkGP41_kjefFvBrdwg-0Ok",
    "eXSPwqTkKyDO3px4fLf1wx3MvPdjdLW3",
    "JxGcOA1_QhlmVFzYYabloMbvMZk5Y9d9iS3ITDnhzYo",
  )
  /** A segment from the middle of the base64 JPEG the core uses as the team / preset relay avatar (simplexChatImage); unique image data. */
  private const val TEAM_IMAGE_SEGMENT = "is7xHrel+HdGudY1m8is7K2QvLLI2AAP600m3ZAYfxUg8Pr4VutT1+7isYbSMuLp"

  fun isTeamLink(link: String?): Boolean = link != null && TEAM_LINK_IDS.any { link.contains(it) }
  fun isUpstreamBotLink(link: String?): Boolean = link != null && UPSTREAM_BOT_LINK_IDS.any { link.contains(it) }
  /** Segment of the upstream support bot's own avatar JPEG (apps/simplex-support-bot index.ts supportImage), unique image data. */
  private const val SUPPORT_BOT_IMAGE_SEGMENT = "y3xJxJZ2Mq/d7iSQHv3C9up5wB9D1wZhmG9Kk/VnVhMJ9uZwPjvwj9o8zUtKj/AH"
  /** The upstream logo as an avatar: the core's preset image, the support bot's image, or anything that looks like the logo. */
  fun isUpstreamPresetImage(image: String?): Boolean = isUpstreamPresetImageExact(image) || KeylineLogoMatch.isUpstreamLogo(image)
  /** Byte-exact: the core's preset image or the support bot's image. Used where a match DELETES a contact (never by look alone). */
  fun isUpstreamPresetImageExact(image: String?): Boolean =
    image != null && (image.contains(TEAM_IMAGE_SEGMENT) || image.contains(SUPPORT_BOT_IMAGE_SEGMENT))

  /**
   * True for an upstream preset bot contact in any state: the preset card the core creates on every new profile, and the
   * same contact after someone tapped it. 1.0.5: matched only by link ids and the preset avatar bytes, never by name, so a
   * real person whose name happens to contain the brand is never hidden or deleted.
   */
  fun isUpstreamTeamContact(displayName: String, fullName: String, shortDescr: String?, contactLink: String?, image: String?): Boolean {
    if (!PcBranding.KEYLINE) return false
    return isUpstreamBotLink(contactLink) || isUpstreamPresetImageExact(image)
  }

  /** The e2ee banner text the chat view draws for a direct / group E2EE info item (used by the brand guard tests). */
  fun e2eeInfoText(info: chat.simplex.common.model.E2EEInfo, group: Boolean): String = chat.simplex.common.views.helpers.generalGetString(
    if (group) { if (info.public == true) MR.strings.e2ee_info_no_e2ee else MR.strings.e2ee_info_no_pq }
    else when (info.pqEnabled) { true -> MR.strings.e2ee_info_pq; false -> MR.strings.e2ee_info_no_pq; null -> MR.strings.e2ee_info_e2ee }
  )
}
