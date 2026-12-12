package com.shafin.voxbanglapro

import org.json.JSONObject

data class Voice(val slot: Int, val name: String, val seconds: Float, val snr: Float, val accuracy: Int, val denoise: Boolean = false)
data class Preset(val id: String, val name: String, val blurb: String)
data class Seg(val start: Float, val end: Float, val en: String, val bn: String, val emotion: String)
data class GuidedTask(val emotion: String, val bn: String, val en: String)

val PRESETS = listOf(
    Preset("docu", "Deep Documentary Narrator", "Slow, deep, authoritative"),
    Preset("yt", "Energetic YouTuber", "Fast, bright, high energy"),
    Preset("horror", "Horror Storyteller", "Low, slow, ominous"),
    Preset("soft", "Soft Story Voice", "Gentle, warm, bedtime pace"),
    Preset("news", "News Anchor", "Clear, neutral, professional"),
    Preset("anime", "Anime Dub", "High, expressive, playful"),
    Preset("villain", "Villain Bass", "Very deep and menacing"),
    Preset("host", "Cheerful Host", "Upbeat and friendly")
)
val EMOTIONS = listOf("neutral", "excited", "shocked", "serious", "sad", "angry", "whisper", "laugh")
val REACTIONS = listOf("excited", "shocked", "whisper", "angry", "laugh", "sad")
val TASKS = listOf(
    GuidedTask("Excited", "ওয়াও! আজকের দিনটা সত্যিই অসাধারণ, আমি আর অপেক্ষা করতে পারছি না!", "Wow! Today is absolutely amazing, I can't wait any longer!"),
    GuidedTask("Shocked", "কী?! এটা কীভাবে সম্ভব? আমি নিজের চোখকে বিশ্বাস করতে পারছি না!", "What?! How is this possible? I can't believe my eyes!"),
    GuidedTask("Serious", "মন দিয়ে শোনো। এটা খুব গুরুত্বপূর্ণ, আমাদের এখনই সিদ্ধান্ত নিতে হবে।", "Listen carefully. This is very important, we must decide right now."),
    GuidedTask("Sad", "সবকিছু এত শান্ত হয়ে গেছে... তোমাকে আমার খুব মনে পড়ছে।", "Everything has gone so quiet... I miss you so much."),
    GuidedTask("Laughing", "হা হা হা! তুমি এটা সত্যিই বললে? আমি হাসতে হাসতে শেষ হয়ে যাচ্ছি!", "Ha ha ha! Did you really say that? I'm dying of laughter!")
)

fun JSONObject.toVoice() = Voice(
    getInt("slot"), optString("name", "Voice"), optDouble("seconds", 0.0).toFloat(),
    optDouble("snr", 0.0).toFloat(), optInt("accuracy", 0), optBoolean("denoise", false)
)

fun Voice.toJson(): JSONObject = JSONObject().put("slot", slot).put("name", name)
    .put("seconds", seconds.toDouble()).put("snr", snr.toDouble()).put("accuracy", accuracy).put("denoise", denoise)

/** Duration-only accuracy estimate (30s ~75%, 60s ~86%, 90-180s 95%+). Server returns the real value incl. SNR. */
fun estAccuracy(s: Float): Int {
    val pts = listOf(30f to 75f, 60f to 86f, 90f to 95f, 180f to 97f)
    if (s <= 0f) return 0
    if (s < 30f) return (s / 30f * 75f).toInt()
    if (s >= 180f) return 97
    for (i in 0 until pts.size - 1) {
        val (a, b) = pts[i]; val (c, d) = pts[i + 1]
        if (s <= c) return (b + (d - b) * (s - a) / (c - a)).toInt()
    }
    return 97
}

object AutoTag {
    private val rules = listOf(
        "laugh" to Regex("হা ?হা|হাহা|haha|lol|😂", RegexOption.IGNORE_CASE),
        "shocked" to Regex("\\?!|!\\?|বলো কী|অবিশ্বাস্য|unbelievable|no way|what\\?|wow", RegexOption.IGNORE_CASE),
        "angry" to Regex("রাগ|বিরক্ত|থামো|বন্ধ কর|angry|hate|stop it|shut up", RegexOption.IGNORE_CASE),
        "sad" to Regex("দুঃখ|কষ্ট|কান্না|হারিয়ে|একা|মনে পড়ছে|sad|sorry|miss you|cry|alone", RegexOption.IGNORE_CASE),
        "whisper" to Regex("চুপ|ফিসফিস|গোপন|shh+|quiet|secret|whisper", RegexOption.IGNORE_CASE),
        "excited" to Regex("দারুণ|অসাধারণ|চমৎকার|দুর্দান্ত|amazing|awesome|great|yay|fantastic|can't wait", RegexOption.IGNORE_CASE)
    )
    private val splitter = Regex("(?<=[।!?.])\\s+")

    fun apply(text: String): String = text.lines().joinToString("\n") { line ->
        line.split(splitter).joinToString(" ") { s ->
            val t = s.trim()
            if (t.isEmpty() || t.startsWith("[")) s else {
                val tag = rules.firstOrNull { it.second.containsMatchIn(t) }?.first ?: (if (t.endsWith("!")) "excited" else null)
                if (tag != null) "[$tag] $t" else t
            }
        }
    }
}
