package com.husny.autodroid

import android.app.Activity
import android.content.ComponentName
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Debug only: Android Auto's media card drawn by hand, from what MediaService and its session say (the emulator has no
 * Android Auto). `--es play <media id>` asks for a video or song, as a tap in the car's list does; `--es cmd play|pause|next`.
 */
class CardLabActivity : Activity() {
    private var browser: MediaBrowser? = null
    private var car: MediaController? = null
    private val title by lazy { text(26f, Color.WHITE) }
    private val artist by lazy { text(18f, 0xFFB9C0C8.toInt()) }
    private val state by lazy { text(13f, 0xFF8E959C.toInt()) }
    private val art by lazy { ImageView(this) }

    private fun text(size: Float, c: Int) = TextView(this).apply { textSize = size; setTextColor(c); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        setContentView(LinearLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            setPadding(px(10), px(34), px(10), px(24))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                setPadding(px(18), px(16), px(18), px(16))
                background = GradientDrawable().apply { cornerRadius = px(22).toFloat(); setColor(0xFF20242B.toInt()) }
                addView(state)
                addView(art, LinearLayout.LayoutParams(px(120), 0, 1f).apply { topMargin = px(10); bottomMargin = px(10) })
                addView(title)
                addView(artist)
                addView(LinearLayout(context).apply {
                    for ((label, cmd) in listOf("Prev" to "previous", "Play/Pause" to "toggle", "Next" to "next")) addView(text(15f, Color.WHITE).apply {
                        text = label
                        setPadding(px(14), px(12), px(14), px(12))
                        setOnClickListener { command(cmd) }
                    })
                })
            }, LinearLayout.LayoutParams(-1, -1))
        })
        browser = MediaBrowser(this, ComponentName(this, MediaService::class.java), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                car = MediaController(this@CardLabActivity, browser!!.sessionToken).apply {
                    registerCallback(object : MediaController.Callback() {
                        override fun onMetadataChanged(m: MediaMetadata?) = show()
                        override fun onPlaybackStateChanged(s: PlaybackState?) = show()
                    })
                }
                show()
                if (savedInstanceState == null) asked(intent) // not again when the split view resizes it
            }
        }, null).also { it.connect() }
    }

    private fun show() {
        val m = car?.metadata
        title.text = m?.description?.title ?: "Autodroid"
        artist.text = m?.description?.subtitle ?: "Tap to open"
        art.setImageBitmap(m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
        val s = car?.playbackState
        state.text = "Test card \u00b7 " + when (s?.state) {
            PlaybackState.STATE_PLAYING -> "playing"
            PlaybackState.STATE_BUFFERING -> "loading"
            PlaybackState.STATE_ERROR -> s.errorMessage
            else -> "paused"
        }
        Log.i("CardLab", "${state.text} | ${title.text} | ${artist.text}")
    }

    private fun command(c: String?) {
        val t = car?.transportControls ?: return
        when (c) {
            "maps" -> startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:1.4927,103.7414?z=15"))
                .setPackage("com.google.android.apps.maps").addFlags(android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            "play" -> t.play()
            "pause" -> t.pause()
            "next" -> t.skipToNext()
            "previous" -> t.skipToPrevious()
            "toggle" -> if (car?.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
        }
    }

    private fun asked(i: android.content.Intent) {
        i.getStringExtra("play")?.let { car?.transportControls?.playFromMediaId(it, null) }
        command(i.getStringExtra("cmd"))
    }

    override fun onNewIntent(intent: android.content.Intent) = asked(intent)
    override fun onDestroy() { browser?.disconnect(); super.onDestroy() }
}
