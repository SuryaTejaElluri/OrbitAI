package com.orbitai.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private data class FakeNode(
  override val className: String? = "android.widget.TextView",
  override val text: String? = null,
  override val contentDescription: String? = null,
  override val viewId: String? = null,
  override val clickable: Boolean = false,
  override val editable: Boolean = false,
  override val scrollable: Boolean = false,
  override val checkable: Boolean = false,
  override val checked: Boolean = false,
  override val password: Boolean = false,
  override val visible: Boolean = true,
  override val children: List<UiNode> = emptyList(),
) : UiNode

class ScreenSerializerTest {
  private val whatsappChat =
    FakeNode(
      className = "android.widget.FrameLayout",
      children =
        listOf(
          FakeNode(text = "Priya Sharma", viewId = "com.whatsapp:id/conversation_contact_name"),
          FakeNode(className = "android.widget.LinearLayout", scrollable = true, children = listOf(FakeNode(text = "See you at 5!"))),
          FakeNode(className = "android.widget.EditText", text = "", contentDescription = "Message", editable = true, clickable = true),
          FakeNode(className = "android.widget.ImageButton", contentDescription = "Send", clickable = true, viewId = "com.whatsapp:id/send"),
          FakeNode(className = "android.widget.FrameLayout"), // empty container: skipped
          FakeNode(text = "hidden", visible = false),
          FakeNode(className = "android.widget.EditText", text = "hunter2", editable = true, password = true),
        ),
    )

  @Test
  fun keepsWhatMattersWithStableIds() {
    val snap = ScreenSerializer.flatten("com.whatsapp", whatsappChat)
    val described = snap.elements.map { "${it.id} ${it.role} ${it.label} ${it.flags}" }
    assertEquals(
      listOf(
        "1 text Priya Sharma []",
        "2 list  [scrollable]",
        "3 text See you at 5! []",
        "4 edit Message [clickable, editable]",
        "5 button Send [clickable]",
        "6 edit (password field) [editable]",
      ),
      described,
    )
    assertEquals(6, snap.nodes.size) // every element maps back to its node
  }

  @Test
  fun passwordsAreNeverRevealed() {
    val snap = ScreenSerializer.flatten("app", whatsappChat)
    assertTrue(snap.elements.none { "hunter2" in it.label })
  }

  @Test
  fun bigScreensAreCapped() {
    val many = FakeNode(className = "android.widget.ListView", children = List(500) { FakeNode(text = "row $it", clickable = true) })
    assertEquals(ScreenSerializer.MAX_ELEMENTS, ScreenSerializer.flatten("app", many).elements.size)
  }
}

class AgentSafetyTest {
  @Test
  fun riskyButtonsNeedAYes() {
    listOf("Send", "Post", "Pay ₹500", "Place order", "Delete chat", "Buy now", "Share").forEach { assertTrue(it, AgentSafety.isIrreversible(it)) }
    listOf("Search", "Message", "Play", "Next", "Sender details are hidden").forEach {
      // "Sender" is not the word "send"
      assertFalse(it, AgentSafety.isIrreversible(it))
    }
  }

  @Test
  fun paymentAndPasswordAppsAreBlocked() {
    assertTrue(AgentSafety.isBlockedApp("com.phonepe.app"))
    assertTrue(AgentSafety.isBlockedApp("com.google.android.apps.nbu.paisa.user"))
    assertTrue(AgentSafety.isBlockedApp("com.x8bit.bitwarden"))
    assertFalse(AgentSafety.isBlockedApp("com.whatsapp"))
  }
}

class YesNoTest {
  @Test fun yes() = listOf("Yes", "yeah send it", "Okay go ahead", "haan").forEach { assertEquals(it, true, YesNo.parse(it)) }

  @Test fun no() = listOf("No", "cancel", "don't send it", "wait").forEach { assertEquals(it, false, YesNo.parse(it)) }

  @Test fun unclear() = assertNull(YesNo.parse("what's the weather"))
}

class PhoneControlsTest {
  @Test
  fun clockTimes() {
    assertEquals(6 to 30, PhoneControls.parseClock("06:30"))
    assertEquals(18 to 0, PhoneControls.parseClock("18"))
    assertEquals(7 to 5, PhoneControls.parseClock("0705"))
    assertNull(PhoneControls.parseClock("25:00"))
  }

  @Test
  fun timerLengths() {
    assertEquals(600, PhoneControls.parseSeconds("600"))
    assertEquals(600, PhoneControls.parseSeconds("10 minutes"))
    assertEquals(5400, PhoneControls.parseSeconds("1h 30m"))
    assertNull(PhoneControls.parseSeconds("a while"))
  }

  @Test
  fun whatsAppNeedsTheCountryCode() {
    assertEquals("919876543210", PhoneControls.withCountryCode("09876543210", "IN"))
    assertEquals("919876543210", PhoneControls.withCountryCode("9876543210", "in"))
    assertNull(PhoneControls.withCountryCode("12", "IN"))
  }

  @Test fun onOff() = assertTrue(PhoneControls.isOn("on") && !PhoneControls.isOn("off"))
}

class YouTubeResultsTest {
  @Test
  fun realVideosAreChosenAdsAreSkipped() {
    assertTrue(YouTubeResults.isVideo("TELUGU LOFI Best Playlist - 3 hours - Go to channel - Smile - 90K views - 3 years ago - play video"))
    assertFalse(YouTubeResults.isVideo("Sponsored - Google’s 2026 Year in Search - 3 minutes, 11 seconds - Google - play video"))
    assertFalse(YouTubeResults.isVideo("Lofi beats - Shorts - play video"))
    assertFalse(YouTubeResults.isVideo("90K views. 3 years ago ...more"))
  }
}
