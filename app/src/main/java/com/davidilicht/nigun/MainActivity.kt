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

data class Track(val id: Long, val title: String, val artist: String, val album: String, val uri: Uri, val duration: Long, val albumId: Long)

class MainActivity : Activity() {
    private val songs = mutableListOf<Track>()
    private val favorites = mutableSetOf<Long>()
    private var player: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingTrack: Track? = null
    private var current = -1
    private var favoritesOnly = false
    private var recentOnly = false
    private var sortMode = "title"
    private val recentTracks = mutableListOf<Long>()
    private var isTrimPreview = false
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
        loadRecentTracks()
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
                                if (isTrimPreview) {
                                    isTrimPreview = false
                                    player?.pause()
                                    playButton.text = "▶"
                                } else {
                                    val track = songs.getOrNull(current)
                                    if (repeatOne && track != null) {
                                        player?.seekTo(0)
                                        player?.play()
                                    } else moveTrack(1)
                                }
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
        tabs.addView(tab("הכול") { favoritesOnly = false; recentOnly = false; activePlaylist = null; renderSongs() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(tab("♥ מועדפים") { favoritesOnly = true; recentOnly = false; activePlaylist = null; renderSongs() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(tab("◷ אחרונים") { favoritesOnly = false; recentOnly = true; activePlaylist = null; renderSongs() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(tab("♫") { showPlaylists() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        tabs.addView(tab("⇅") { showSortOptions() }, LinearLayout.LayoutParams(dp(42), dp(42)))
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
        now.setOnClickListener { showFullPlayer() }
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
        val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.ALBUM_ID)
        try {
            contentResolver.query(collection, columns, MediaStore.Audio.Media.IS_MUSIC + " != 0", null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    songs.add(Track(
                        id,
                        cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "ללא שם",
                        cursor.getString(2)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "אמן לא ידוע",
                        cursor.getString(3)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "אלבום לא ידוע",
                        ContentUris.withAppendedId(collection, id),
                        cursor.getLong(4),
                        cursor.getLong(5)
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
                (!recentOnly || recentTracks.contains(it.id)) &&
                (activePlaylist == null || playlists[activePlaylist]?.contains(it.id) == true) &&
                (query.isBlank() || (it.title + " " + it.artist + " " + it.album).contains(query, ignoreCase = true))
        }.let { list ->
            when (sortMode) {
                "artist" -> list.sortedBy { it.artist.lowercase(Locale.ROOT) }
                "album" -> list.sortedBy { it.album.lowercase(Locale.ROOT) }
                "duration" -> list.sortedByDescending { it.duration }
                else -> list.sortedBy { it.title.lowercase(Locale.ROOT) }
            }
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
                text = track.artist + "  •  " + track.album + "  •  " + String.format(Locale.getDefault(), "%d:%02d", track.duration / 60000, (track.duration / 1000) % 60)
                setTextColor(Color.LTGRAY)
                textSize = 12f
                maxLines = 1
            })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "⋮"
                textSize = 21f
                gravity = Gravity.CENTER
                setTextColor(Color.LTGRAY)
                setOnClickListener { showTrackActions(track) }
            }, LinearLayout.LayoutParams(dp(34), dp(46)))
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
            isTrimPreview = false
            rememberRecent(track.id)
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

    private fun loadRecentTracks() {
        try {
            val raw = getSharedPreferences("nigun", MODE_PRIVATE).getString("recent_json", "[]") ?: "[]"
            val array = org.json.JSONArray(raw)
            for (i in 0 until array.length()) recentTracks.add(array.optLong(i))
        } catch (_: Exception) { recentTracks.clear() }
    }

    private fun rememberRecent(id: Long) {
        recentTracks.remove(id)
        recentTracks.add(0, id)
        while (recentTracks.size > 50) recentTracks.removeAt(recentTracks.lastIndex)
        getSharedPreferences("nigun", MODE_PRIVATE).edit()
            .putString("recent_json", org.json.JSONArray(recentTracks).toString()).apply()
    }

    private fun showSortOptions() {
        val labels = arrayOf("שם השיר", "אמן", "אלבום", "משך – מהארוך לקצר")
        AlertDialog.Builder(this).setTitle("מיון הספרייה").setSingleChoiceItems(labels, when (sortMode) { "artist" -> 1; "album" -> 2; "duration" -> 3; else -> 0 }) { dialog, which ->
            sortMode = arrayOf("title", "artist", "album", "duration")[which]
            renderSongs()
            dialog.dismiss()
        }.setNegativeButton("סגור", null).show()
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

    private fun showTrackActions(track: Track) {
        AlertDialog.Builder(this).setTitle(track.title)
            .setItems(arrayOf("✂ חיתוך וייצוא קטע", "הוסף לרשימת השמעה", "הפעל")) { _, which ->
                when (which) {
                    0 -> showTrimDialog(track)
                    1 -> addTrackToPlaylist(track)
                    2 -> playTrack(track)
                }
            }.setNegativeButton("סגור", null).show()
    }

    private fun showTrimDialog(track: Track) {
        if (track.duration < 2000L) {
            Toast.makeText(this, "השיר קצר מדי לחיתוך", Toast.LENGTH_SHORT).show()
            return
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(8))
        }
        val startLabel = TextView(this).apply { setTextColor(white); textSize = 14f }
        val startBar = SeekBar(this).apply { max = 1000; progress = 0; progressTintList = android.content.res.ColorStateList.valueOf(green); thumbTintList = android.content.res.ColorStateList.valueOf(green) }
        val endLabel = TextView(this).apply { setTextColor(white); textSize = 14f }
        val endBar = SeekBar(this).apply { max = 1000; progress = 1000; progressTintList = android.content.res.ColorStateList.valueOf(green); thumbTintList = android.content.res.ColorStateList.valueOf(green) }
        fun time(ms: Long) = String.format(Locale.getDefault(), "%d:%02d", ms / 60000, (ms / 1000) % 60)
        fun refresh() {
            val start = track.duration * startBar.progress / 1000L
            val end = track.duration * endBar.progress / 1000L
            startLabel.text = "התחלה: ${time(start)}"
            endLabel.text = "סיום: ${time(end)}"
        }
        startBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { if (progress >= endBar.progress - 1) startBar.progress = (endBar.progress - 2).coerceAtLeast(0); refresh() }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        endBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { if (progress <= startBar.progress + 1) endBar.progress = (startBar.progress + 2).coerceAtMost(1000); refresh() }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        refresh()
        content.addView(TextView(this).apply { text = "בחר את תחילת הקטע וסופו. השיר המקורי נשאר ללא שינוי."; setTextColor(Color.LTGRAY); textSize = 13f })
        content.addView(startLabel)
        content.addView(startBar)
        content.addView(endLabel)
        content.addView(endBar)
        AlertDialog.Builder(this).setTitle("✂ חיתוך שיר").setView(content)
            .setNeutralButton("תצוגה מקדימה") { _, _ ->
                val startMs = track.duration * startBar.progress / 1000L
                val endMs = track.duration * endBar.progress / 1000L
                previewTrim(track, startMs, endMs)
            }
            .setPositiveButton("ייצוא קטע") { _, _ ->
                val startMs = track.duration * startBar.progress / 1000L
                val endMs = track.duration * endBar.progress / 1000L
                Toast.makeText(this, "מעבד את הקטע…", Toast.LENGTH_SHORT).show()
                AudioTrimmer(this).export(track.uri, startMs, endMs, track.title + " - קטע",
                    onComplete = { message -> Toast.makeText(this, message, Toast.LENGTH_LONG).show(); scanLibrary() },
                    onError = { message -> Toast.makeText(this, "החיתוך נכשל: $message", Toast.LENGTH_LONG).show() })
            }
            .setNegativeButton("ביטול", null).show()
    }

    private fun previewTrim(track: Track, startMs: Long, endMs: Long) {
        val active = player
        if (active == null || endMs <= startMs) {
            Toast.makeText(this, "הנגן עדיין לא מוכן", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            current = songs.indexOfFirst { it.id == track.id }
            isTrimPreview = true
            active.setMediaItem(MediaItem.Builder().setUri(track.uri).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build()
            ).build())
            active.prepare()
            active.play()
            nowTitle.text = track.title + " – תצוגה מקדימה"
            nowArtist.text = track.artist
            playButton.text = "Ⅱ"
        } catch (_: Exception) {
            isTrimPreview = false
            Toast.makeText(this, "לא ניתן להשמיע תצוגה מקדימה", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showFullPlayer() {
        val track = songs.getOrNull(current) ?: return
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(18))
            setBackgroundColor(bg)
        }
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(android.R.drawable.ic_media_play)
            if (track.albumId > 0) try { setImageURI(artworkUri(track.albumId)) } catch (_: Exception) {}
        }
        content.addView(cover, LinearLayout.LayoutParams(dp(250), dp(250)))
        content.addView(TextView(this).apply { text = track.title; setTextColor(white); textSize = 22f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setPadding(0, dp(25), 0, dp(6)) })
        content.addView(TextView(this).apply { text = track.artist + " • " + track.album; setTextColor(Color.LTGRAY); textSize = 15f; gravity = Gravity.CENTER })
        val seek = SeekBar(this).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(green); thumbTintList = android.content.res.ColorStateList.valueOf(green) }
        content.addView(seek, LinearLayout.LayoutParams(-1, dp(45)))
        val times = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 12f }
        content.addView(times)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) { if (fromUser) player?.seekTo(track.duration * value / 1000L) }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, dp(18)) }
        controls.addView(control("⏮") { moveTrack(-1) })
        controls.addView(control("▶ / Ⅱ") { togglePlayback() })
        controls.addView(control("⏭") { moveTrack(1) })
        content.addView(controls)
        val trimButton = tab("✂ חיתוך השיר") { showTrimDialog(track) }
        content.addView(trimButton, LinearLayout.LayoutParams(-1, dp(48)))
        val dialog = AlertDialog.Builder(this).setView(content).setNegativeButton("סגור", null).create()
        val updater = object : Runnable {
            override fun run() {
                val position = player?.currentPosition ?: 0L
                seek.progress = if (track.duration > 0) (position * 1000L / track.duration).toInt().coerceIn(0, 1000) else 0
                times.text = "${timeText(position)} / ${timeText(track.duration)}"
                if (dialog.isShowing) handler.postDelayed(this, 400)
            }
        }
        dialog.setOnDismissListener { handler.removeCallbacks(updater) }
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        handler.post(updater)
    }

    private fun timeText(ms: Long) = String.format(Locale.getDefault(), "%d:%02d", ms / 60000, (ms / 1000) % 60)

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
