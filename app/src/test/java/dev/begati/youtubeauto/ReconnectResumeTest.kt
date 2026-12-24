package dev.begati.youtubeauto

import androidx.car.app.connection.CarConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// spec reconnect-resume
class ReconnectResumeTest {
    private val watch = "https://m.youtube.com/watch?v=abcdefghijk"
    private val disconnected = CarConnection.CONNECTION_TYPE_NOT_CONNECTED

    @Before
    fun playing() {
        pageUrl = watch
        resumeAt = "abcdefghijk" to 95
        pendingUrl = null
    }

    @Test
    fun `RRES-01 the option exists and is off by default`() {
        val f = FLAGS.single { it.key == "resumeOnReconnect" }
        assertEquals(R.string.flag_resume_on_reconnect, f.title)
        assertFalse(f.default)
        assertFalse(flag(MemoryPrefs(), "resumeOnReconnect"))
    }

    @Test
    fun `RRES-02 off, a disconnect forgets the page and the position`() {
        val prefs = MemoryPrefs()
        onCarConnection(disconnected, flag(prefs, "resumeOnReconnect"))
        assertEquals("", pageUrl)
        assertNull(resumeAt)
        assertEquals("https://m.youtube.com", withResume(startUrl(prefs, pageUrl), resumeAt))
    }

    @Test
    fun `RRES-03 on, a disconnect keeps the page and the position`() {
        val prefs = MemoryPrefs().also { setFlag(it, "resumeOnReconnect", true) }
        onCarConnection(disconnected, flag(prefs, "resumeOnReconnect"))
        assertEquals(watch, pageUrl)
        assertEquals("abcdefghijk" to 95, resumeAt)
    }

    @Test
    fun `RRES-04 on, the car opens the previous video at its position`() {
        val prefs = MemoryPrefs().also { setFlag(it, "resumeOnReconnect", true) }
        setChoice(prefs, HOME_PAGE, "https://m.youtube.com/feed/subscriptions")
        onCarConnection(disconnected, flag(prefs, "resumeOnReconnect"))
        assertEquals("$watch&t=95s", withResume(startUrl(prefs, pageUrl), resumeAt))
    }

    @Test
    fun `RRES-07 the value at the disconnect decides`() {
        val prefs = MemoryPrefs().also { setFlag(it, "resumeOnReconnect", true) }
        onCarConnection(disconnected, flag(prefs, "resumeOnReconnect"))
        assertEquals(watch, pageUrl)
        setFlag(prefs, "resumeOnReconnect", false)
        onCarConnection(disconnected, flag(prefs, "resumeOnReconnect"))
        assertEquals("", pageUrl)
        assertNull(resumeAt)
    }

    @Test
    fun `RRES-05 the phone row reads the spec's words in Portuguese`() {
        val pt = java.io.File("src/main/res/values-pt/strings.xml").readText()
        assertTrue(pt.contains("""<string name="flag_resume_on_reconnect">Continuar vídeo ao reconectar</string>"""))
        assertTrue(pt.contains("""<string name="summary_resume_on_reconnect">Ao ligar o carro de novo, volta no vídeo de onde parou. Desligado, abre a página inicial.</string>"""))
    }
}
