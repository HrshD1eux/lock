package com.HrshD1eux.Lock

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.util.Log

/**
 * Plays and stops alarm audio using MediaPlayer with USAGE_ALARM attributes.
 * Guarantees deterministic stop and resource release.
 */
class BatteryAudioPlayer(private val context: Context) {

    private val lock = Any()
    private var mediaPlayer: MediaPlayer? = null

    fun start(looping: Boolean): Boolean = synchronized(lock) {
        stopInternal()

        val candidateUris = buildCandidateUris()
        for (uri in candidateUris) {
            if (tryStartWithUri(uri, looping)) {
                return@synchronized true
            }
        }
        Log.w(TAG, "Unable to start alarm audio from any default ringtone URI")
        return@synchronized false
    }

    fun stop() = synchronized(lock) {
        stopInternal()
    }

    fun release() = synchronized(lock) {
        stopInternal()
    }

    private fun tryStartWithUri(uri: Uri, looping: Boolean): Boolean {
        var player: MediaPlayer? = null
        return try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(context.applicationContext, uri)
                isLooping = looping
                setOnErrorListener { mp, what, extra ->
                    Log.w(TAG, "MediaPlayer error: what=$what extra=$extra")
                    synchronized(lock) {
                        if (mediaPlayer === mp) {
                            stopInternal()
                        }
                    }
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to play URI $uri: ${e.message}")
            try {
                player?.release()
            } catch (_: Exception) {
            }
            false
        }
    }

    private fun stopInternal() {
        val player = mediaPlayer ?: return
        mediaPlayer = null
        try {
            if (player.isPlaying) {
                player.stop()
            }
        } catch (_: IllegalStateException) {
        } catch (_: Exception) {
        }
        try {
            player.reset()
        } catch (_: Exception) {
        }
        try {
            player.release()
        } catch (_: Exception) {
        }
    }

    private fun buildCandidateUris(): List<Uri> {
        val uris = mutableListOf<Uri>()
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)?.let { uris.add(it) }
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.let { uris.add(it) }
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)?.let { uris.add(it) }
        return uris.distinct()
    }

    companion object {
        private const val TAG = "BatteryAudioPlayer"
    }
}
