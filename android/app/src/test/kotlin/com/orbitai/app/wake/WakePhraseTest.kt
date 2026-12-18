package com.orbitai.app.wake

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTest {
  @Test fun finalResultWithThePhrase() = assertTrue(WakePhrase.matches("""{"text": "hey orbit"}"""))

  @Test fun partialResultWithThePhrase() = assertTrue(WakePhrase.matches("""{"partial": "[unk] okay orbit"}"""))

  @Test fun theWordAloneIsNotEnough() = assertFalse(WakePhrase.matches("""{"text": "orbit"}"""))

  @Test fun otherSpeechIsIgnored() = assertFalse(WakePhrase.matches("""{"text": "[unk] [unk]"}"""))

  @Test fun brokenJsonIsIgnored() = assertFalse(WakePhrase.matches("not json"))
}
