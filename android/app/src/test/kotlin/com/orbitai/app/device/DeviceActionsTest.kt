package com.orbitai.app.device

import com.orbitai.app.device.ContactRanker.Row
import com.orbitai.app.device.DeviceActions.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatcherTest {
  private val apps =
    listOf(
      AppEntry("YouTube", "com.google.android.youtube"),
      AppEntry("YouTube Music", "com.google.android.apps.youtube.music"),
      AppEntry("Camera", "com.android.camera"),
      AppEntry("Spotify", "com.spotify.music"),
      AppEntry("WhatsApp", "com.whatsapp"),
      AppEntry("Google Maps", "com.google.android.apps.maps"),
    )

  @Test fun exactNameWinsOverLongerOnes() = assertEquals("YouTube", AppMatcher.best("youtube", apps)?.label)

  @Test fun fillerWordsAndCaseAreIgnored() = assertEquals("Camera", AppMatcher.best("the Camera app", apps)?.label)

  @Test fun spacesAndPunctuationDontMatter() = assertEquals("WhatsApp", AppMatcher.best("whats app", apps)?.label)

  @Test fun partOfANameWorks() = assertEquals("Google Maps", AppMatcher.best("maps", apps)?.label)

  @Test fun smallMishearingsAreForgiven() = assertEquals("Spotify", AppMatcher.best("spotifi", apps)?.label)

  @Test fun unknownAppsGiveNothing() = assertNull(AppMatcher.best("netflix", apps))
}

class ContactRankerTest {
  private fun row(id: Long, name: String, number: String, mobile: Boolean = true, primary: Boolean = false, starred: Boolean = false) =
    Row(id, name, number, mobile, primary, starred)

  @Test
  fun firstNameFindsThePersonWithTheirBestNumber() {
    val rows = listOf(row(1, "Priya Sharma", "+91 111", mobile = false), row(1, "Priya Sharma", "+91 222", mobile = true), row(2, "Ravi Kumar", "+91 333"))
    val choices = ContactRanker.rank("Priya", rows)
    assertEquals(1, choices.size)
    assertEquals("+91 222", ContactRanker.single(choices)?.number) // mobile preferred
  }

  @Test
  fun primaryNumberBeatsMobile() {
    val rows = listOf(row(1, "Mom", "+91 444", mobile = true), row(1, "Mom", "+91 555", mobile = false, primary = true))
    assertEquals("+91 555", ContactRanker.single(ContactRanker.rank("mom", rows))?.number)
  }

  @Test
  fun twoPeopleWithTheSameFirstNameIsAmbiguous() {
    val rows = listOf(row(1, "Priya Sharma", "1"), row(2, "Priya Patel", "2"))
    val choices = ContactRanker.rank("priya", rows)
    assertEquals(2, choices.size)
    assertNull(ContactRanker.single(choices)) // the user picks
    assertEquals("Priya Patel", ContactRanker.single(ContactRanker.rank("Priya Patel", rows))?.name)
  }

  @Test
  fun noMatchMeansNoCall() {
    assertEquals(emptyList<ContactRanker.Choice>(), ContactRanker.rank("Arjun", listOf(row(1, "Priya Sharma", "1"))))
  }
}
