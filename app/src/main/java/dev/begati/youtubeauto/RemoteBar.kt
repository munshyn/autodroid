package dev.begati.youtubeauto

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.view.View

// Playback time on the phone bar: m:ss, or h:mm:ss from one hour on.
internal fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * Phone remote bar under the page: the car's video (art, title, channel), play/pause, previous, next and a seek bar,
 * all through [car], the shared media session. Hidden until the session has a video or a pending one.
 */
internal class RemoteBar(ctx: Context, private val car: MediaController) : android.widget.LinearLayout(ctx) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val art = android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
    private val title = text(16f)
    private val channel = text(13f).apply { alpha = 0.7f }
    private val playPause = button(R.drawable.ic_play_arrow, R.string.play) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val position = text(12f)
    private val duration = text(12f)
    private val controls = android.widget.LinearLayout(ctx).apply {
        addView(button(R.drawable.ic_skip_previous, R.string.previous) { car.transportControls.skipToPrevious() })
        addView(playPause)
        addView(button(R.drawable.ic_skip_next, R.string.next) { car.transportControls.skipToNext() })
        addView(button(R.drawable.ic_tune, R.string.playback_options) { showMenu(this) })
    }
    private var dragging = false
    private val seek = android.widget.SeekBar(ctx).apply {
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) position.text = clock(p.toLong())
            }
            override fun onStartTrackingTouch(b: android.widget.SeekBar) { dragging = true }
            override fun onStopTrackingTouch(b: android.widget.SeekBar) {
                dragging = false
                car.transportControls.seekTo(b.progress * 1000L)
            }
        })
    }
    // -10 s and +10 s sit at the ends of the time row: the top row has no room left on narrow phones.
    private val rewind = button(R.drawable.ic_replay_10, R.string.rewind_10) { car.transportControls.sendCustomAction(REWIND, null) }
    private val forward = button(R.drawable.ic_forward_10, R.string.forward_10) { car.transportControls.sendCustomAction(FORWARD, null) }
    private val timeRow = android.widget.LinearLayout(ctx).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(rewind)
        addView(position)
        addView(seek, LayoutParams(0, -2, 1f))
        addView(duration)
        addView(forward)
    }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(s: PlaybackState?) = update()
    }
    private var carOpen = carPlaying()
    private val tick = object : Runnable {
        override fun run() {
            if (carPlaying() != carOpen) update() // the car player came or went: no session event for that
            updateTime()
            handler.postDelayed(this, 1000)
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(0xFF1F1F1F.toInt())
        setPadding(dp(12), dp(8), dp(4), dp(4))
        addView(android.widget.LinearLayout(ctx).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(art, LayoutParams(dp(64), dp(36)))
            addView(android.widget.LinearLayout(ctx).apply {
                orientation = VERTICAL
                setPadding(dp(10), 0, dp(4), 0)
                addView(title)
                addView(channel)
            }, LayoutParams(0, -2, 1f))
            addView(controls)
        })
        addView(timeRow)
        car.registerCallback(callback, handler)
        update()
        handler.post(tick)
    }

    fun release() {
        handler.removeCallbacks(tick)
        car.unregisterCallback(callback)
    }

    // Proporção (cycles and saves, like the car button), Qualidade and Velocidade (saved, then pushed to the car video).
    private fun showMenu(anchor: View) {
        val ctx = context
        android.widget.PopupMenu(ctx, anchor).apply {
            menu.add(ctx.getString(R.string.aspect_value, ctx.label(ASPECT, choice(prefs(ctx), ASPECT)))).setOnMenuItemClickListener {
                android.widget.Toast.makeText(ctx, ctx.getString(R.string.aspect_value, cycleAspect(ctx)), android.widget.Toast.LENGTH_SHORT).show()
                true
            }
            for (c in listOf(QUALITY, SPEED)) {
                val sub = menu.addSubMenu(ctx.getString(c.title) + ": " + ctx.label(c, choice(prefs(ctx), c)))
                c.options.forEach { (key, label) ->
                    sub.add(label).setOnMenuItemClickListener {
                        setChoice(prefs(ctx), c, key)
                        carLink?.applyPlayback()
                        true
                    }
                }
            }
            show()
        }
    }

    private fun text(size: Float) = android.widget.TextView(context).apply {
        textSize = size
        setTextColor(android.graphics.Color.WHITE)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    // 48 dp touch target, system ripple, and a spoken [label].
    private fun button(icon: Int, label: Int, onClick: () -> Unit) = android.widget.ImageButton(context).apply {
        setImageResource(icon)
        contentDescription = context.getString(label)
        setBackgroundResource(context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).run {
            getResourceId(0, 0).also { recycle() }
        })
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
        setOnClickListener { onClick() }
    }

    private fun update() {
        val m = car.metadata
        val s = car.playbackState
        // A video sent while no car screen is alive leaves only the session's error message ("Abra o Autodroid...").
        val pending = s?.state == PlaybackState.STATE_ERROR
        carOpen = carPlaying()
        // Nothing to control and no car screen: say where videos play, since the phone never plays them.
        val notice = !pending && m == null && !carOpen
        visibility = if (m != null || pending || notice) VISIBLE else GONE
        title.text = when {
            pending -> s?.errorMessage
            notice -> context.getString(R.string.phone_notice)
            else -> m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        }
        title.maxLines = if (pending) 4 else if (notice) 2 else 1 // pending: the steps to show the car screen
        channel.text = if (pending || notice) "" else m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        art.setImageBitmap(if (pending || notice) null else m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
        // Only a message: nothing to play, pause or seek yet.
        val message = if (pending || notice) GONE else VISIBLE
        art.visibility = message
        controls.visibility = message
        timeRow.visibility = message
        val isPlaying = s?.state == PlaybackState.STATE_PLAYING
        playPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        playPause.contentDescription = context.getString(if (isPlaying) R.string.pause else R.string.play)
        val d = (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000
        seek.max = d.toInt()
        // No duration yet (new video, ad, live): a touch would seek the car to 0.
        seek.isEnabled = d > 0 && carOpen
        rewind.isEnabled = carOpen
        forward.isEnabled = carOpen
        // Metadata from earlier but no car player now: nothing would answer the buttons.
        controls.alpha = if (carOpen) 1f else 0.4f
        for (i in 0 until controls.childCount) controls.getChildAt(i).isEnabled = carOpen
        if (!carOpen && !pending && m != null) channel.text = context.getString(R.string.open_car_to_control)
        duration.text = clock(d)
        updateTime()
    }

    // Position extrapolated from the last report, so the bar moves every second between the car's 500 ms reports.
    private fun updateTime() {
        val s = car.playbackState ?: return
        if (dragging || s.position < 0) return
        val elapsed = if (s.state == PlaybackState.STATE_PLAYING) android.os.SystemClock.elapsedRealtime() - s.lastPositionUpdateTime else 0
        val max = seek.max.toLong()
        // Clamped: the state stays PLAYING through ads, while time reports stop.
        val seconds = ((s.position + elapsed * s.playbackSpeed).toLong() / 1000).let { if (max > 0) it.coerceAtMost(max) else it }
        seek.progress = seconds.toInt()
        position.text = clock(seconds)
    }
}
