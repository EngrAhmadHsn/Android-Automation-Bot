package com.dragoncitybot

import android.os.Handler
import android.os.Looper

/**
 * In-process pub/sub between ScreenCaptureService (which does the work, no UI)
 * and OverlayService (which owns the floating window). Both run in the same
 * process, so a simple static bus is enough -- no need for broadcasts/binders.
 */
object OverlayBus {
    enum class RunState { IDLE, RUNNING, PAUSED }

    @Volatile var state: RunState = RunState.IDLE
    @Volatile var statusText: String = ""
    @Volatile var taskLabel: String = ""

    private val handler = Handler(Looper.getMainLooper())
    private var listener: (() -> Unit)? = null

    fun setListener(l: (() -> Unit)?) {
        listener = l
    }

    fun postStatus(text: String) {
        statusText = text
        notifyListener()
    }

    fun postState(s: RunState, task: String? = null) {
        state = s
        if (task != null) taskLabel = task
        notifyListener()
    }

    private fun notifyListener() {
        handler.post { listener?.invoke() }
    }
}