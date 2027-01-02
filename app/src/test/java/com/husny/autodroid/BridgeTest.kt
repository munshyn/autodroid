package com.husny.autodroid

import android.webkit.JavascriptInterface
import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeTest {
    private fun of(name: String) = Class.forName("com.husny.autodroid.$name\$Bridge").declaredMethods
        .filter { it.isAnnotationPresent(JavascriptInterface::class.java) }.associate { it.name to it.parameterCount }

    /** The page's script calls both alike, with a screen or without; a call with other arguments fails, and all after it is lost. */
    @Test fun `both players answer the music page alike`() {
        val car = of("CarPage")
        val behind = of("CardPlayer")
        assertEquals(behind, car.filterKeys(behind::containsKey))
        assertEquals(emptyList<String>(), listOf("options", "playing", "song", "words", "view", "noOther", "ready", "list", "refused") - behind.keys)
    }
}
