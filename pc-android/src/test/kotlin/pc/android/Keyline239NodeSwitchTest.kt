package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/**
 * 2.2.39 (HOSS 2.2.38 note): JmpCommandScreen switched to another command node in place, while a request for the first node is
 * still out. The new node must load at once, and the old node's late reply (or failure) must not touch it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline239NodeSwitchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val noop = LinkOpener { }

    private fun form(node: String, field: String) = CommandStep(node, "s-$node", CmdStatus.EXECUTING,
        DataForm("form", "Title $node", listOf("x"), listOf(FormField(field, FieldType.TEXT_SINGLE, "Label $field", required = false))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
    private val formA = form(JmpNodes.PORT_IN, "FieldA")
    private val formB = form("customer_info", "FieldB")

    private var node by mutableStateOf(JmpNodes.PORT_IN)
    private val calls = ArrayList<String>()
    private val gateA = CompletableDeferred<Unit>()
    @Volatile private var failA = false

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun pump(ms: Long = 300L) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); rule.waitForIdle() }
    private fun settle() { repeat(3) { pump(300L); rule.mainClock.advanceTimeBy(300) } }

    private fun start() {
        rule.setContent { KeylineTheme {
            val n = node
            JmpCommandScreen("Command", n, { _, _, _ ->
                calls += n
                if (n == JmpNodes.PORT_IN) { gateA.await(); if (failA) throw java.io.IOException("lost") }
                if (n == JmpNodes.PORT_IN) formA else formB
            }, {}, noop, ready = true)
        } }
    }

    @Test fun switching_node_during_a_request_loads_the_new_node_and_ignores_the_old_reply() {
        start(); settle()
        assertEquals(listOf(JmpNodes.PORT_IN), calls)
        assertTrue("first node is still loading", shown("kl-jmp-loading"))
        node = "customer_info"; settle()
        rule.waitUntil(5_000) { shown("kl-jmp-f-FieldB") }
        assertEquals("the new node loads once, even though the first request is still out", listOf(JmpNodes.PORT_IN, "customer_info"), calls)
        gateA.complete(Unit); settle()
        assertTrue("new node's form stays", shown("kl-jmp-f-FieldB"))
        assertFalse("the old node's form never shows", shown("kl-jmp-f-FieldA"))
        assertFalse(shown("kl-jmp-error"))
    }

    @Test fun an_old_nodes_failure_does_not_show_an_error_on_the_new_node() {
        failA = true
        start(); settle()
        node = "customer_info"; settle()
        rule.waitUntil(5_000) { shown("kl-jmp-f-FieldB") }
        gateA.complete(Unit); settle()
        assertTrue(shown("kl-jmp-f-FieldB"))
        assertFalse("no error from the old node", shown("kl-jmp-error"))
        assertEquals(listOf(JmpNodes.PORT_IN, "customer_info"), calls)
    }
}
