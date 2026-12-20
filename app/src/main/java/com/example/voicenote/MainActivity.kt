package com.example.voicenote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvRecordStatus: TextView
    private lateinit var tvTimer: TextView
    private lateinit var btnRecordToggle: MaterialButton
    private lateinit var tvNoNotes: TextView
    private lateinit var notesContainer: LinearLayout

    private val prefs by lazy {
        getSharedPreferences("voice_note_titles", MODE_PRIVATE)
    }

    private var recorder: MediaRecorder? = null
    private var currentRecordFile: File? = null
    private var isRecording = false
    private var recordStartMs = 0L

    private var player: MediaPlayer? = null
    private var playingFilePath: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val elapsedSec = ((System.currentTimeMillis() - recordStartMs) / 1000).toInt()
            val mins = elapsedSec / 60
            val secs = elapsedSec % 60
            tvTimer.text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
            handler.postDelayed(this, 250)
        }
    }

    private val requestMicPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startRecording()
        } else {
            Toast.makeText(this, "Microphone permission is required to record", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvRecordStatus = findViewById(R.id.tvRecordStatus)
        tvTimer = findViewById(R.id.tvTimer)
        btnRecordToggle = findViewById(R.id.btnRecordToggle)
        tvNoNotes = findViewById(R.id.tvNoNotes)
        notesContainer = findViewById(R.id.notesContainer)

        btnRecordToggle.setOnClickListener {
            if (isRecording) {
                stopRecording()
            } else {
                checkMicAndRecord()
            }
        }

        renderNotes()
    }

    override fun onStop() {
        super.onStop()
        if (isRecording) stopRecording()
        stopPlayback()
    }

    private fun recordingsDir(): File =
        File(filesDir, "recordings").apply { mkdirs() }

    private fun checkMicAndRecord() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startRecording()
        } else {
            requestMicPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        stopPlayback()
        val file = File(recordingsDir(), "note_${System.currentTimeMillis()}.m4a")
        val newRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        try {
            newRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = newRecorder
            currentRecordFile = file
            isRecording = true
            recordStartMs = System.currentTimeMillis()
            tvRecordStatus.text = "Recording..."
            btnRecordToggle.text = "Stop Recording"
            handler.post(timerRunnable)
        } catch (e: Exception) {
            newRecorder.release()
            file.delete()
            Toast.makeText(this, "Could not start recording", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopRecording() {
        isRecording = false
        handler.removeCallbacks(timerRunnable)
        try {
            recorder?.stop()
        } catch (_: Exception) {
            currentRecordFile?.delete()
        } finally {
            recorder?.release()
            recorder = null
            currentRecordFile = null
        }
        tvRecordStatus.text = "Ready to record"
        tvTimer.text = "00:00"
        btnRecordToggle.text = "Start Recording"
        renderNotes()
    }

    private fun togglePlay(file: File) {
        if (playingFilePath == file.absolutePath) {
            stopPlayback()
            renderNotes()
            return
        }

        stopPlayback()
        val mediaPlayer = MediaPlayer()
        try {
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.prepare()
            mediaPlayer.setOnCompletionListener {
                stopPlayback()
                renderNotes()
            }
            mediaPlayer.start()
            player = mediaPlayer
            playingFilePath = file.absolutePath
            renderNotes()
        } catch (e: Exception) {
            mediaPlayer.release()
            Toast.makeText(this, "Could not play recording", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPlayback() {
        try {
            player?.stop()
        } catch (_: Exception) {
        }
        player?.release()
        player = null
        playingFilePath = null
    }

    private fun shareNote(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share voice note"))
    }

    private fun showEditTitleDialog(file: File) {
        val currentTitle = prefs.getString(file.name, "").orEmpty()
        val input = EditText(this).apply {
            hint = "Optional title (leave blank for date)"
            setText(currentTitle)
            setSelection(text.length)
            setPadding(48, 32, 48, 24)
        }

        AlertDialog.Builder(this)
            .setTitle("Edit Voice Note Title")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newTitle = input.text.toString().trim()
                if (newTitle.isBlank()) {
                    prefs.edit().remove(file.name).apply()
                } else {
                    prefs.edit().putString(file.name, newTitle).apply()
                }
                renderNotes()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderNotes() {
        val files = recordingsDir().listFiles()
            ?.filter { it.isFile && it.name.endsWith(".m4a") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

        notesContainer.removeAllViews()
        tvNoNotes.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE

        val dateFmt = SimpleDateFormat("MMM d, hh:mm a", Locale.getDefault())
        val inflater = LayoutInflater.from(this)

        files.forEach { file ->
            val card = inflater.inflate(R.layout.item_voice_note, notesContainer, false)
            val tvTitle = card.findViewById<TextView>(R.id.tvNoteTitle)
            val tvMeta = card.findViewById<TextView>(R.id.tvNoteMeta)
            val btnPlay = card.findViewById<MaterialButton>(R.id.btnPlay)
            val btnEditTitle = card.findViewById<ImageButton>(R.id.btnEditTitle)
            val btnShare = card.findViewById<ImageButton>(R.id.btnShareNote)
            val btnDelete = card.findViewById<ImageButton>(R.id.btnDeleteNote)

            val dateStr = dateFmt.format(Date(file.lastModified()))
            val customTitle = prefs.getString(file.name, "").orEmpty()
            val kb = (file.length() / 1024).coerceAtLeast(1)

            if (customTitle.isNotBlank()) {
                tvTitle.text = customTitle
                tvMeta.text = "$dateStr • $kb KB"
            } else {
                tvTitle.text = dateStr
                tvMeta.text = "$kb KB • M4A audio"
            }

            btnPlay.text = if (playingFilePath == file.absolutePath) "Stop" else "Play"
            btnPlay.setOnClickListener { togglePlay(file) }
            btnEditTitle.setOnClickListener { showEditTitleDialog(file) }
            btnShare.setOnClickListener { shareNote(file) }
            btnDelete.setOnClickListener {
                if (playingFilePath == file.absolutePath) stopPlayback()
                file.delete()
                prefs.edit().remove(file.name).apply()
                renderNotes()
            }

            notesContainer.addView(card)
        }
    }
}
