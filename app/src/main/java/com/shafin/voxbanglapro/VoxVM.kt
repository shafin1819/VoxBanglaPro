package com.shafin.voxbanglapro

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class VoxVM(private val app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val api = Api(prefs)
    val player = AudioPlayer()

    var serverUrl by mutableStateOf(prefs.serverUrl)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)

    val voices = mutableStateMapOf<Int, Voice>()
    var selected by mutableStateOf("preset:news")

    var text by mutableStateOf("")
    var intensity by mutableFloatStateOf(1f)
    var speed by mutableFloatStateOf(1f)
    var pitch by mutableFloatStateOf(0f)
    var master by mutableStateOf(true)
    var ttsFile by mutableStateOf<File?>(null)

    var dubFile by mutableStateOf<File?>(null)
    var dubName by mutableStateOf<String?>(null)
    var dubJob by mutableStateOf<String?>(null)
    val segs = mutableStateListOf<Seg>()
    var voiceVol by mutableFloatStateOf(1f)
    var bgmVol by mutableFloatStateOf(1f)
    var duck by mutableStateOf(true)
    var dubOut by mutableStateOf<File?>(null)

    var health by mutableStateOf<JSONObject?>(null)
    var healthErr by mutableStateOf<String?>(null)

    init {
        try {
            val a = JSONArray(prefs.voicesJson)
            for (i in 0 until a.length()) a.getJSONObject(i).toVoice().let { voices[it.slot] = it }
        } catch (_: Exception) {}
        task(null) { try { sync(true) } catch (_: Exception) {}; pollHealth() }
    }

    private fun task(label: String?, block: suspend () -> Unit) {
        viewModelScope.launch {
            if (label != null) busy = label
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: e.javaClass.simpleName }
            finally { if (label != null) busy = null }
        }
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    private fun voiceDir() = File(app.filesDir, "voices").apply { mkdirs() }
    fun localFile(slot: Int): File? = voiceDir().listFiles { f -> f.name.startsWith("slot_$slot.") }?.firstOrNull()

    private fun persist() {
        val a = JSONArray()
        voices.values.sortedBy { it.slot }.forEach { a.put(it.toJson()) }
        prefs.voicesJson = a.toString()
    }

    fun voiceLabel(id: String): String = when {
        id.startsWith("preset:") -> PRESETS.firstOrNull { "preset:${it.id}" == id }?.name ?: id
        id.startsWith("slot:") -> id.substringAfter(":").toIntOrNull()?.let { voices[it]?.name } ?: id
        else -> id
    }

    // ── server / health ──
    fun setServer(url: String) {
        prefs.serverUrl = url
        serverUrl = prefs.serverUrl
        health = null
        task(null) { pollHealth() }
    }

    suspend fun ping(url: String): String = try {
        val h = api.health(url.trim().trimEnd('/'))
        "Online - v${h.optString("version")} (${h.optString("status")})"
    } catch (e: Exception) { "Failed: ${e.message}" }

    suspend fun pollHealth() {
        try { health = api.health(); healthErr = null } catch (e: Exception) { healthErr = e.message ?: "offline" }
    }

    fun wake() = task("Waking server (free tier can take ~50s)…") {
        health = api.wake(); healthErr = null
        message = "Server is awake"
        try { sync(true) } catch (_: Exception) {}
    }

    // ── voices ──
    private suspend fun sync(silent: Boolean) {
        val remote = api.listVoices().associateBy { it.slot }
        for ((slot, v) in voices.toMap()) {
            if (slot !in remote) {
                val f = localFile(slot) ?: continue
                voices[slot] = api.uploadVoice(slot, v.name, f, v.denoise)
            }
        }
        for ((slot, r) in remote) {
            if (localFile(slot) == null) api.downloadVoice(slot, File(voiceDir(), "slot_$slot.wav"))
            voices[slot] = r
        }
        voices.keys.toList().forEach { if (it !in remote && localFile(it) == null) voices.remove(it) }
        persist()
        if (!silent) message = "Voices synced (${voices.size})"
    }

    fun syncNow() = task("Syncing voices…") { sync(false) }

    private suspend fun addVoice(slot: Int, name: String, file: File, denoise: Boolean) {
        val v = api.uploadVoice(slot, name, file, denoise)
        withContext(Dispatchers.IO) {
            voiceDir().listFiles { f -> f.name.startsWith("slot_$slot.") }?.forEach { it.delete() }
            file.copyTo(File(voiceDir(), "slot_$slot.${file.extension.ifEmpty { "wav" }}"), true)
        }
        voices[slot] = v
        persist()
        message = "Saved ${v.name} - accuracy ${v.accuracy}%"
    }

    fun importVoice(slot: Int, uri: Uri) = task("Uploading voice…") {
        val secs = Storage.durationSec(app, uri)
        if (secs in 0f..29.9f) throw IOException("Sample is only ${secs.toInt()}s - at least 30s needed")
        val mime = app.contentResolver.getType(uri) ?: ""
        val ext = if (mime.contains("mpeg") || mime.contains("mp3")) "mp3" else "wav"
        val tmp = File(app.cacheDir, "import_$slot.$ext")
        withContext(Dispatchers.IO) { Storage.copyUri(app, uri, tmp) }
        addVoice(slot, "Voice $slot", tmp, true)
    }

    fun importRecorded(slot: Int, name: String, file: File, denoise: Boolean) = task("Uploading recording…") {
        addVoice(slot, name.ifBlank { "Voice $slot" }, file, denoise)
    }

    fun rename(slot: Int, name: String) = task(null) {
        val v = voices[slot] ?: return@task
        api.renameVoice(slot, name)
        voices[slot] = v.copy(name = name); persist()
    }

    fun delete(slot: Int) = task("Deleting voice…") {
        api.deleteVoice(slot)
        withContext(Dispatchers.IO) { voiceDir().listFiles { f -> f.name.startsWith("slot_$slot.") }?.forEach { it.delete() } }
        voices.remove(slot); persist()
        if (selected == "slot:$slot") selected = "preset:news"
    }

    fun playVoice(slot: Int) {
        val f = localFile(slot)
        val v = voices[slot]
        if (f == null || v == null) { message = "No local audio for this slot yet - sync first"; return }
        try { player.load(f, v.name) } catch (e: Exception) { message = "Cannot play: ${e.message}" }
    }

    // ── TTS ──
    fun insertTag(tag: String) { text = text.trimEnd() + (if (text.isBlank()) "" else " ") + "[$tag] " }
    fun autoTag() { text = AutoTag.apply(text) }

    fun synth() = task("Generating speech…") {
        if (text.isBlank()) throw IOException("Type some Bangla or Banglish text first")
        val out = File(app.cacheDir, "tts_${System.currentTimeMillis()}.mp3")
        suspend fun go() = api.tts(text, selected, intensity, speed, pitch.roundToInt(), master, out)
        try { go() } catch (e: IOException) {
            if (e.message?.contains("404") == true && selected.startsWith("slot:")) { sync(true); go() } else throw e
        }
        ttsFile = out
        player.load(out, "Speech - ${voiceLabel(selected)}")
    }

    fun saveTts() {
        val f = ttsFile ?: return
        task("Saving MP3…") {
            val where = withContext(Dispatchers.IO) { Storage.saveToDownloads(app, f, "VoxBangla_${stamp()}.mp3", "audio/mpeg") }
            message = "Saved to $where"
        }
    }

    // ── Dubbing ──
    fun pickVideo(uri: Uri) = task("Loading video…") {
        val f = File(app.cacheDir, "dub_in.mp4")
        val name = withContext(Dispatchers.IO) { Storage.copyUri(app, uri, f); Storage.displayName(app, uri) }
        dubFile = f; dubName = "$name - ${f.length() / 1_048_576} MB"
        dubJob = null; dubOut = null; segs.clear()
    }

    fun analyze() = task("Analyzing video - transcribe, translate, separate (can take minutes)…") {
        val f = dubFile ?: throw IOException("Pick an MP4 first")
        val (job, list) = api.dubAnalyze(f)
        dubJob = job; dubOut = null
        segs.clear(); segs.addAll(list)
        message = "Found ${list.size} segments"
    }

    fun render() = task("Rendering dubbed video…") {
        val job = dubJob ?: throw IOException("Run Analyze first")
        val out = File(app.cacheDir, "dub_out_${System.currentTimeMillis()}.mp4")
        try {
            api.dubRender(job, segs.toList(), selected, voiceVol, bgmVol, duck, out)
        } catch (e: IOException) {
            if (e.message?.contains("404") == true) throw IOException("Job expired on the server (it restarted) - run Analyze again")
            throw e
        }
        dubOut = out
        message = "Dub ready - preview below"
    }

    fun saveDub() {
        val f = dubOut ?: return
        task("Saving MP4…") {
            val where = withContext(Dispatchers.IO) { Storage.saveToDownloads(app, f, "VoxBangla_Dub_${stamp()}.mp4", "video/mp4") }
            message = "Saved to $where"
        }
    }

    override fun onCleared() { player.release(); super.onCleared() }
}
