package com.shazverse.srkclip

import android.os.Handler
import android.os.Looper

/** Shared, in-process recording state so the screen, tile and service agree. */
object RecorderState {
    enum class Phase { IDLE, COUNTDOWN, RECORDING }

    @Volatile var phase: Phase = Phase.IDLE
        private set
    @Volatile var startedAt: Long = 0L
        private set
    @Volatile var countdown: Int = 0
        private set
    @Volatile var lastMessage: String? = null

    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()

    val isBusy: Boolean get() = phase != Phase.IDLE

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun update(phase: Phase, countdown: Int = 0) {
        this.phase = phase
        this.countdown = countdown
        if (phase == Phase.RECORDING) startedAt = System.currentTimeMillis()
        publish()
    }

    fun publish() {
        main.post { listeners.toList().forEach { it() } }
    }
}
