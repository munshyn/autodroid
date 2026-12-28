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
import androidx.car.app.CarContext
import androidx.car.app.OnDoneCallback
import androidx.car.app.ScreenManager
import androidx.car.app.SurfaceContainer
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry

/**
 * Debug only: the car's screen on the phone, for a computer to press (adb): `--es url <page>` starts it, `--es act map:1` presses the second
 * button at the side (`top:0` the first one above), `--es area 468,372` puts another app beside it.
 */
class LabActivity : Activity() {
    private lateinit var screen: CarScreen
    private lateinit var host: TestCarContext
    private fun life(s: Lifecycle.State) { (screen.lifecycle as LifecycleRegistry).currentState = s }
    private fun leave() = Car.connection(false, Settings.on(this, "resumeOnReconnect"))

    @SuppressLint("ClickableViewAccessibility", "RestrictedApi")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        WebView.setWebContentsDebuggingEnabled(true)
        Car.pretend()
        Car.session(this)
        if (intent.getBooleanExtra("leave", false)) { leave(); return finish() }
        if (intent.getBooleanExtra("connect", false)) { Car.connection(true, false); return finish() }
        if (intent.getBooleanExtra("carOnly", false)) return finish() // a car that doesn't show the app
        intent.getStringExtra("url")?.let { Car.url = it }
        val car = TestCarContext.createCarContext(this)
        host = car
        CarContext::class.java.getDeclaredField("mCarAppApiLevel").apply { isAccessible = true }.setInt(car, 6)
        screen = CarScreen(car)
        car.getCarService(ScreenManager::class.java).push(screen)
        val fingers = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent) = true.also { screen.onClick(e.x, e.y) }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float) = true.also { screen.onScroll(dx, dy) }
        })
        setContentView(SurfaceView(this).apply {
            setOnTouchListener { _, e -> fingers.onTouchEvent(e) }
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceDestroyed(h: SurfaceHolder) = screen.onSurfaceDestroyed(SurfaceContainer(h.surface, 0, 0, 160))
                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, high: Int) {
                    screen.onSurfaceAvailable(SurfaceContainer(h.surface, w, high, 160))
                    val all = Rect(12, 12, w - 12, high - 12)
                    screen.onStableAreaChanged(all)
                    screen.onVisibleAreaChanged(all)
                }
            })
        })
        life(Lifecycle.State.RESUMED)
    }

    override fun onNewIntent(intent: Intent) {
        if (intent.getBooleanExtra("close", false)) { life(Lifecycle.State.DESTROYED); return finish() }
        if (intent.getBooleanExtra("leave", false)) leave()
        intent.getStringExtra("area")?.split(",")?.map(String::toInt)?.let { (r, b) -> screen.onVisibleAreaChanged(Rect(12, 12, r, b)) }
        intent.getStringExtra("twice")?.split(",")?.map(String::toFloat)?.let { (x, y) -> screen.onScale(x, y, 2f) }
        intent.getStringExtra("update")?.let { Update.tell(this, Update.Release(it, "https://github.com/munshyn/autodroid/releases/")) }
        intent.getStringExtra("gallery")?.split(",")?.map(android.net.Uri::parse)?.let {
            startActivity(Intent(this, ShareActivity::class.java).setAction(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(it)))
        }
        // The card as Android Auto gets it.
        if (intent.getBooleanExtra("card", false)) android.media.session.MediaController(this, Car.session(this).sessionToken).metadata?.let { m ->
            Log.i("Lab", "card: ${m.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)} / ${m.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)}")
            m.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)?.let { b -> openFileOutput("card.png", 0).use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        }
        // Two fingers on the phone's trackpad, which adb hasn't got.
        intent.getStringExtra("wheel")?.split(",")?.map(String::toFloat)?.let { (x, y) -> repeat(10) { Car.screen?.site?.pointer?.scroll(x / 10, y / 10) } }
        Log.i("Lab", "asked of the car: ${host.startCarAppIntents}")
        val top = screen.screenManager.top
        Log.i("Lab", "top: ${top.javaClass.simpleName}")
        if (top !== screen) runCatching { Log.i("Lab", "rows: " + (top.onGetTemplate() as? androidx.car.app.model.ListTemplate)?.singleList?.items?.joinToString { "${(it as androidx.car.app.model.Row).title} ${it.texts}" }) }.onFailure { Log.e("Lab", "template", it) }
        (top as? TypeScreen)?.onGetTemplate()?.let { t ->
            Log.i("Lab", "keyboard: ${t.searchHint} [${t.initialSearchText}]")
            intent.getStringExtra("words")?.let { t.searchCallbackDelegate.sendSearchSubmitted(it, object : OnDoneCallback {}) }
        }
        (top as? SearchScreen)?.onGetTemplate()?.let { t -> intent.getStringExtra("words")?.let { t.searchCallbackDelegate.sendSearchSubmitted(it, object : OnDoneCallback {}) } }
        val (strip, i) = intent.getStringExtra("act")?.split(":") ?: return
        val t = screen.onGetTemplate() as NavigationTemplate
        val actions = (if (strip == "map") t.mapActionStrip!! else t.actionStrip!!).actions
        Log.i("Lab", "$strip has ${actions.size}")
        (actions.getOrNull(i.toInt()) ?: return).onClickDelegate!!.sendClick(object : OnDoneCallback {})
    }
}
