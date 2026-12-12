package com.shafin.voxbanglapro

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** 44.1 kHz mono PCM16 recorder writing a WAV file; optional platform NoiseSuppressor. */
class Recorder {
    @Volatile private var running = false
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("MissingPermission")
    fun start(file: File, noiseSuppress: Boolean, onLevel: (Float) -> Unit, onTick: (Float) -> Unit) {
        if (running) return
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 4096) * 2)
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException("Microphone unavailable") }
        val ns: NoiseSuppressor? = if (noiseSuppress && NoiseSuppressor.isAvailable())
            NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true } else null
        running = true
        thread = Thread {
            val raf = RandomAccessFile(file, "rw")
            var total = 0L
            try {
                raf.setLength(0); raf.write(ByteArray(44))
                rec.startRecording()
                val buf = ByteArray(4096)
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) break
                    if (n == 0) continue
                    raf.write(buf, 0, n); total += n
                    var peak = 0
                    var i = 0
                    while (i + 1 < n) {
                        val s = (buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)
                        val a = abs(s); if (a > peak) peak = a
                        i += 2
                    }
                    val lv = (peak / 16000f).coerceIn(0f, 1f)
                    val sec = total / 2f / RATE
                    main.post { onLevel(lv); onTick(sec) }
                }
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                ns?.release(); rec.release()
                header(raf, total); raf.close()
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(2500)
        thread = null
    }

    private fun header(raf: RandomAccessFile, dataLen: Long) {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + dataLen).toInt()); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(RATE); b.putInt(RATE * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataLen.toInt())
        raf.seek(0); raf.write(b.array())
    }

    companion object { const val RATE = 44100 }
}

class AudioPlayer {
    private var mp: MediaPlayer? = null
    var title by mutableStateOf("")
    var loaded by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var pos by mutableStateOf(0)
    var dur by mutableStateOf(1)

    fun load(f: File, name: String, autoPlay: Boolean = true) {
        release()
        val m = MediaPlayer()
        m.setDataSource(f.absolutePath)
        m.prepare()
        m.setOnCompletionListener { playing = false; pos = dur }
        mp = m
        dur = maxOf(m.duration, 1); pos = 0; title = name; loaded = true
        if (autoPlay) toggle()
    }

    fun toggle() {
        val m = mp ?: return
        if (m.isPlaying) { m.pause(); playing = false } else {
            if (pos >= dur - 60) { m.seekTo(0); pos = 0 }
            m.start(); playing = true
        }
    }

    fun seek(ms: Int) { mp?.seekTo(ms); pos = ms }
    fun tick() { mp?.let { pos = it.currentPosition; playing = it.isPlaying } }
    fun release() { mp?.release(); mp = null; playing = false; loaded = false }
}

object Storage {
    fun saveToDownloads(ctx: Context, src: File, displayName: String, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/VoxBanglaPro")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("MediaStore insert failed")
            ctx.contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "VoxBanglaPro").apply { mkdirs() }
            src.copyTo(File(dir, displayName), overwrite = true)
        }
        return "Downloads/VoxBanglaPro/$displayName"
    }

    fun copyUri(ctx: Context, uri: Uri, dest: File) {
        ctx.contentResolver.openInputStream(uri)!!.use { i -> dest.outputStream().use { i.copyTo(it) } }
    }

    fun displayName(ctx: Context, uri: Uri): String =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "video.mp4"

    fun durationSec(ctx: Context, uri: Uri): Float = try {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        r.release()
        ms / 1000f
    } catch (e: Exception) { -1f }
}
