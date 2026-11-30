package com.example.splitmp3

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.Locale

class MainActivity : Activity() {

    private companion object {
        const val REQ_OPEN = 1001
        const val REQ_SAVE = 1002
    }

    private lateinit var btnOpen: Button
    private lateinit var btnPlay: Button
    private lateinit var btnBack: Button
    private lateinit var btnForward: Button
    private lateinit var btnMarkA: Button
    private lateinit var btnMarkB: Button
    private lateinit var btnDeleteSelection: Button
    private lateinit var btnClearMarks: Button
    private lateinit var btnSplit: Button
    private lateinit var btnSave: Button
    private lateinit var btnReset: Button
    private lateinit var tvFile: TextView
    private lateinit var tvTime: TextView
    private lateinit var tvMarkA: TextView
    private lateinit var tvMarkB: TextView
    private lateinit var tvRange: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvVersion: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var progressBar: ProgressBar

    private val uiHandler = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var workingFile: File? = null
    private var originalFile: File? = null
    private var sourceName = "audio.mp3"
    private var durationMs = 0L
    private var markA: Long? = null
    private var markB: Long? = null
    private var isEditing = false
    private var userSeeking = false
    private var startCut = false
    private var endCut = false
    private val middleCutsMs = ArrayList<Long>()

    private val ticker = object : Runnable {
        override fun run() {
            val currentPlayer = player ?: return
            if (currentPlayer.isPlaying && !userSeeking) {
                seekBar.progress = currentPlayer.currentPosition.coerceIn(0, seekBar.max)
                updateTime()
            }
            uiHandler.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        setupListeners()
        updateMarks()
        updateControls()
    }

    private fun bindViews() {
        btnOpen = findViewById(R.id.btnOpen)
        btnPlay = findViewById(R.id.btnPlay)
        btnBack = findViewById(R.id.btnBack)
        btnForward = findViewById(R.id.btnForward)
        btnMarkA = findViewById(R.id.btnMarkA)
        btnMarkB = findViewById(R.id.btnMarkB)
        btnDeleteSelection = findViewById(R.id.btnDeleteSelection)
        btnClearMarks = findViewById(R.id.btnClearMarks)
        btnSplit = findViewById(R.id.btnSplit)
        btnSave = findViewById(R.id.btnSave)
        btnReset = findViewById(R.id.btnReset)
        tvFile = findViewById(R.id.tvFile)
        tvTime = findViewById(R.id.tvTime)
        tvMarkA = findViewById(R.id.tvMarkA)
        tvMarkB = findViewById(R.id.tvMarkB)
        tvRange = findViewById(R.id.tvRange)
        tvStatus = findViewById(R.id.tvStatus)
        tvVersion = findViewById(R.id.tvVersion)
        seekBar = findViewById(R.id.seekBar)
        progressBar = findViewById(R.id.progressBar)
    }

    private fun setupListeners() {
        btnOpen.setOnClickListener { pickFile() }
        btnPlay.setOnClickListener { togglePlay() }
        btnBack.setOnClickListener { seekRelative(-5000) }
        btnForward.setOnClickListener { seekRelative(5000) }
        btnMarkA.setOnClickListener { markStart() }
        btnMarkB.setOnClickListener { markEnd() }
        btnDeleteSelection.setOnClickListener { confirmDeleteSelection() }
        btnClearMarks.setOnClickListener { clearMarks() }
        btnSplit.setOnClickListener { showSplitDialog() }
        btnSave.setOnClickListener { saveResult() }
        btnReset.setOnClickListener { resetOriginal() }
        tvMarkA.setOnClickListener { jumpToMark(markA) }
        tvMarkB.setOnClickListener { jumpToMark(markB) }
        tvVersion.setOnClickListener { showAbout() }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    player?.seekTo(progress)
                    tvTime.text = getString(
                        R.string.time_format,
                        formatTime(progress.toLong()),
                        formatTime(durationMs)
                    )
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                userSeeking = false
            }
        })
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, REQ_OPEN)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_OPEN -> loadFromUri(uri)
            REQ_SAVE -> saveToUri(uri)
        }
    }

    private fun loadFromUri(uri: Uri) {
        releasePlayer()
        durationMs = 0L
        updateTime()
        setBusy(true)
        status("正在读取文件…")

        Thread {
            var error: String? = null
            var loadedName = "audio.mp3"
            var loadedOriginal: File? = null
            var loadedWorking: File? = null

            try {
                val dir = File(cacheDir, "splitmp3")
                if (!dir.exists() && !dir.mkdirs()) {
                    throw IOException("无法创建缓存目录")
                }

                val incoming = File(dir, "incoming.mp3")
                val original = File(dir, "original.mp3")
                val working = File(dir, "working.mp3")

                copyUri(uri, incoming)
                Mp3Parser.parse(incoming)
                incoming.copyTo(original, overwrite = true)
                incoming.copyTo(working, overwrite = true)
                incoming.delete()

                loadedName = queryName(uri)
                loadedOriginal = original
                loadedWorking = working
            } catch (e: Exception) {
                error = e.message ?: "无法读取文件"
            }

            runOnUiThread {
                setBusy(false)
                if (error != null) {
                    status("打开失败：$error")
                    val previous = workingFile
                    if (previous != null && previous.exists()) {
                        loadPlayer(previous)
                    }
                } else {
                    originalFile = loadedOriginal
                    workingFile = loadedWorking
                    sourceName = loadedName
                    tvFile.text = sourceName
                    resetCutPoints()
                    clearMarks()
                    loadPlayer(loadedWorking!!)
                    status("已载入，时长 ${formatTime(durationMs)}")
                }
                updateControls()
            }
        }.start()
    }

    private fun copyUri(uri: Uri, destination: File) {
        val input = contentResolver.openInputStream(uri)
            ?: throw IOException("无法读取所选文件")
        input.use { source ->
            destination.outputStream().use { target ->
                source.copyTo(target)
            }
        }
    }

    private fun queryName(uri: Uri): String {
        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        val name = cursor.getString(index)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "audio.mp3"
    }

    private fun loadPlayer(file: File) {
        releasePlayer()
        try {
            val newPlayer = MediaPlayer()
            newPlayer.setDataSource(file.absolutePath)
            newPlayer.prepare()
            newPlayer.setOnCompletionListener {
                btnPlay.text = getString(R.string.play)
                updateTime()
            }

            player = newPlayer
            durationMs = newPlayer.duration.toLong().coerceAtLeast(0L)
            if (durationMs <= 0L) {
                try {
                    durationMs = Mp3Parser.parse(file).durationMs
                } catch (_: Exception) {
                }
            }

            seekBar.max = durationMs.coerceAtLeast(1L).toInt()
            seekBar.progress = 0
            btnPlay.text = getString(R.string.play)
            updateTime()
            startTicker()
        } catch (e: Exception) {
            player = null
            durationMs = 0L
            status("播放失败：${e.message ?: "未知错误"}")
        }
    }

    private fun releasePlayer() {
        uiHandler.removeCallbacks(ticker)
        val oldPlayer = player
        player = null
        if (oldPlayer != null) {
            try {
                oldPlayer.stop()
            } catch (_: Exception) {
            }
            oldPlayer.release()
        }
    }

    private fun startTicker() {
        uiHandler.removeCallbacks(ticker)
        uiHandler.post(ticker)
    }

    private fun togglePlay() {
        val currentPlayer = player ?: return
        if (currentPlayer.isPlaying) {
            currentPlayer.pause()
            btnPlay.text = getString(R.string.play)
        } else {
            if (currentPlayer.currentPosition.toLong() >= durationMs - 100) {
                currentPlayer.seekTo(0)
            }
            currentPlayer.start()
            btnPlay.text = getString(R.string.pause)
        }
        updateTime()
    }

    private fun seekRelative(deltaMs: Int) {
        val currentPlayer = player ?: return
        val target = (currentPlayer.currentPosition + deltaMs)
            .coerceIn(0, durationMs.toInt().coerceAtLeast(0))
        currentPlayer.seekTo(target)
        seekBar.progress = target
        updateTime()
    }

    private fun jumpToMark(position: Long?) {
        if (isEditing) return
        val currentPlayer = player ?: return
        val target = position ?: return
        currentPlayer.seekTo(target.toInt())
        seekBar.progress = target.toInt()
        if (!currentPlayer.isPlaying) {
            currentPlayer.start()
            btnPlay.text = getString(R.string.pause)
        }
        updateTime()
        status(getString(R.string.jumped_to, formatTime(target)))
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(R.string.about_message)
            .setPositiveButton(R.string.about_ok, null)
            .show()
    }

    private fun markStart() {
        val currentPlayer = player ?: return
        val position = currentPlayer.currentPosition.toLong()
        markA = position
        val currentEnd = markB
        if (currentEnd != null && currentEnd <= position) {
            markB = null
        }
        updateMarks()
        updateControls()
        status("已标记起点：${formatTime(position)}")
    }

    private fun markEnd() {
        val currentPlayer = player ?: return
        val position = currentPlayer.currentPosition.toLong()
        val currentStart = markA
        if (currentStart != null && position <= currentStart) {
            status("终点必须晚于起点")
            return
        }
        markB = position
        updateMarks()
        updateControls()
        status("已标记终点：${formatTime(position)}")
    }

    private fun clearMarks() {
        markA = null
        markB = null
        updateMarks()
        updateControls()
    }

    private fun updateMarks() {
        val aText = markA?.let { formatTime(it) } ?: "—"
        val bText = markB?.let { formatTime(it) } ?: "—"
        val start = markA
        val end = markB
        tvMarkA.text = getString(R.string.mark_a_value, aText)
        tvMarkB.text = getString(R.string.mark_b_value, bText)
        tvMarkA.isEnabled = start != null
        tvMarkB.isEnabled = end != null
        tvMarkA.alpha = if (start != null) 1f else 0.62f
        tvMarkB.alpha = if (end != null) 1f else 0.62f
        tvRange.text = if (start != null && end != null && end > start) {
            getString(R.string.range_value, formatTime(end - start))
        } else {
            getString(R.string.range_empty)
        }
    }

    private fun confirmDeleteSelection() {
        val start = markA
        val end = markB
        if (start == null || end == null) {
            status("请先标记起点 A 和终点 B")
            return
        }
        if (end <= start) {
            status("终点必须晚于起点")
            return
        }

        AlertDialog.Builder(this)
            .setTitle("删除选区")
            .setMessage(
                "将删除 ${formatTime(start)} 到 ${formatTime(end)} 之间的音频" +
                    "（${formatTime(end - start)}）。\n\n处理后可试听，满意再保存。"
            )
            .setPositiveButton("删除") { _, _ ->
                applyDelete(start, end, "已删除选区")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSplitDialog() {
        val currentPlayer = player ?: return
        val position = currentPlayer.currentPosition.toLong().coerceIn(0L, durationMs)
        if (position <= 0L || position >= durationMs) {
            status("请先把播放位置定位到音频中间")
            return
        }

        val options = arrayOf("删除前半段，保留后半段", "删除后半段，保留前半段")
        AlertDialog.Builder(this)
            .setTitle("在 ${formatTime(position)} 处分割")
            .setItems(options) { _, which ->
                if (which == 0) {
                    applyDelete(0L, position, "已删除前半段")
                } else {
                    applyDelete(position, durationMs, "已删除后半段")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyDelete(startMs: Long, endMs: Long, successMessage: String) {
        if (isEditing) return
        val source = workingFile ?: return
        val start = startMs.coerceIn(0L, durationMs)
        val end = endMs.coerceIn(0L, durationMs)
        if (end <= start) {
            status("要删除的区间无效")
            return
        }

        val oldDuration = durationMs
        val oldStartCut = startCut
        val oldEndCut = endCut
        val oldMiddleCuts = middleCutsMs.toList()

        releasePlayer()
        setBusy(true)
        status("正在处理，请稍候…")

        Thread {
            var error: String? = null
            var newDuration = (oldDuration - (end - start)).coerceAtLeast(0L)
            val temp = File(source.parentFile, "edit_${System.currentTimeMillis()}.mp3")

            try {
                Mp3Editor.deleteRange(source, temp, start, end)
                if (!temp.renameTo(source)) {
                    temp.copyTo(source, overwrite = true)
                }
                try {
                    newDuration = Mp3Parser.parse(source).durationMs
                } catch (_: Exception) {
                }
            } catch (e: Exception) {
                error = e.message ?: "处理失败"
            } finally {
                if (temp.exists()) temp.delete()
            }

            runOnUiThread {
                setBusy(false)
                if (error != null) {
                    status("处理失败：$error")
                    loadPlayer(source)
                } else {
                    updateCutPointsAfterDelete(
                        oldDuration,
                        newDuration,
                        start,
                        end,
                        oldStartCut,
                        oldEndCut,
                        oldMiddleCuts
                    )
                    clearMarks()
                    loadPlayer(source)
                    status("$successMessage，新时长 ${formatTime(durationMs)}")
                }
                updateControls()
            }
        }.start()
    }

    private fun resetCutPoints() {
        startCut = false
        endCut = false
        middleCutsMs.clear()
    }

    private fun updateCutPointsAfterDelete(
        oldDuration: Long,
        newDuration: Long,
        start: Long,
        end: Long,
        oldStartCut: Boolean,
        oldEndCut: Boolean,
        oldMiddleCuts: List<Long>
    ) {
        val removed = (oldDuration - newDuration).coerceAtLeast(0L)
        val updated = ArrayList<Long>()

        for (cut in oldMiddleCuts) {
            val shifted = when {
                cut <= start -> cut
                cut >= end -> cut - removed
                else -> null
            }
            if (shifted != null) updated.add(shifted)
        }

        if (start > 0L && end < oldDuration) {
            updated.add(start)
        }

        startCut = oldStartCut || start <= 0L
        endCut = oldEndCut || end >= oldDuration

        val sorted = updated.filter { it > 0L && it < newDuration }.sorted()
        middleCutsMs.clear()
        var previous = Long.MIN_VALUE
        for (cut in sorted) {
            if (cut - previous > 5L) {
                middleCutsMs.add(cut)
                previous = cut
            }
        }
    }

    private fun saveResult() {
        val file = workingFile ?: return
        if (!file.exists()) {
            status("没有可保存的文件")
            return
        }

        val base = sourceName.substringBeforeLast('.', sourceName).ifBlank { "audio" }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/mpeg"
            putExtra(Intent.EXTRA_TITLE, "${base}_edited.mp3")
        }
        startActivityForResult(intent, REQ_SAVE)
    }

    private fun saveToUri(uri: Uri) {
        val file = workingFile ?: return
        val fadeStart = startCut
        val fadeEnd = endCut
        val fadeMiddles = middleCutsMs.toList()
        val hasCuts = fadeStart || fadeEnd || fadeMiddles.isNotEmpty()

        setBusy(true)
        status("正在保存…")

        Thread {
            var error: String? = null
            var temp: File? = null
            try {
                val sourceFile = if (hasCuts) {
                    val faded = File(cacheDir, "faded_${System.currentTimeMillis()}.mp3")
                    temp = faded
                    Mp3Editor.applyFades(file, faded, fadeStart, fadeEnd, fadeMiddles)
                    faded
                } else {
                    file
                }

                val output = contentResolver.openOutputStream(uri, "w")
                    ?: throw IOException("无法写入所选位置")
                output.use { target ->
                    sourceFile.inputStream().use { source ->
                        source.copyTo(target)
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "保存失败"
            } finally {
                temp?.delete()
            }

            runOnUiThread {
                setBusy(false)
                status(if (error == null) "已保存到所选位置" else "保存失败：$error")
            }
        }.start()
    }

    private fun resetOriginal() {
        val original = originalFile ?: return
        val working = workingFile ?: return

        AlertDialog.Builder(this)
            .setTitle("还原原始音频")
            .setMessage("将丢弃当前所有修改，回到最初载入的文件。")
            .setPositiveButton("还原") { _, _ ->
                releasePlayer()
                setBusy(true)
                status("正在还原…")

                Thread {
                    var error: String? = null
                    try {
                        original.copyTo(working, overwrite = true)
                    } catch (e: Exception) {
                        error = e.message ?: "还原失败"
                    }

                    runOnUiThread {
                        setBusy(false)
                        if (error == null) {
                            resetCutPoints()
                            clearMarks()
                            loadPlayer(working)
                            status("已还原到最初载入的音频")
                        } else {
                            status("还原失败：$error")
                        }
                        updateControls()
                    }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateTime() {
        val current = player?.currentPosition?.toLong() ?: 0L
        tvTime.text = getString(R.string.time_format, formatTime(current), formatTime(durationMs))
    }

    private fun updateControls() {
        val busy = isEditing
        val hasPlayer = player != null
        val hasFile = workingFile != null
        val start = markA
        val end = markB

        btnOpen.isEnabled = !busy
        btnPlay.isEnabled = !busy && hasPlayer
        btnBack.isEnabled = !busy && hasPlayer
        btnForward.isEnabled = !busy && hasPlayer
        btnMarkA.isEnabled = !busy && hasPlayer
        btnMarkB.isEnabled = !busy && hasPlayer
        btnDeleteSelection.isEnabled = !busy && hasPlayer && start != null && end != null && end > start
        btnClearMarks.isEnabled = !busy && (start != null || end != null)
        btnSplit.isEnabled = !busy && hasPlayer
        btnSave.isEnabled = !busy && hasFile
        btnReset.isEnabled = !busy && hasFile && originalFile != null
        seekBar.isEnabled = !busy && hasPlayer
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun setBusy(busy: Boolean) {
        isEditing = busy
        updateControls()
    }

    private fun status(message: String) {
        tvStatus.text = message
    }

    private fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalTenths = safe / 100
        val tenths = totalTenths % 10
        val totalSeconds = totalTenths / 10
        val seconds = totalSeconds % 60
        val minutes = totalSeconds / 60
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    override fun onPause() {
        super.onPause()
        val currentPlayer = player
        if (currentPlayer != null && currentPlayer.isPlaying) {
            currentPlayer.pause()
            btnPlay.text = getString(R.string.play)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}
