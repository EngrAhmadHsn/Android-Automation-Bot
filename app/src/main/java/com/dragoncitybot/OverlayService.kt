package com.dragoncitybot

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.*

class OverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private lateinit var pickerBlock: View
    private lateinit var runningBlock: View
    private lateinit var spinnerBot: Spinner
    private lateinit var editCycles: EditText
    private lateinit var overlayInstructions: TextView
    private lateinit var txtOverlayTask: TextView
    private lateinit var txtOverlayStatus: TextView
    private lateinit var btnOverlayPause: Button
    private lateinit var btnOverlayKill: Button

    private var bots: List<BotMeta> = emptyList()

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        addWindow()
        OverlayBus.setListener { render() }
        render()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun addWindow() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val inflater = getSystemService(LAYOUT_INFLATER_SERVICE) as LayoutInflater
        val view = inflater.inflate(R.layout.overlay_control, null)

        pickerBlock = view.findViewById(R.id.overlayPickerBlock)
        runningBlock = view.findViewById(R.id.overlayRunningBlock)
        spinnerBot = view.findViewById(R.id.overlaySpinnerBot)
        editCycles = view.findViewById(R.id.overlayEditCycles)
        overlayInstructions = view.findViewById(R.id.overlayInstructions)
        txtOverlayTask = view.findViewById(R.id.txtOverlayTask)
        txtOverlayStatus = view.findViewById(R.id.txtOverlayStatus)
        btnOverlayPause = view.findViewById(R.id.btnOverlayPause)
        btnOverlayKill = view.findViewById(R.id.btnOverlayKill)

        bots = BotSequenceLoader.listBots(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, bots.map { it.displayName })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerBot.adapter = adapter

        spinnerBot.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                if (bots.isEmpty()) return
                val meta = bots[position]
                overlayInstructions.text = meta.instructions
                editCycles.setText(meta.defaultCycles.toString())
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        view.findViewById<Button>(R.id.btnOverlayStart).setOnClickListener { onStartTapped() }
        btnOverlayKill.setOnClickListener {
            stopSelf()
        }
        view.findViewById<Button>(R.id.btnOverlayStop).setOnClickListener {
            sendServiceAction(ScreenCaptureService.ACTION_STOP)
            OverlayBus.postState(OverlayBus.RunState.IDLE)
        }
        btnOverlayPause.setOnClickListener {
            if (OverlayBus.state == OverlayBus.RunState.PAUSED) {
                sendServiceAction(ScreenCaptureService.ACTION_RESUME)
            } else {
                sendServiceAction(ScreenCaptureService.ACTION_PAUSE)
            }
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        // FLAG_NOT_FOCUSABLE is the critical flag: without it, this window can take
        // Android's window input focus, and the game (like most games) pauses its
        // render/logic loop the instant it loses focus -- that's the "freeze."
        // We still need real keyboard focus for the cycles EditText though, so that
        // one flag is toggled on/off dynamically below rather than left on forever.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 20
        params.y = 100
        layoutParams = params

        // Let the EditText take real window focus (so the keyboard actually appears)
        // only while it's being edited, then hand focus straight back to the game.
        editCycles.setOnFocusChangeListener { _, hasFocus ->
            setWindowFocusable(hasFocus)
        }

        windowManager?.addView(view, params)
        rootView = view
    }

    private fun setWindowFocusable(focusable: Boolean) {
        val params = layoutParams ?: return
        val view = rootView ?: return
        params.flags = if (focusable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        windowManager?.updateViewLayout(view, params)
    }

    private fun onStartTapped() {
        if (bots.isEmpty()) return
        val meta = bots[spinnerBot.selectedItemPosition]
        val cycles = editCycles.text.toString().trim().toIntOrNull() ?: meta.defaultCycles

        // Drop keyboard focus and force the window back to non-focusable before we
        // hand off -- otherwise a still-focused EditText can hold window focus
        // straight into the run.
        editCycles.clearFocus()
        setWindowFocusable(false)

        val relay = Intent(this, PermissionRelayActivity::class.java).apply {
            putExtra("bot_name", meta.botName)
            putExtra("cycles", cycles)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(relay)
        OverlayBus.postState(OverlayBus.RunState.RUNNING, task = meta.displayName)
        OverlayBus.postStatus("Waiting for screen-capture permission...")
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, ScreenCaptureService::class.java).apply { this.action = action }
        startService(intent)
    }

    private fun render() {
        when (OverlayBus.state) {
            OverlayBus.RunState.IDLE -> {
                pickerBlock.visibility = View.VISIBLE
                runningBlock.visibility = View.GONE
            }
            OverlayBus.RunState.RUNNING, OverlayBus.RunState.PAUSED -> {
                pickerBlock.visibility = View.GONE
                runningBlock.visibility = View.VISIBLE
                txtOverlayTask.text = OverlayBus.taskLabel
                txtOverlayStatus.text = OverlayBus.statusText
                btnOverlayPause.text = if (OverlayBus.state == OverlayBus.RunState.PAUSED) "Resume" else "Pause"
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        OverlayBus.setListener(null)
        rootView?.let { windowManager?.removeView(it) }
        rootView = null
    }
}