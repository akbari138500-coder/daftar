package app.mahdi.daftar.media

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Plays slide media. One player for the slide's sound (foreground), one for a
 * transition/background sound, so a click-sound never kills the narration.
 */
class MediaController(ctx: Context, private val onError: (String) -> Unit = {}) {
    private val app = ctx.applicationContext
    private val main: ExoPlayer = ExoPlayer.Builder(app).build()
    private val background: ExoPlayer = ExoPlayer.Builder(app).build()

    private val _playing = MutableStateFlow<SlideMedia?>(null)
    val playing: StateFlow<SlideMedia?> = _playing

    init {
        main.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED || state == Player.STATE_IDLE) _playing.value = null
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying && main.playbackState != Player.STATE_BUFFERING) _playing.value = null
            }
            override fun onPlayerError(error: PlaybackException) {
                _playing.value = null
                onError("پخش این رسانه روی این گوشی ممکن نشد.")
            }
        })
        background.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Keep foreground playback unaffected if a transition sound codec fails.
            }
        })
    }

    /** Called whenever a slide becomes visible (editor or slideshow). */
    fun onSlideShown(media: List<SlideMedia>, autoStart: Boolean) {
        stopAll()
        if (!autoStart) return
        media.firstOrNull { it.fromTransition }?.let { play(background, it) }
        media.firstOrNull { it.autoplay && !it.fromTransition && !it.isVideo }?.let { toggle(it) }
    }

    /** Toggles playback of [m]. Returns true when playback started, false when paused/stopped. */
    fun toggle(m: SlideMedia): Boolean {
        if (_playing.value == m && main.isPlaying) {
            main.pause()
            _playing.value = null
            return false
        }
        play(main, m)
        _playing.value = m
        return true
    }

    /** Video is shown by the UI in a PlayerView bound to this player. */
    val videoPlayer: Player get() = main

    private fun play(p: ExoPlayer, m: SlideMedia) {
        p.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(m.file)))
        p.repeatMode = if (m.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        p.prepare()
        p.play()
    }

    fun pauseAll() {
        main.pause()
        background.pause()
        _playing.value = null
    }

    fun stopAll() {
        main.stop()
        background.stop()
        _playing.value = null
    }

    fun release() {
        main.release()
        background.release()
    }
}
