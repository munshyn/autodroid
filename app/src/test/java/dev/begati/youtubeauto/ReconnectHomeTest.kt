package dev.begati.youtubeauto

import androidx.car.app.connection.CarConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

// spec reconnect-home
class ReconnectHomeTest {
    private val watch = "https://m.youtube.com/watch?v=abcdefghijk"

    @Before
    fun playing() {
        pageUrl = watch
        resumeAt = "abcdefghijk" to 95
        pendingUrl = null
    }

    @Test
    fun `RCON-01 a disconnect forgets the car page and the saved position`() {
        onCarConnection(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        assertEquals("", pageUrl)
        assertNull(resumeAt)
    }

    @Test
    fun `RCON-02 after a disconnect the car opens the chosen home page`() {
        val prefs = MemoryPrefs()
        setChoice(prefs, HOME_PAGE, "https://m.youtube.com/feed/subscriptions")
        onCarConnection(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        assertEquals("https://m.youtube.com/feed/subscriptions", startUrl(prefs, pageUrl))
        assertEquals("https://m.youtube.com/feed/subscriptions", withResume(startUrl(prefs, pageUrl), resumeAt))
    }

    @Test
    fun `RCON-04 a connected type keeps the car page and the saved position`() {
        for (type in listOf(CarConnection.CONNECTION_TYPE_PROJECTION, CarConnection.CONNECTION_TYPE_NATIVE)) {
            onCarConnection(type)
            assertEquals(watch, pageUrl)
            assertEquals("abcdefghijk" to 95, resumeAt)
            assertEquals("$watch&t=95s", withResume(startUrl(MemoryPrefs(), pageUrl), resumeAt))
        }
    }

    @Test
    fun `RCON-06 a video asked for with no car screen survives a disconnect`() {
        val asked = "https://m.youtube.com/watch?v=zzzzzzzzzzz"
        pendingUrl = asked
        onCarConnection(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        assertEquals(asked, pendingUrl)
        // YoutubeScreen's init: the pending video wins over the forgotten page
        assertEquals(asked, startUrl(MemoryPrefs(), pendingUrl ?: pageUrl))
        pendingUrl = null
    }
}
