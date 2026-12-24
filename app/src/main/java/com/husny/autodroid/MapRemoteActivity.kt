package com.husny.autodroid

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** The car map's controls full screen, the ones for driving under the thumb (see MapControls). */
class MapRemoteActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var controls: MapControls
    private val tick = object : Runnable {
        override fun run() { controls.show(); handler.postDelayed(this, 500) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = locationAnswered()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && !hasLocation(this)) requestLocation()
        controls = MapControls(this, big = true)
        phoneScreen(R.string.map_title, controls.view)
    }

    override fun onResume() { super.onResume(); tick.run() }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }
}
