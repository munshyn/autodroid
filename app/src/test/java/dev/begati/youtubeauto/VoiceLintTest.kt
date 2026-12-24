package dev.begati.youtubeauto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** VOICE-01..02, LINT-02..03 (spec voice-lint). */
class VoiceLintTest {
    // Each <activity>'s name and its body (self-closing ones have none), from the manifest the app ships.
    // Comments are dropped first, so a comment holding a name proves nothing. Group 2 is the tag's attributes.
    private fun activities() = Regex("""<activity\s+android:name="([^"]+)"([^>]*?)(?<!/)>(.*?)</activity>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(File("src/main/AndroidManifest.xml").readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), ""))
        .associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }

    @Test
    fun `VOICE-01 an activity takes the voice search intent`() {
        val filters = Regex("""<intent-filter>(.*?)</intent-filter>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(activities().getValue(".ShareActivity").second).map { it.groupValues[1] }.toList()
        assertTrue(filters.any {
            """<action android:name="android.media.action.MEDIA_PLAY_FROM_SEARCH" />""" in it &&
                """<category android:name="android.intent.category.DEFAULT" />""" in it
        })
        // Other apps (the assistant) can only reach an exported activity.
        assertTrue("""android:exported="true"""" in activities().getValue(".ShareActivity").first)
    }

    @Test
    fun `VOICE-02 the intent's query is what the session searches, blank when there is none`() {
        assertEquals("lofi beats", voiceQuery("lofi beats"))
        assertEquals("ação & café", voiceQuery("  ação & café "))
        assertEquals("", voiceQuery(null))
        assertEquals("", voiceQuery("   "))
    }


    @Test
    fun `LINT-03 the Android 15 theme keeps the edge-to-edge opt-out`() {
        val v35 = File("src/main/res/values-v35/themes.xml").readText()
        // Both AppThemes extend the one base, so the base's items reach Android 15+ too.
        assertTrue(Regex("""<style name="AppTheme" parent="Base.AppTheme">""").containsMatchIn(v35))
        assertTrue(Regex("""<style name="AppTheme" parent="Base.AppTheme"\s*/>""").containsMatchIn(File("src/main/res/values/themes.xml").readText()))
        assertTrue("Base.AppTheme\"" !in v35.substringBefore("<style name=\"AppTheme\"")) // not redefined in v35
        assertTrue(Regex("""<item name="android:windowOptOutEdgeToEdgeEnforcement">true</item>""").containsMatchIn(v35))
        // The base theme no longer carries it (API 35 attribute, minSdk 29).
        assertTrue("windowOptOutEdgeToEdgeEnforcement" !in File("src/main/res/values/themes.xml").readText())
    }
}
