package com.shafin.voxbanglapro

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class Api(private val prefs: Prefs) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(90, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.MINUTES)
        .writeTimeout(15, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .build()

    private fun u(p: String) = prefs.serverUrl + p

    private fun ok(r: Response): Response {
        if (!r.isSuccessful) {
            val body = r.body?.string().orEmpty()
            val code = r.code
            r.close()
            val msg = try { JSONObject(body).optString("detail", body) } catch (e: Exception) { body }
            throw IOException("HTTP $code: ${msg.take(300)}")
        }
        return r
    }

    private suspend fun <T> io(b: () -> T): T = withContext(Dispatchers.IO) { b() }

    private fun saveBody(r: Response, dest: File) {
        ok(r).body!!.byteStream().use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
    }

    suspend fun health(base: String = prefs.serverUrl): JSONObject = io {
        client.newCall(Request.Builder().url("$base/health").build()).execute().use { JSONObject(ok(it).body!!.string()) }
    }

    suspend fun wake(): JSONObject {
        var last: Exception? = null
        repeat(8) {
            try { return health() } catch (e: Exception) { last = e; delay(4000) }
        }
        throw last ?: IOException("Server did not wake up")
    }

    suspend fun listVoices(): List<Voice> = io {
        client.newCall(Request.Builder().url(u("/voices")).build()).execute().use {
            val a: JSONArray = JSONObject(ok(it).body!!.string()).getJSONArray("voices")
            (0 until a.length()).map { i -> a.getJSONObject(i).toVoice() }
        }
    }

    suspend fun uploadVoice(slot: Int, name: String, f: File, denoise: Boolean): Voice = io {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("slot", slot.toString())
            .addFormDataPart("name", name)
            .addFormDataPart("denoise", denoise.toString())
            .addFormDataPart("file", f.name, f.asRequestBody("application/octet-stream".toMediaType()))
            .build()
        client.newCall(Request.Builder().url(u("/voices/upload")).post(body).build()).execute()
            .use { JSONObject(ok(it).body!!.string()).toVoice() }
    }

    suspend fun renameVoice(slot: Int, name: String) = io {
        val body = FormBody.Builder().add("name", name).build()
        client.newCall(Request.Builder().url(u("/voices/$slot")).put(body).build()).execute().use { ok(it); Unit }
    }

    suspend fun deleteVoice(slot: Int) = io {
        client.newCall(Request.Builder().url(u("/voices/$slot")).delete().build()).execute().use { Unit }
    }

    suspend fun downloadVoice(slot: Int, dest: File) = io {
        client.newCall(Request.Builder().url(u("/voices/$slot/audio")).build()).execute().use { saveBody(it, dest) }
    }

    suspend fun tts(text: String, voice: String, intensity: Float, speed: Float, pitch: Int, master: Boolean, dest: File) = io {
        val body = FormBody.Builder().add("text", text).add("voice", voice).add("intensity", intensity.toString())
            .add("speed", speed.toString()).add("pitch", pitch.toString()).add("master", master.toString()).build()
        client.newCall(Request.Builder().url(u("/tts")).post(body).build()).execute().use { saveBody(it, dest) }
    }

    suspend fun dubAnalyze(video: File): Pair<String, List<Seg>> = io {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("video", video.name, video.asRequestBody("video/mp4".toMediaType())).build()
        client.newCall(Request.Builder().url(u("/dub/analyze")).post(body).build()).execute().use {
            val j = JSONObject(ok(it).body!!.string())
            val a = j.getJSONArray("segments")
            val segs = (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Seg(o.getDouble("start").toFloat(), o.getDouble("end").toFloat(), o.optString("en"), o.optString("bn"), o.optString("emotion", "neutral"))
            }
            j.getString("job") to segs
        }
    }

    suspend fun dubRender(job: String, segs: List<Seg>, voice: String, vv: Float, bv: Float, duck: Boolean, dest: File) = io {
        val arr = JSONArray()
        segs.forEach { arr.put(JSONObject().put("start", it.start.toDouble()).put("end", it.end.toDouble()).put("bn", it.bn).put("emotion", it.emotion)) }
        val j = JSONObject().put("job", job).put("segments", arr).put("voice", voice)
            .put("voice_vol", vv.toDouble()).put("bgm_vol", bv.toDouble()).put("duck", duck)
        val body = j.toString().toRequestBody("application/json".toMediaType())
        client.newCall(Request.Builder().url(u("/dub/render")).post(body).build()).execute().use { saveBody(it, dest) }
    }
}
