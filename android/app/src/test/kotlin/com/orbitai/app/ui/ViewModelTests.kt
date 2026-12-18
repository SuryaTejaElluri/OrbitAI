package com.orbitai.app.ui

import com.orbitai.app.data.AuthRepository
import com.orbitai.app.data.ChatRepository
import com.orbitai.app.data.auth.InMemoryTokenStore
import com.orbitai.app.data.auth.Session
import com.orbitai.app.ui.assistant.AssistantViewModel
import com.orbitai.app.ui.assistant.relativeTime
import com.orbitai.app.ui.auth.AuthMode
import com.orbitai.app.ui.auth.AuthViewModel
import java.time.OffsetDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTests {
  private val api = FakeOrbitApi()

  @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  // --- Assistant ---

  @Test
  fun `sending a message shows both sides and remembers the conversation`() {
    val vm = AssistantViewModel(ChatRepository(api), conversationId = null)
    vm.setInput("  Plan my day  ")
    vm.send()

    val s = vm.state.value
    assertEquals(listOf("Plan my day", "Echo: Plan my day"), s.messages.map { it.content })
    assertEquals("conv-1", s.conversationId)
    assertEquals("", s.input)
    assertFalse(s.sending)

    vm.send("Next")
    assertEquals("conv-1", api.chatRequests.last().conversationId)
  }

  @Test
  fun `a failed send removes the message and gives the text back`() {
    val vm = AssistantViewModel(ChatRepository(api), conversationId = null)
    api.failNextChat = FakeOrbitApi.offline()
    vm.send("Hello")

    val s = vm.state.value
    assertTrue(s.messages.isEmpty())
    assertEquals("Hello", s.input)
    assertNotNull(s.error)
    assertFalse(s.sending)
  }

  @Test
  fun `blank messages are ignored`() {
    val vm = AssistantViewModel(ChatRepository(api), conversationId = null)
    vm.send("   ")
    assertTrue(api.chatRequests.isEmpty())
  }

  @Test
  fun `opening an existing conversation loads its messages`() {
    val vm = AssistantViewModel(ChatRepository(api), conversationId = "c42")
    assertEquals("Earlier chat", vm.state.value.title)
    assertEquals(1, vm.state.value.messages.size)
  }

  // --- Auth ---

  @Test
  fun `sign-in validates before calling the server`() {
    val store = InMemoryTokenStore()
    val vm = AuthViewModel(AuthRepository(api, store))
    vm.setEmail("not-an-email")
    vm.submit()
    assertNotNull(vm.state.value.emailError)
    assertNotNull(vm.state.value.passwordError)
    assertNull(store.current())
  }

  @Test
  fun `registering requires 8 characters`() {
    val vm = AuthViewModel(AuthRepository(api, InMemoryTokenStore()))
    vm.setMode(AuthMode.Register)
    vm.setEmail("ada@example.com")
    vm.setPassword("short")
    vm.submit()
    assertEquals("Use at least 8 characters.", vm.state.value.passwordError)
  }

  @Test
  fun `successful sign-in stores the session and resets the form`() {
    val store = InMemoryTokenStore()
    api.loginResult = { com.orbitai.app.data.api.TokenPair("acc", "ref") }
    val vm = AuthViewModel(AuthRepository(api, store))
    vm.setEmail("ada@example.com")
    vm.setPassword("correct-horse")
    vm.submit()

    assertEquals(Session("acc", "ref"), store.current())
    assertFalse(vm.state.value.busy)
    assertEquals("", vm.state.value.password)
  }

  // --- Formatting ---

  @Test
  fun `relative time`() {
    val now = OffsetDateTime.parse("2026-12-18T12:00:00Z")
    assertEquals("just now", relativeTime("2026-12-18T11:59:40.123456Z", now))
    assertEquals("5 min ago", relativeTime("2026-12-18T11:55:00Z", now))
    assertEquals("3 h ago", relativeTime("2026-12-18T09:00:00Z", now))
    assertEquals("2 d ago", relativeTime("2026-12-16T12:00:00Z", now))
    assertEquals("", relativeTime("garbage", now))
  }
}
