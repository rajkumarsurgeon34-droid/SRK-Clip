package com.shazverse.srkclip

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object { const val EXTRA_AUTOSTART = "autostart" }

    data class Clip(val uri: Uri, val name: String, val durationMs: Long, val size: Long, val dateSec: Long)

    private lateinit var btnRecord: MaterialButton
    private lateinit var txtStatus: TextView
    private lateinit var txtEmpty: TextView
    private lateinit var switchMic: MaterialSwitch
    private lateinit var switchCountdown: MaterialSwitch
    private lateinit var qualityGroup: MaterialButtonToggleGroup
    private val adapter = ClipAdapter()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("srk_clip", MODE_PRIVATE) }
    private var pendingDelete: Clip? = null

    private val stateListener: () -> Unit = { render(); if (!RecorderState.isBusy) loadClips() }
    private val ticker = object : Runnable {
        override fun run() { renderStatus(); main.postDelayed(this, 1000) }
    }

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            val i = Intent(this, RecorderService::class.java)
                .setAction(RecorderService.ACTION_START)
                .putExtra(RecorderService.EXTRA_RESULT_CODE, res.resultCode)
                .putExtra(RecorderService.EXTRA_DATA, res.data)
                .putExtra(RecorderService.EXTRA_MIC, switchMic.isChecked)
                .putExtra(RecorderService.EXTRA_QUALITY, selectedQuality())
                .putExtra(RecorderService.EXTRA_COUNTDOWN, switchCountdown.isChecked)
            ContextCompat.startForegroundService(this, i)
            main.postDelayed({ moveTaskToBack(true) }, 300)
        } else {
            Toast.makeText(this, "Screen recording was cancelled.", Toast.LENGTH_SHORT).show()
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askForCapture()
    }

    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val c = pendingDelete
            if (c != null && Build.VERSION.SDK_INT < 30) runCatching { contentResolver.delete(c.uri, null, null) }
            loadClips()
        }
        pendingDelete = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        btnRecord = findViewById(R.id.btnRecord)
        txtStatus = findViewById(R.id.txtStatus)
        txtEmpty = findViewById(R.id.txtEmpty)
        switchMic = findViewById(R.id.switchMic)
        switchCountdown = findViewById(R.id.switchCountdown)
        qualityGroup = findViewById(R.id.qualityGroup)

        switchMic.isChecked = prefs.getBoolean("mic", true)
        switchCountdown.isChecked = prefs.getBoolean("countdown", true)
        qualityGroup.check(when (prefs.getInt("quality", 1080)) { 480 -> R.id.q480; 720 -> R.id.q720; else -> R.id.q1080 })
        switchMic.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("mic", v).apply() }
        switchCountdown.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("countdown", v).apply() }
        qualityGroup.addOnButtonCheckedListener { _, _, isChecked ->
            if (isChecked) prefs.edit().putInt("quality", selectedQuality()).apply()
        }

        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        btnRecord.setOnClickListener {
            if (RecorderState.isBusy) RecorderService.stop(this) else startFlow()
        }
        handleAutostart(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutostart(intent)
    }

    private fun handleAutostart(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_AUTOSTART, false) == true && !RecorderState.isBusy) {
            i.removeExtra(EXTRA_AUTOSTART)
            startFlow()
        }
    }

    override fun onStart() {
        super.onStart()
        RecorderState.addListener(stateListener)
        render()
        loadClips()
        main.post(ticker)
    }

    override fun onStop() {
        RecorderState.removeListener(stateListener)
        main.removeCallbacks(ticker)
        super.onStop()
    }

    private fun selectedQuality(): Int = when (qualityGroup.checkedButtonId) {
        R.id.q480 -> 480; R.id.q720 -> 720; else -> 1080
    }

    private fun startFlow() {
        val needed = mutableListOf<String>()
        if (switchMic.isChecked && !granted(Manifest.permission.RECORD_AUDIO)) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) needed += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.READ_MEDIA_VIDEO)) needed += Manifest.permission.READ_MEDIA_VIDEO
        if (Build.VERSION.SDK_INT < 33 && !granted(Manifest.permission.READ_EXTERNAL_STORAGE)) needed += Manifest.permission.READ_EXTERNAL_STORAGE
        if (needed.isEmpty()) askForCapture() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun askForCapture() {
        if (switchMic.isChecked && !granted(Manifest.permission.RECORD_AUDIO)) {
            Toast.makeText(this, "Microphone not allowed — recording without sound.", Toast.LENGTH_LONG).show()
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun render() {
        val busy = RecorderState.isBusy
        btnRecord.text = getString(if (busy) R.string.stop else R.string.start)
        btnRecord.setBackgroundColor(getColor(if (busy) R.color.srk_red_dark else R.color.srk_red))
        switchMic.isEnabled = !busy
        switchCountdown.isEnabled = !busy
        for (i in 0 until qualityGroup.childCount) qualityGroup.getChildAt(i).isEnabled = !busy
        renderStatus()
        RecorderState.lastMessage?.let {
            if (!busy) { Toast.makeText(this, it, Toast.LENGTH_LONG).show(); RecorderState.lastMessage = null }
        }
    }

    private fun renderStatus() {
        txtStatus.text = when (RecorderState.phase) {
            RecorderState.Phase.IDLE -> ""
            RecorderState.Phase.COUNTDOWN -> "Starting in ${RecorderState.countdown}…"
            RecorderState.Phase.RECORDING -> "● REC  " + fmt(System.currentTimeMillis() - RecorderState.startedAt)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
        else String.format("%02d:%02d", s / 60, s % 60)
    }

    private fun loadClips() {
        io.execute {
            val out = mutableListOf<Clip>()
            val coll = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val proj = arrayOf(
                MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED
            )
            runCatching {
                contentResolver.query(
                    coll, proj, "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("${RecorderService.FOLDER}%"),
                    "${MediaStore.Video.Media.DATE_ADDED} DESC"
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        out += Clip(
                            ContentUris.withAppendedId(coll, id), c.getString(1) ?: "Recording",
                            c.getLong(2), c.getLong(3), c.getLong(4)
                        )
                    }
                }
            }
            main.post {
                adapter.submit(out)
                txtEmpty.visibility = if (out.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun play(c: Clip) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(c.uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(i) }.onFailure { Toast.makeText(this, "No video player found.", Toast.LENGTH_SHORT).show() }
    }

    private fun share(c: Clip) {
        val i = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, c.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, getString(R.string.share)))
    }

    private fun rename(c: Clip) {
        val input = EditText(this).apply { setText(c.name.removeSuffix(".mp4")); setSelectAllOnFocus(true) }
        AlertDialog.Builder(this).setTitle(R.string.rename).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val n = input.text.toString().trim().replace(Regex("[\\\\/:*?\"<>|]"), "")
                if (n.isNotEmpty()) {
                    val v = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, "$n.mp4") }
                    runCatching { contentResolver.update(c.uri, v, null, null) }
                        .onFailure { Toast.makeText(this, "Could not rename this file.", Toast.LENGTH_SHORT).show() }
                    loadClips()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun delete(c: Clip) {
        AlertDialog.Builder(this).setTitle(R.string.delete).setMessage("Delete \"${c.name}\"?")
            .setPositiveButton(R.string.delete) { _, _ ->
                try {
                    contentResolver.delete(c.uri, null, null)
                    loadClips()
                } catch (e: SecurityException) {
                    pendingDelete = c
                    val sender = when {
                        Build.VERSION.SDK_INT >= 30 -> MediaStore.createDeleteRequest(contentResolver, listOf(c.uri)).intentSender
                        e is RecoverableSecurityException -> e.userAction.actionIntent.intentSender
                        else -> null
                    }
                    if (sender != null) deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    else Toast.makeText(this, "Could not delete this file.", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    inner class ClipAdapter : RecyclerView.Adapter<ClipAdapter.VH>() {
        private var items: List<Clip> = emptyList()

        fun submit(list: List<Clip>) { items = list; notifyDataSetChanged() }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb)
            val title: TextView = v.findViewById(R.id.title)
            val subtitle: TextView = v.findViewById(R.id.subtitle)
            val more: ImageButton = v.findViewById(R.id.more)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_recording, parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val c = items[position]
            h.title.text = c.name.removeSuffix(".mp4")
            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(c.dateSec * 1000))
            h.subtitle.text = "${fmt(c.durationMs)} · ${Formatter.formatShortFileSize(this@MainActivity, c.size)} · $date"
            h.thumb.setImageDrawable(null)
            h.thumb.tag = c.uri
            io.execute {
                val bmp: Bitmap? = runCatching { contentResolver.loadThumbnail(c.uri, Size(192, 192), null) }.getOrNull()
                main.post { if (h.thumb.tag == c.uri) h.thumb.setImageBitmap(bmp) }
            }
            h.itemView.setOnClickListener { play(c) }
            h.more.setOnClickListener { anchor ->
                val pm = PopupMenu(this@MainActivity, anchor)
                pm.menu.add(0, 1, 0, R.string.play)
                pm.menu.add(0, 2, 1, R.string.share)
                pm.menu.add(0, 3, 2, R.string.rename)
                pm.menu.add(0, 4, 3, R.string.delete)
                pm.setOnMenuItemClickListener {
                    when (it.itemId) { 1 -> play(c); 2 -> share(c); 3 -> rename(c); 4 -> delete(c) }
                    true
                }
                pm.show()
            }
        }
    }
}
