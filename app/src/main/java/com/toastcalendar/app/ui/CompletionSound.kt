package com.toastcalendar.app.ui

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.toastcalendar.app.R

/** One short UI sound, owned by the foreground screen. All calls run on the main thread. */
internal class CompletionSound(private val context: Context) {
    private var pool: SoundPool? = null
    private var sampleId = 0
    private var streamId = 0
    private var ready = false

    fun prepare() {
        if (pool != null) return
        runCatching {
            val player = SoundPool.Builder()
                .setMaxStreams(1)
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                .build()
            pool = player
            player.setOnLoadCompleteListener { source, id, status ->
                if (source === pool && id == sampleId) ready = status == 0
            }
            sampleId = player.load(context, R.raw.order_completed, 1)
            if (sampleId == 0) close()
        }.onFailure { close() }
    }

    fun play() {
        val player = pool ?: return
        if (!ready) return
        // Audio service failures must not interfere with a successfully saved order.
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            val notifications = context.getSystemService(NotificationManager::class.java)
            if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL ||
                notifications?.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            ) return
            stop()
            streamId = player.play(sampleId, .66f, .66f, 1, 0, 1f)
        }
    }

    fun stop() {
        if (streamId != 0) pool?.stop(streamId)
        streamId = 0
    }

    fun close() {
        val player = pool
        pool = null
        ready = false
        streamId = 0
        sampleId = 0
        player?.release()
    }
}
