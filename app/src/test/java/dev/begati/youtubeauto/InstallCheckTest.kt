package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** INST-01..06 (spec install-check). */
class InstallCheckTest {
    @Test
    fun `INST-01 warns when the installer is not the Play Store`() {
        assertTrue(installWarning(null, updatedAt = 100, ignoredAt = 0)) // adb install
        assertTrue(installWarning("com.google.android.packageinstaller", updatedAt = 100, ignoredAt = 0)) // APK opened
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0)) // KingInstaller / Play
    }

    @Test
    fun `INST-02 the button opens KingInstaller or its download page`() {
        assertEquals(KingAction.OPEN, kingAction(kingInstalled = true))
        assertEquals(KingAction.DOWNLOAD, kingAction(kingInstalled = false))
        assertEquals("https://github.com/fcaronte/KingInstaller/releases", KING_RELEASES)
        assertEquals("com.example.kinginstaller", KING_PACKAGE)
    }

    @Test
    fun `INST-03 notifies only when Android Auto connects with a warning`() {
        assertTrue(notifyInstall("com.google.android.projection.gearhead", warning = true))
        assertFalse(notifyInstall("com.google.android.projection.gearhead", warning = false))
        assertFalse(notifyInstall("com.android.systemui", warning = true)) // another media client
    }

    @Test
    fun `INST-06 ignoring hides the warning until the app is installed again`() {
        assertFalse(installWarning(null, updatedAt = 100, ignoredAt = 100))
        assertTrue(installWarning(null, updatedAt = 200, ignoredAt = 100)) // installed again, still wrong
    }

    @Test
    fun `INST-07 a car session notifies on a wrong install, at most once per 10 minutes`() {
        assertTrue(notifyOnSession(warning = true))
        assertFalse(notifyOnSession(warning = false))
        assertTrue(notifyDue(now = 1_000_000, last = Long.MIN_VALUE / 2)) // first time in the process
        assertFalse(notifyDue(now = 1_599_999, last = 1_000_000))
        assertTrue(notifyDue(now = 1_600_000, last = 1_000_000))
    }

    @Test
    fun `INST-08 with KingInstaller on the phone the warning asks for another method`() {
        assertEquals(R.string.install_title_king to R.string.install_text_king, installTexts(kingInstalled = true))
        assertEquals(R.string.install_title to R.string.install_text, installTexts(kingInstalled = false))
    }

    @Test
    fun `INST-09 on a Xiaomi with KingInstaller the warning names the Shizuku method and the Xiaomi options`() {
        assertEquals(R.string.install_title_king to R.string.install_text_king_xiaomi, installTexts(kingInstalled = true, xiaomi = true))
        // Without KingInstaller the first step is still to install with it.
        assertEquals(R.string.install_title to R.string.install_text, installTexts(kingInstalled = false, xiaomi = true))
        assertEquals(R.string.install_title_king to R.string.install_text_king, installTexts(kingInstalled = true, xiaomi = false))
        // Redmi and POCO report Xiaomi; the case varies.
        assertTrue(isXiaomi("Xiaomi"))
        assertTrue(isXiaomi("XIAOMI"))
        assertFalse(isXiaomi("samsung"))
        assertFalse(isXiaomi(null))
    }

    // Spec install-shell: adb install -i com.android.vending records the Play Store as installer and the shell as requester.
    @Test
    fun `SHELL-01 an install requested by the shell warns even with the Play Store as installer`() {
        assertTrue(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0, requester = "com.android.shell"))
        assertTrue(installWarning(null, updatedAt = 100, ignoredAt = 0, requester = "com.android.shell"))
    }

    @Test
    fun `SHELL-02 the shell warning has its own title and text over the KingInstaller and Xiaomi ones`() {
        val shell = R.string.install_title_shell to R.string.install_text_shell
        for (king in listOf(true, false)) for (xiaomi in listOf(true, false))
            assertEquals("king=$king xiaomi=$xiaomi", shell, installTexts(kingInstalled = king, xiaomi = xiaomi, shell = true))
    }

    @Test
    fun `SHELL-03 the Play Store as installer requested by another app does not warn`() {
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0, requester = "com.example.kinginstaller"))
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0, requester = "com.android.vending"))
        // KingInstaller's Shizuku method opens the system package installer as the shell, so the installer's session is
        // the requester (its own check rejects only com.android.shell): the Xiaomi install that worked in #15 stays quiet.
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0, requester = "com.google.android.packageinstaller"))
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0, requester = "com.android.packageinstaller"))
    }

    @Test
    fun `SHELL-04 ignoring this install hides the shell warning too`() {
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 100, requester = "com.android.shell"))
        assertTrue(installWarning("com.android.vending", updatedAt = 200, ignoredAt = 100, requester = "com.android.shell"))
    }

    @Test
    fun `SHELL-05 with no requester known only the installer counts`() {
        assertFalse(installWarning("com.android.vending", updatedAt = 100, ignoredAt = 0, requester = null))
        assertTrue(installWarning("com.google.android.packageinstaller", updatedAt = 100, ignoredAt = 0, requester = null))
    }
}
