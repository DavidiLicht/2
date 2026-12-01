package com.davidilicht.nigun

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import android.media.audiofx.Equalizer

/**
 * Owns playback independently of the Activity. MediaSessionService supplies
 * the system media notification and allows playback to continue in background.
 */
class PlaybackService : MediaSessionService() {
    companion object { @Volatile var instance: PlaybackService? = null; private set }
    private var equalizer: Equalizer? = null
    private var mediaSession: MediaSession? = null
    lateinit var exoPlayer: ExoPlayer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        exoPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
        }
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
    }

    fun equalizerPresetNames(): List<String> {
        return try {
            val eq = getEqualizer()
            (0 until eq.numberOfPresets.toInt()).map { eq.getPresetName(it.toShort()).toString() }
        } catch (_: Exception) { emptyList() }
    }

    fun applyEqualizerPreset(index: Int): Boolean {
        return try {
            val eq = getEqualizer()
            if (index !in 0 until eq.numberOfPresets.toInt()) return false
            eq.usePreset(index.toShort())
            true
        } catch (_: Exception) { false }
    }

    private fun getEqualizer(): Equalizer {
        val sessionId = exoPlayer.audioSessionId
        require(sessionId > 0) { "Audio session is not ready" }
        return equalizer ?: Equalizer(0, sessionId).also {
            it.enabled = true
            equalizer = it
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        try { equalizer?.release() } catch (_: Exception) {}
        equalizer = null
        instance = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
