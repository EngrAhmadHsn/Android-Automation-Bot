package com.dragoncitybot

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/**
 * Transparent, invisible relay. Android REQUIRES the screen-capture consent
 * dialog to be launched via startActivityForResult from a real Activity --
 * a Service (like OverlayService, which owns the floating window) can't
 * trigger it directly. This Activity exists solely to show that one
 * unavoidable system dialog and immediately hand off to ScreenCaptureService.
 */
class PermissionRelayActivity : Activity() {

    private var botName: String = "terra_breed"
    private var cycles: Int = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        botName = intent.getStringExtra("bot_name") ?: "terra_breed"
        cycles = intent.getIntExtra("cycles", 1)

        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), REQUEST_CODE)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            val svcIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                putExtra(ScreenCaptureService.EXTRA_BOT_NAME, botName)
                putExtra(ScreenCaptureService.EXTRA_CYCLES, cycles)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svcIntent)
            } else {
                startService(svcIntent)
            }
        } else {
            OverlayBus.postState(OverlayBus.RunState.IDLE)
            OverlayBus.postStatus("Screen capture permission denied")
        }
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val REQUEST_CODE = 4242
    }
}