package chat.simplex.common

import chat.simplex.common.views.helpers.AlertManager

/**
 * Keyline 1.0.5 one-time "What's new" correction (Legal 14.1, 27 Nov 2026), shown once to people who upgrade from an
 * earlier Keyline version (fresh installs never had the chat). Wording is Legal's; the release is 1.1.0 (27 Nov). The upstream name appears here because Legal requires it in this notice.
 */
object KeylineCorrection {
  const val VERSION = "1.1.0"
  const val TITLE = "What's new: a correction"
  val TEXT = "Correction: KeyLine versions 1.0 to 1.0.5 showed a chat called 'Ask KeyLine Team'. It was a support chat carried over from SimpleX Chat, which KeyLine is based on. KeyLine did not run it. " +
    "Its message about equity crowdfunding on Wefunder refers to SimpleX Chat's own fundraising, not KeyLine. KeyLine is not raising money and offers no investment. " +
    "Messages sent in that chat may have gone to SimpleX Chat's support team, not to KeyLine. " +
    "Version $VERSION removes the chat. Please update. KeyLine is not affiliated with or endorsed by SimpleX Chat Ltd."

  fun show(onShown: () -> Unit) {
    AlertManager.shared.showAlertMsg(title = TITLE, text = TEXT)
    onShown()
  }
}
