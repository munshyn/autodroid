package com.husny.autodroid

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TurnsTest {
    private val maps = "com.google.android.apps.maps"

    @After fun forget() = Turns.clear()

    @Test fun theNotificationOfARoute() {
        assertEquals(Turn("300 m", "Turn left"), turn(maps, "navigation", " 300 m ", "Turn left"))
        assertEquals(Turn("¼ mi", "Keep right"), turn("com.waze", "navigation", "¼ mi", "Keep right"))
        assertEquals(Turn("", "Head north, Jalan Tun"), turn(maps, "navigation", "Head north", "Jalan Tun"))
        assertEquals("a street that begins with a number", Turn("", "25th of April Street, Turn"), turn(maps, "navigation", "25th of April Street", "Turn"))
        assertNull(turn(maps, "navigation", null, " "))
        assertNull(turn(maps, "transport", "300 m", "Turn left"))
        assertNull(turn("com.example", "navigation", "300 m", "Turn left"))
    }

    @Test fun theLastAppToSpeakCounts() {
        Turns.set("a", Turn("1", "A")); Turns.set("b", Turn("2", "B")); Turns.set("a", Turn("3", "A"))
        assertEquals("3", Turns.now?.far)
        Turns.set("a", null)
        assertEquals("2", Turns.now?.far)
    }

    @Test fun theWordsTellTheTurn() {
        val said = mapOf(
            "Turn left onto Main St" to Way.LEFT, "Vire à direita na Rua do Retorno" to Way.RIGHT, "Keep left, then turn right" to Way.KEEP_LEFT, "Take exit 12 on the right" to Way.KEEP_RIGHT,
            "At the roundabout, take the 2nd exit" to Way.ROUNDABOUT, "Make a U-turn" to Way.BACK, "You have arrived" to Way.ARRIVE, "Continue on Brighton Road" to Way.STRAIGHT,
            "Tourner à gauche" to Way.LEFT, "Gira a la derecha" to Way.RIGHT, "Svolta a sinistra" to Way.LEFT, "Поверните налево" to Way.LEFT, "На кольце второй съезд" to Way.ROUNDABOUT,
            "Объезд вокруг квартала" to Way.STRAIGHT, "انعطف يمينًا" to Way.RIGHT, "Faça o retorno" to Way.BACK, "" to Way.STRAIGHT,
        )
        for ((words, way) in said) assertEquals(words, way, Way.of(words))
    }
}
