package pc.android.phonelinkentry

/** Phone Link is not in this build: the JMP call screen just closes. */
class PhoneLinkCallActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) { super.onCreate(savedInstanceState); finish() }
}
