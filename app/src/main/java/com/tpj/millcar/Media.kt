package com.tpj.millcar

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.KeyEvent

/** Bármelyik zenelejátszó (MillMusic, YouTube, Spotify…) vezérlése a rendszer médiamenedzserén át. */
object Media {
    private var msm: MediaSessionManager? = null
    var ctrl: MediaController? = null
        private set
    var onChange: (() -> Unit)? = null

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { onChange?.invoke() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { onChange?.invoke() }
        override fun onSessionDestroyed() { ctrl = null; onChange?.invoke() }
    }
    private val sessL = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    /** Fő szálról hívd. false = nincs értesítés-hozzáférés. */
    fun init(c: Context): Boolean {
        if (msm != null) return true
        return try {
            val m = c.getSystemService(MediaSessionManager::class.java)
            val cn = ComponentName(c, NotifListener::class.java)
            m.addOnActiveSessionsChangedListener(sessL, cn)
            msm = m
            pick(m.getActiveSessions(cn))
            true
        } catch (e: SecurityException) { false }
    }

    private fun pick(list: List<MediaController>?) {
        val l = list?.filter { it.packageName != "com.tpj.millcar" } ?: emptyList()
        val n = l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l.firstOrNull()
        if (n?.sessionToken != ctrl?.sessionToken) {
            ctrl?.unregisterCallback(cb)
            ctrl = n
            n?.registerCallback(cb)
        }
        onChange?.invoke()
    }

    val playing get() = ctrl?.playbackState?.state == PlaybackState.STATE_PLAYING
    fun title(): String = ctrl?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
    fun artist(): String = ctrl?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
    fun art(): Bitmap? = ctrl?.metadata?.let {
        it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
    }

    /**
     * Lejátszás keresésből a lejátszóban (Spotify, YouTube Music, MillMusic…).
     * kind: any | artist | album | song | playlist
     */
    fun playFromSearch(c: Context, q: String, kind: String = "any"): String {
        val ex = Bundle()
        when (kind) {
            "artist" -> { ex.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE); ex.putString(MediaStore.EXTRA_MEDIA_ARTIST, q) }
            "album" -> { ex.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE); ex.putString(MediaStore.EXTRA_MEDIA_ALBUM, q) }
            "song" -> { ex.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE); ex.putString(MediaStore.EXTRA_MEDIA_TITLE, q) }
            "playlist" -> { ex.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE); ex.putString(MediaStore.EXTRA_MEDIA_PLAYLIST, q) }
        }
        val t = ctrl?.transportControls
        if (t != null) { t.playFromSearch(q, ex); return "Lejátszás: $q" }
        // nincs aktív lejátszó: a rendszer zenekereső szándéka (megnyitja a zeneappot)
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(SearchManager.QUERY, q).putExtras(ex).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { c.startActivity(i); "Lejátszás: $q" }.getOrDefault("Nincs zenelejátszó")
    }

    fun act(c: Context, a: String): String {
        val t = ctrl?.transportControls
        if (t != null) {
            when (a) {
                "play" -> t.play()
                "pause" -> t.pause()
                "toggle" -> if (playing) t.pause() else t.play()
                "next" -> t.skipToNext()
                "previous" -> t.skipToPrevious()
                else -> return "ismeretlen művelet"
            }
            return "ok"
        }
        // Tartalék: médiagomb-esemény a rendszernek (értesítés-hozzáférés nélkül is megy)
        val code = when (a) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return "ismeretlen művelet"
        }
        val am = c.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "ok"
    }
}
