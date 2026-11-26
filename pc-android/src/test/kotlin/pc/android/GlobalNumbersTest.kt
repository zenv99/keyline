package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PoorConnectionPromptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun prompt_switch_and_dismiss() {
        var switched = 0; var dismissed = 0
        rule.setContent { KeylineTheme { pc.android.ui.PoorConnectionPrompt(pc.voice.CallQualityMonitor.Reason.PACKET_LOSS, onDismiss = { dismissed++ }) } }
        rule.onNodeWithText(pc.android.ui.POOR_CONNECTION_TITLE, useUnmergedTree = true).assertExists()
        
        rule.onNodeWithTag("pc-poor-switch").assertDoesNotExist(); assertEquals(0, switched)
        rule.onNodeWithTag("pc-poor-dismiss").performClick(); assertEquals(1, dismissed)
    }

    @Test fun call_screen_shows_prompt_only_when_poor() {
        var poor by androidx.compose.runtime.mutableStateOf<pc.voice.CallQualityMonitor.Reason?>(null)
        rule.setContent { pc.android.ui.PcTheme(dark = true, dynamic = false) { pc.android.ui.CallPreviewScreen("Maya", false, false, null, {}, {}, initialScenario = 1,
            showPreviewControls = false, poorConnection = poor) } }
        assertTrue(rule.onAllNodesWithTag("pc-poor-connection").fetchSemanticsNodes().isEmpty())
        poor = pc.voice.CallQualityMonitor.Reason.RECONNECTS
        rule.onNodeWithTag("pc-poor-connection").assertExists()
        rule.onNodeWithText(pc.android.ui.POOR_CONNECTION_TITLE, useUnmergedTree = true).assertExists()
    }
}
