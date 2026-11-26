package chat.simplex.common

import chat.simplex.res.*

/**
 * Keyline display-name layer for text that comes from the upstream chat core or its preset network at runtime
 * (contact / group / relay / operator names, server host names, system chat-item text, help links).
 *
 * Rule (Zen): no user-visible upstream brand anywhere outside Settings → Legal. Protocol identifiers are NOT touched:
 * connection links, URI schemes, server addresses sent to the core and stored in the database stay exactly as they are.
 * Only the strings drawn on screen pass through [name], [text] and [host].
 *
 * The brand word is assembled from characters so the APK guard can ban the literal everywhere else in the customer code.
 */
object KeylineBrand {
  private val B = charArrayOf('s', 'i', 'm', 'p', 'l', 'e', 'x').concatToString()

  /** "<brand>", "<brand> Chat", "<brand> Chat Ltd", "Simple X", any case. */
  private val BRAND_WORDS = Regex("(?i)simple\\s?x(?:\\s+chat)?(?:\\s+ltd\\.?)?")
  private val ANY_BRAND = Regex("(?i)simple\\s?x")
  /** Preset relay hosts: smp8.<brand>.im, xftp3.<brand>.im, ntf3.<brand>.im, stun.<brand>.im, smp6.<brand>.im ... */
  private val PRESET_HOST = Regex("(?i)\\b([a-z0-9-]+)\\.$B\\.im\\b")
  private val FLUX_HOST = Regex("(?i)\\b([a-z0-9-]+)\\.${B}onflux\\.com\\b")
  private val UPSTREAM_SITE = Regex("(?i)\\b(?:[a-z0-9-]+\\.)?$B\\.(?:chat|domains)\\b")
  private val UPSTREAM_REPO = Regex("(?i)github\\.com/$B-chat/[A-Za-z0-9_.-]+")

  /** Keyline's public site, used instead of upstream docs/blog/help pages. */
  const val SITE = "https://keyline.tech"

  fun containsBrand(s: String?): Boolean = s != null && ANY_BRAND.containsMatchIn(s)

  /** Display form of one relay host name. Onion and non-preset hosts are returned unchanged. */
  fun host(h: String): String {
    if (!PcBranding.KEYLINE) return h
    return h
      .replace(PRESET_HOST) { "Keyline relay ${it.groupValues[1].lowercase()}" }
      .replace(FLUX_HOST) { "Flux relay ${it.groupValues[1].lowercase()}" }
  }

  /** Display form of free text produced by the core or preset data (never used for links that are sent anywhere). */
  fun text(s: String): String {
    if (!PcBranding.KEYLINE || s.isEmpty()) return s
    if (!ANY_BRAND.containsMatchIn(s) && !s.contains(B, ignoreCase = true)) return s
    return host(s)
      .replace(UPSTREAM_REPO, "keyline.tech")
      .replace(UPSTREAM_SITE, "keyline.tech")
      .replace(BRAND_WORDS, "Keyline")
  }

  @kotlin.jvm.JvmName("textOrNull") fun text(s: String?): String? = s?.let { text(it) }

  /**
   * Message bubbles, chat-list previews and notifications: plain and styled text segments read "Keyline" instead of the
   * upstream brand (old team/directory/group messages kept from earlier versions). Link segments keep their target; links that
   * show their raw URL and point at an upstream host show "Keyline link" / "link" instead (tapping still works as before).
   */
  fun messageText(text: CharSequence, formatted: List<chat.simplex.common.model.FormattedText>?): Pair<CharSequence, List<chat.simplex.common.model.FormattedText>?> {
    if (!PcBranding.KEYLINE || !text.contains(B, ignoreCase = true) && !ANY_BRAND.containsMatchIn(text)) return text to formatted
    val t: CharSequence = if (text is String) text(text) else text
    val f = formatted?.map { ft ->
      when (val fmt = ft.format) {
        null, is chat.simplex.common.model.Format.Bold, is chat.simplex.common.model.Format.Italic,
        is chat.simplex.common.model.Format.StrikeThrough, is chat.simplex.common.model.Format.Snippet,
        is chat.simplex.common.model.Format.Small, is chat.simplex.common.model.Format.Colored,
        is chat.simplex.common.model.Format.Secret, is chat.simplex.common.model.Format.Escape,
        is chat.simplex.common.model.Format.Markup, is chat.simplex.common.model.Format.Unknown ->
          if (containsBrand(ft.text) || ft.text.contains(B, ignoreCase = true)) chat.simplex.common.model.FormattedText(text(ft.text), fmt) else ft
        is chat.simplex.common.model.Format.Uri ->
          if (ft.text.contains(B, ignoreCase = true)) chat.simplex.common.model.FormattedText(ft.text, chat.simplex.common.model.Format.HyperLink(if (CONNECTION_LINK_ID.containsMatchIn(ft.text)) "Keyline link" else "link", ft.text)) else ft
        is chat.simplex.common.model.Format.HyperLink ->
          if (fmt.showText != null && fmt.showText.contains(B, ignoreCase = true) || fmt.showText == null && fmt.linkUri.contains(B, ignoreCase = true))
            chat.simplex.common.model.FormattedText(ft.text, chat.simplex.common.model.Format.HyperLink(fmt.showText?.let { text(it) } ?: "link", fmt.linkUri)) else ft
        is chat.simplex.common.model.Format.SimplexLink ->
          if (fmt.showText != null && fmt.showText.contains(B, ignoreCase = true))
            chat.simplex.common.model.FormattedText(ft.text, chat.simplex.common.model.Format.SimplexLink(text(fmt.showText), fmt.linkType, fmt.simplexUri, fmt.smpHosts)) else ft
        else -> ft
      }
    }
    return t to f
  }
  private val CONNECTION_LINK_ID = Regex("(?i)(?:/(?:a|c|g|i|r|contact|invitation)#)")

  /** Connection links pasted in messages (https://smpN.<brand>.im/a#..., https://<brand>.chat/contact#..., <brand>:/...). */
  private val CONNECTION_LINK = Regex("(?i)(?:https?://[^\\s]*$B[^\\s]*|$B:/[^\\s]+)")

  /** Chat-list / notification preview of a message: raw connection links read "Keyline link", the brand reads "Keyline" (as in bubbles). */
  fun messagePreview(s: String): String =
    if (!PcBranding.KEYLINE || !s.contains(B, ignoreCase = true) && !ANY_BRAND.containsMatchIn(s)) s else text(s.replace(CONNECTION_LINK, "Keyline link"))

  /** Public names are registered under the upstream ".<brand>" TLD; Keyline shows only the name part. */
  fun publicName(s: String): String =
    if (!PcBranding.KEYLINE) s else s.replace(Regex("(?i)^$B:/name[/#]?"), "").replace(Regex("(?i)\\.$B\\b"), "")

  /** Contact / group / relay / operator names. */
  fun name(s: String): String = text(s)

  /**
   * Help, docs, blog, crowdfunding and badge pages of the upstream project open Keyline's site instead.
   * Connection links (contact / invitation / group / file / short links) are returned unchanged.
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
  /** A segment from the middle of the base64 JPEG the core uses as the team avatar (simplexChatImage); unique image data, not a JPEG header. */
  private const val TEAM_IMAGE_SEGMENT = "is7xHrel+HdGudY1m8is7K2QvLLI2AAP600m3ZAYfxUg8Pr4VutT1+7isYbSMuLp"

  private val TEAM_WORDS = Regex("(?i)\\b(team|chat|status|directory|support|help|developers?|founder|relay)\\b")

  fun isTeamLink(link: String?): Boolean = link != null && TEAM_LINK_IDS.any { link.contains(it) }

  /**
   * True for the upstream team contact in any state: the preset card the core creates on every new profile
   * ("Ask <brand> Team", patched to "Ask Keyline help" in Keyline's core), and the same contact after someone tapped it
   * and the team bot's own profile arrived (any brand name, the team link, or the team avatar).
   */
  fun isUpstreamTeamContact(displayName: String, fullName: String, shortDescr: String?, contactLink: String?, image: String?): Boolean {
    if (!PcBranding.KEYLINE) return false
    if (displayName.equals("Ask Keyline help", ignoreCase = true)) return true
    val names = "$displayName $fullName"
    if (containsBrand(names) && TEAM_WORDS.containsMatchIn(names)) return true
    if (shortDescr != null && containsBrand(shortDescr) && shortDescr.contains("suggestions", ignoreCase = true)) return true
    if (isTeamLink(contactLink)) return true
    if (image != null && image.contains(TEAM_IMAGE_SEGMENT)) return true
    return false
  }

  /** The e2ee banner text the chat view draws for a direct / group E2EE info item (used by the brand guard tests). */
  fun e2eeInfoText(info: chat.simplex.common.model.E2EEInfo, group: Boolean): String = chat.simplex.common.views.helpers.generalGetString(
    if (group) { if (info.public == true) MR.strings.e2ee_info_no_e2ee else MR.strings.e2ee_info_no_pq }
    else when (info.pqEnabled) { true -> MR.strings.e2ee_info_pq; false -> MR.strings.e2ee_info_no_pq; null -> MR.strings.e2ee_info_e2ee }
  )
}
