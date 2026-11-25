package chat.simplex.common

/**
 * Keyline (pc fork) branding switches. SimpleX Chat's own fundraising / supporter-badge pitches and its release notes
 * ("What's new") describe SimpleX Chat Ltd, not Keyline, so Keyline builds don't show them. Licence and attribution
 * notices (About, open-source credits) are unchanged.
 */
object PcBranding {
  const val KEYLINE = true
  /** Keyline product version (Zen, post-M6 build). The SimpleX core version stays visible as "core x.y.z". */
  const val VERSION_NAME = "1.3.6"
  const val DISPLAY_NAME = "Keyline $VERSION_NAME"
}
