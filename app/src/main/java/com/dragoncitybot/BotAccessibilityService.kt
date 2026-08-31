package com.dragoncitybot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

/**
 * Equivalent of pyautogui.moveTo(...) + pyautogui.click(...) on desktop.
 * Android has no way to inject synthetic touch events into another app
 * without either root or an AccessibilityService granted by the user in
 * Settings > Accessibility. This is that service.
 */
class BotAccessibilityService : AccessibilityService() {

    companion object {
        var instance: BotAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not used for gesture dispatch, but required override.
    }

    override fun onInterrupt() {}

    /** Tap a single point on screen. Mirrors locate_and_click()'s click behaviour. */
    fun tap(x: Int, y: Int, durationMs: Long = 60) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }
}
