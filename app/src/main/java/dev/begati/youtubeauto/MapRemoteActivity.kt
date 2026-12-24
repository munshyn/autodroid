package dev.begati.youtubeauto

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Phone remote for the map on the car screen: show or hide it, send a route, start, stop, centre, zoom and its look. */
@Suppress("DEPRECATION")
class MapRemoteActivity : Activity() {
    private var note: TextView? = null
    private var live = emptyList<View>()
    private val tick = object : Runnable {
        override fun run() {
            val on = carLink?.shownMap != null
            live.forEach { it.isEnabled = on }
            note?.setText(if (carPlaying()) R.string.map_hint else R.string.map_no_car)
            note?.postDelayed(this, 1000)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = locationAnswered()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.map_title)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        if (savedInstanceState == null && !hasLocation(this)) requestLocation()
        fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
        val p = prefs(this)
        val gap = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) }
        fun button(text: CharSequence, act: MapPane.() -> Unit) = Button(this).apply {
            this.text = text
            setOnClickListener { carLink?.shownMap?.act() }
        }
        val where = EditText(this).apply {
            setHint(R.string.map_where)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        fun go() {
            val to = where.text.toString().trim()
            if (to.isEmpty()) return
            sendPlace(this, to)
            android.widget.Toast.makeText(this, if (carPlaying()) R.string.map_sent else R.string.map_saved, android.widget.Toast.LENGTH_SHORT).show()
        }
        where.setOnEditorActionListener { _, _, _ -> go(); true }
        val drive = listOf(button(getString(R.string.map_start)) { drive(true) }, button(getString(R.string.map_stop)) { drive(false) })
        val move = listOf(button("\u2212") { zoom(0.5f) }, button(getString(R.string.map_center)) { recenter() }, button("+") { zoom(2f) })
        live = drive + move
        fun row(views: List<View>) = LinearLayout(this).apply { views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) } }
        setContentView(ScrollView(this).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(20), dp(20), dp(20))
                addView(Switch(context).apply {
                    setText(R.string.map_show)
                    textSize = 18f
                    minHeight = dp(48)
                    isChecked = p.getBoolean("mapSplit", false)
                    setOnCheckedChangeListener { _, on -> p.edit().putBoolean("mapSplit", on).apply() }
                })
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(where, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(Button(context).apply { setText(R.string.map_go); setOnClickListener { go() } })
                }, gap)
                addView(TextView(context).also { note = it })
                addView(row(drive), gap)
                addView(row(move))
                addView(TextView(context).apply { setText(R.string.map_look); textSize = 16f }, gap)
                addView(RadioGroup(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    MAP_LOOK.options.entries.forEachIndexed { i, (key, label) ->
                        addView(RadioButton(context).apply { id = i + 1; setText(label); minHeight = dp(48); setPadding(0, 0, dp(16), 0) })
                        if (key == choice(p, MAP_LOOK)) check(i + 1)
                    }
                    setOnCheckedChangeListener { _, id -> setChoice(p, MAP_LOOK, MAP_LOOK.options.keys.elementAt(id - 1)) }
                })
            })
        })
    }

    override fun onResume() { super.onResume(); note?.post(tick) }
    override fun onPause() { super.onPause(); note?.removeCallbacks(tick) }
    override fun onNavigateUp(): Boolean { finish(); return true }
}
