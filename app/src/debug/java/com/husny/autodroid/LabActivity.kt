package com.husny.autodroid

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.webkit.WebView
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry

/**
 * Debug only: the car screen without a car, drawn on this activity's surface; taps and drags go to it as the host's.
 * adb: `am start -n com.husny.autodroid/com.husny.autodroid.LabActivity --es url <page>`, then `--es act map:1` presses
 * the side strip's second button (`top:0` the top strip's first) and `--es to "Senai Airport"` asks the map for a route.
 */
class LabActivity : Activity() {
    private lateinit var screen: YoutubeScreen
    private fun private(name: String) = YoutubeScreen::class.java.getDeclaredField(name).apply { isAccessible = true }.get(screen)

    @SuppressLint("ClickableViewAccessibility", "RestrictedApi")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(true)
        intent.getStringExtra("url")?.let { pageUrl = it }
        if (intent.hasExtra("split")) prefs(this).edit().putBoolean("mapSplit", intent.getBooleanExtra("split", false)).commit()
        val car = TestCarContext.createCarContext(this)
        androidx.car.app.CarContext::class.java.getDeclaredField("mCarAppApiLevel").apply { isAccessible = true }.setInt(car, 6)
        screen = YoutubeScreen(car)
        car.getCarService(androidx.car.app.ScreenManager::class.java).push(screen)
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent) = true.also { screen.onClick(e.x, e.y) }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float) = true.also { screen.onScroll(dx, dy) }
        })
        setContentView(SurfaceView(this).apply {
            setOnTouchListener { _, e -> gestures.onTouchEvent(e) }
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceDestroyed(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {
                    screen.onSurfaceAvailable(SurfaceContainer(h.surface, w, hh, 160))
                    screen.onStableAreaChanged(Rect(12, 12, w - 12, hh - 12))
                    screen.onVisibleAreaChanged(Rect(12, 12, w - 12, hh - 12))
                }
            })
        })
        (screen.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.RESUMED
    }

    override fun onNewIntent(intent: Intent) {
        intent.getStringExtra("to")?.let { (private("map") as MapPane?)?.directions(it) }
        intent.getStringExtra("turn")?.let { navFeed.post("lab", NavInstruction("300 m", it, app = "com.google.android.apps.maps")); onNavChanged?.invoke() }
        Log.i("Lab", "top: ${screen.screenManager.top.javaClass.simpleName}")
        val (strip, i) = intent.getStringExtra("act")?.split(":") ?: return
        val t = screen.onGetTemplate() as NavigationTemplate
        val actions = (if (strip == "map") t.mapActionStrip!! else t.actionStrip!!).actions
        Log.i("Lab", "$strip has ${actions.size}")
        (actions[i.toInt()] as Action).onClickDelegate!!.sendClick(object : androidx.car.app.OnDoneCallback {})
    }
}
