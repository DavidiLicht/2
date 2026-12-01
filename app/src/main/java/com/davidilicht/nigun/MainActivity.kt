package com.davidilicht.nigun

import android.Manifest
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.app.AlertDialog
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import android.content.ComponentName
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.*
import android.text.*
import java.util.Locale

data class Track(val id: Long, val title: String, val artist: String, val uri: Uri, val duration: Long, val albumId: Long)

class MainActivity : Activity() {
    private val songs = mutableListOf<Track>()
    private val favorites = mutableSetOf<Long>()
    private var player: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingTrack: Track? = null
    private var current = -1
    private var favoritesOnly = false
    private var query = ""
    private val playlists = linkedMapOf<String, MutableSet<Long>>()
    private var activePlaylist: String? = null
    private var shuffle = false
    private var repeatOne = false
    private lateinit var progressBar: SeekBar
    private lateinit var progressText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val progressUpdater = object : Runnable { override fun run() { updateProgress(); handler.postDelayed(this, 500) } }
    private lateinit var rows: LinearLayout
    private lateinit var nowTitle: TextView
    private lateinit var nowArtist: TextView
    private lateinit var playButton: TextView
    private lateinit var nowArtwork: ImageView

    private val bg = Color.rgb(18, 18, 18)
    private val panel = Color.rgb(36, 36, 36)
    private val green = Color.rgb(30, 215, 96)
    private val white = Color.rgb(245, 245, 245)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(16).toFloat()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 21) window.decorView.systemUiVisibility = 0
        window.navigationBarColor = bg
        favorites.addAll(getSharedPreferences("nigun", MODE_PRIVATE).getStringSet("favorites", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() })
        loadPlaylists()
        buildUi()
        connectPlaybackService()
        requestMusicPermissionOrScan()
    }

    private fun connectPlaybackService() {
        try {
            val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            controllerFuture = future
            future.addListener({
                try {
                    player = future.get()
                    player?.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) {
                                val track = songs.getOrNull(current)
                                if (repeatOne && track != null) {
                                    player?.seekTo(0)
                                    player?.play()
                                } else moveTrack(1)
                            }
                        }
                    })
                    pendingTrack?.let { track -> pendingTrack = null; playTrack(track) }
                } catch (_: Exception) {
                    Toast.makeText(this, "שירות הניגון לא זמין כרגע", Toast.LENGTH_LONG).show()
                }
            }, java.util.concurrent.Executor { command -> handler.post(command) })
        } catch (_: Exception) {
            Toast.makeText(this, "לא ניתן להפעיל את שירות הניגון", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestMusicPermissionOrScan() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 23 || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) scanLibrary()
        else requestPermissions(arrayOf(permission), 8)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(10))
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "הטופ שבמוזיקה"
            textSize = 23f
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(TextView(this).apply {
            text = "⋯"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(white)
            setOnClickListener { showAbout() }
        }, LinearLayout.LayoutParams(dp(42), dp(48)))
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "הספרייה שלך"
            textSize = 27f
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(12))
        })

        val search = EditText(this).apply {
            hint = "מה בא לך לשמוע? חפש שיר או אמן"
            setHintTextColor(Color.rgb(160, 160, 160))
            setTextColor(white)
            textSize = 15f
            setSingleLine(true)
            setPadding(dp(14), 0, dp(14), 0)
            background = shape(panel)
            textDirection = View.TEXT_DIRECTION_RTL
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s.toString()
                renderSongs()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)))

        val tabs = LinearLayout(this).apply {
            setPadding(0, dp(12), 0, dp(12))
        }
        tabs.addView(tab("כל השירים") { favoritesOnly = false; activePlaylist = null; renderSongs() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(tab("♥ מועדפים") { favoritesOnly = true; activePlaylist = null; renderSongs() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(tab("♫ רשימות") { showPlaylists() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(tab("↻") { scanLibrary() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(tabs)

        val scroll = ScrollView(this)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rows)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(10), dp(13), dp(8))
            background = shape(panel)
        }
        val now = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        nowArtwork = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(Color.rgb(50, 50, 50))
            setImageResource(android.R.drawable.ic_media_play)
            contentDescription = "עטיפת השיר המתנגן"
        }
        now.addView(nowArtwork, LinearLayout.LayoutParams(dp(52), dp(52)))
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        nowTitle = TextView(this).apply { text = "בחר שיר להפעלה"; setTextColor(white); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; maxLines = 1 }
        nowArtist = TextView(this).apply { text = "המוזיקה המקומית שלך"; setTextColor(Color.rgb(170, 170, 170)); textSize = 12f; maxLines = 1 }
        labels.addView(nowTitle)
        labels.addView(nowArtist)
        now.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        playButton = TextView(this).apply {
            text = "▶"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(green)
            setOnClickListener { togglePlayback() }
        }
        now.addView(playButton, LinearLayout.LayoutParams(dp(48), dp(46)))
        dock.addView(now)
        progressBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(green)
            thumbTintList = android.content.res.ColorStateList.valueOf(green)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) try { val duration = player?.duration?.takeIf { it > 0 } ?: 0L; player?.seekTo(duration * value / 1000) } catch (_: Exception) {}
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        dock.addView(progressBar, LinearLayout.LayoutParams(-1, dp(22)))
        progressText = TextView(this).apply { textSize = 10f; setTextColor(Color.LTGRAY) }
        dock.addView(progressText)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        controls.addView(control("🎚") { showEqualizer() })
        controls.addView(control("⇄") { shuffle = !shuffle; Toast.makeText(this@MainActivity, if (shuffle) "ערבוב פעיל" else "ערבוב כבוי", Toast.LENGTH_SHORT).show() })
        controls.addView(control("⏮") { moveTrack(-1) })
        controls.addView(control("⏭") { moveTrack(1) })
        controls.addView(control("↻") { repeatOne = !repeatOne; Toast.makeText(this@MainActivity, if (repeatOne) "חזרה על שיר פעילה" else "חזרה כבויה", Toast.LENGTH_SHORT).show() })
        dock.addView(controls)
        root.addView(dock, LinearLayout.LayoutParams(-1, dp(158)))
        setContentView(root)
    }

    private fun artworkUri(albumId: Long): Uri = ContentUris.withAppendedId(
        Uri.parse("content://media/external/audio/albumart"), albumId
    )

    private fun showEqualizer() {
        val service = PlaybackService.instance
        if (service == null) {
            Toast.makeText(this, "הפעל שיר תחילה כדי להפעיל אקולייזר", Toast.LENGTH_SHORT).show()
            return
        }
        val presets = service.equalizerPresetNames()
        if (presets.isEmpty()) {
            Toast.makeText(this, "האקולייזר אינו נתמך במכשיר הזה", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("אקולייזר")
            .setItems(presets.toTypedArray()) { _, which ->
                if (service.applyEqualizerPreset(which)) {
                    Toast.makeText(this, "הוגדרה תבנית: ${presets[which]}", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "לא ניתן להפעיל את התבנית", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("סגור", null)
            .show()
    }

    private fun tab(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 13f
        setTextColor(white)
        background = shape(panel)
        setOnClickListener { action() }
    }

    private fun control(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        setTextColor(white)
        gravity = Gravity.CENTER
        setPadding(dp(22), 0, dp(22), 0)
        setOnClickListener { action() }
    }

    private fun scanLibrary() {
        songs.clear()
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.ALBUM_ID)
        try {
            contentResolver.query(collection, columns, MediaStore.Audio.Media.IS_MUSIC + " != 0", null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    songs.add(Track(
                        id,
                        cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "ללא שם",
                        cursor.getString(2)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "אמן לא ידוע",
                        ContentUris.withAppendedId(collection, id),
                        cursor.getLong(3),
                        cursor.getLong(4)
                    ))
                }
            }
        } catch (_: SecurityException) {
            Toast.makeText(this, "אין הרשאה לסרוק את ספריית המוזיקה", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "לא הצלחנו לקרוא את קובצי המוזיקה", Toast.LENGTH_LONG).show()
        }
        renderSongs()
    }

    private fun renderSongs() {
        if (!::rows.isInitialized) return
        rows.removeAllViews()
        val visible = songs.filter {
            (!favoritesOnly || favorites.contains(it.id)) &&
                (activePlaylist == null || playlists[activePlaylist]?.contains(it.id) == true) &&
                (query.isBlank() || (it.title + " " + it.artist).contains(query, ignoreCase = true))
        }
        if (visible.isEmpty()) {
            rows.addView(TextView(this).apply {
                text = if (songs.isEmpty()) "לא נמצאו שירים במכשיר.\nהוסף קובצי מוזיקה ולחץ על ↻." else "לא נמצאו תוצאות"
                setTextColor(Color.LTGRAY)
                gravity = Gravity.CENTER
                textSize = 15f
                setPadding(0, dp(45), 0, dp(45))
            })
            return
        }
        visible.forEach { track ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(11), dp(4), dp(11))
            }
            row.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = shape(panel)
                setImageResource(android.R.drawable.ic_media_play)
                if (track.albumId > 0) {
                    try { setImageURI(artworkUri(track.albumId)) } catch (_: Exception) {}
                }
                contentDescription = "עטיפת ${track.title}"
            }, LinearLayout.LayoutParams(dp(46), dp(46)))
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11), 0, 0, 0) }
            labels.addView(TextView(this).apply {
                text = track.title
                setTextColor(if (songs.getOrNull(current)?.id == track.id) green else white)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            })
            labels.addView(TextView(this).apply {
                text = track.artist + "  •  " + String.format(Locale.getDefault(), "%d:%02d", track.duration / 60000, (track.duration / 1000) % 60)
                setTextColor(Color.LTGRAY)
                textSize = 12f
                maxLines = 1
            })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "＋"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.LTGRAY)
                setOnClickListener { addTrackToPlaylist(track) }
            }, LinearLayout.LayoutParams(dp(38), dp(46)))
            row.addView(TextView(this).apply {
                text = if (favorites.contains(track.id)) "♥" else "♡"
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(if (favorites.contains(track.id)) green else Color.LTGRAY)
                setOnClickListener {
                    if (!favorites.add(track.id)) favorites.remove(track.id)
                    getSharedPreferences("nigun", MODE_PRIVATE).edit()
                        .putStringSet("favorites", favorites.map { it.toString() }.toSet()).apply()
                    renderSongs()
                }
            }, LinearLayout.LayoutParams(dp(42), dp(46)))
            row.setOnClickListener { playTrack(track) }
            rows.addView(row)
            rows.addView(View(this).apply { setBackgroundColor(Color.rgb(48, 48, 48)) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
    }

    private fun playTrack(track: Track) {
        val active = player
        if (active == null) {
            pendingTrack = track
            Toast.makeText(this, "מתחבר לנגן…", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            current = songs.indexOfFirst { it.id == track.id }
            val metadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setDisplayTitle(track.title)
                .setArtworkUri(artworkUri(track.albumId))
                .build()
            active.setMediaItem(MediaItem.Builder().setUri(track.uri).setMediaMetadata(metadata).build())
            active.prepare()
            active.play()
            handler.removeCallbacks(progressUpdater)
            handler.post(progressUpdater)
            nowTitle.text = track.title
            nowArtist.text = track.artist
            try {
                if (track.albumId > 0) nowArtwork.setImageURI(artworkUri(track.albumId))
                else nowArtwork.setImageResource(android.R.drawable.ic_media_play)
            } catch (_: Exception) {
                nowArtwork.setImageResource(android.R.drawable.ic_media_play)
            }
            playButton.text = "Ⅱ"
            renderSongs()
        } catch (_: Exception) {
            Toast.makeText(this, "לא ניתן לנגן את הקובץ הזה", Toast.LENGTH_SHORT).show()
        }
    }

    private fun togglePlayback() {
        val active = player
        if (active == null) {
            if (songs.isNotEmpty()) playTrack(songs.getOrNull(current) ?: songs[0])
            return
        }
        try {
            if (active.isPlaying) {
                active.pause()
                playButton.text = "▶"
            } else if (active.currentMediaItem != null) {
                active.play()
                playButton.text = "Ⅱ"
            } else if (songs.isNotEmpty()) {
                playTrack(songs.getOrNull(current) ?: songs[0])
            }
        } catch (_: Exception) {
            playButton.text = "▶"
        }
    }

    private fun moveTrack(direction: Int) {
        if (songs.isEmpty()) return
        val next = if (current < 0) 0 else if (shuffle && songs.size > 1) songs.indices.filter { it != current }.random() else (current + direction + songs.size) % songs.size
        playTrack(songs[next])
    }

    private fun loadPlaylists() {
        try {
            val json = org.json.JSONObject(getSharedPreferences("nigun", MODE_PRIVATE).getString("playlists_json", "{}") ?: "{}")
            json.keys().forEach { name ->
                val arr = json.getJSONArray(name)
                playlists[name] = (0 until arr.length()).mapNotNull { arr.optLong(it).takeIf { id -> id > 0 } }.toMutableSet()
            }
        } catch (_: Exception) {}
    }

    private fun savePlaylists() {
        val json = org.json.JSONObject()
        playlists.forEach { (name, ids) -> json.put(name, org.json.JSONArray(ids.toList())) }
        getSharedPreferences("nigun", MODE_PRIVATE).edit().putString("playlists_json", json.toString()).apply()
    }

    private fun showPlaylists() {
        val names = playlists.keys.toList()
        val choices = (listOf("＋ יצירת רשימה חדשה", "כל השירים") + names).toTypedArray()
        AlertDialog.Builder(this).setTitle("הפלייליסטים שלי").setItems(choices) { _, which ->
            when (which) {
                0 -> createPlaylist()
                1 -> { activePlaylist = null; favoritesOnly = false; renderSongs() }
                else -> { activePlaylist = names[which - 2]; favoritesOnly = false; renderSongs() }
            }
        }.setNegativeButton("סגור", null).show()
    }

    private fun createPlaylist() {
        val input = EditText(this).apply { hint = "שם הפלייליסט"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("פלייליסט חדש").setView(input)
            .setPositiveButton("יצירה") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty() && !playlists.containsKey(name)) {
                    playlists[name] = mutableSetOf()
                    savePlaylists()
                    activePlaylist = name
                    favoritesOnly = false
                    renderSongs()
                }
            }.setNegativeButton("ביטול", null).show()
    }

    private fun addTrackToPlaylist(track: Track) {
        if (playlists.isEmpty()) { createPlaylist(); return }
        val names = playlists.keys.toTypedArray()
        AlertDialog.Builder(this).setTitle("הוסף לפלייליסט").setItems(names) { _, which ->
            playlists[names[which]]?.add(track.id)
            savePlaylists()
            Toast.makeText(this, "נוסף ל־${names[which]}", Toast.LENGTH_SHORT).show()
        }.setNegativeButton("ביטול", null).show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle("נבנה על ידי בחור טוב")
            .setMessage("הטופ שבמוזיקה\\nנגן מוזיקה מקומי\\nגרסה 4.0.0")
            .setPositiveButton("סגור", null)
            .setNeutralButton("טיימר שינה") { _, _ -> showSleepTimer() }
            .show()
    }

    private fun showSleepTimer() {
        val options = arrayOf("15 דקות", "30 דקות", "45 דקות", "60 דקות", "ביטול")
        AlertDialog.Builder(this).setTitle("טיימר שינה").setItems(options) { _, which ->
            handler.removeCallbacks(sleepStopper)
            if (which < 4) {
                sleepStopAt = System.currentTimeMillis() + listOf(15, 30, 45, 60)[which] * 60_000L
                handler.postDelayed(sleepStopper, sleepStopAt - System.currentTimeMillis())
                Toast.makeText(this, "טיימר השינה הופעל", Toast.LENGTH_SHORT).show()
            } else {
                sleepStopAt = 0L
                Toast.makeText(this, "הטיימר בוטל", Toast.LENGTH_SHORT).show()
            }
        }.show()
    }

    private var sleepStopAt = 0L
    private val sleepStopper = Runnable {
        try { player?.pause() } catch (_: Exception) {}
        Toast.makeText(this, "טיימר השינה הסתיים", Toast.LENGTH_SHORT).show()
    }

    private fun updateProgress() {
        val p = player ?: return
        try {
            val duration = p.duration
            val position = p.currentPosition
            if (duration > 0 && !progressBar.isPressed) progressBar.progress = (position * 1000L / duration).toInt().coerceIn(0, 1000)
            if (duration > 0) progressText.text = String.format(Locale.getDefault(), "%d:%02d / %d:%02d", position / 60000, (position / 1000) % 60, duration / 60000, (duration / 1000) % 60)
        } catch (_: Exception) {}
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) scanLibrary()
        else Toast.makeText(this, "כדי להציג את השירים צריך לאשר גישה למוזיקה", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(sleepStopper)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        player = null
        super.onDestroy()
    }
}
