package com.syndicate.app.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.syndicate.app.BuildConfig
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.repository.SyndicateRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Outcome of one proof audit. [usedAi] is false when the local brightness/variance fallback produced it. */
data class AuditResult(
    val score: Int,
    val verdict: String,
    val reason: String,
    val usedAi: Boolean
)

/**
 * The "AI B.S. Detector": looks at a freshly captured proof photo and judges whether it really shows what
 * the task required. Gemini keys use a multimodal flash model, "gsk_" keys use a Groq vision model, and with
 * no key (or any failure) a local brightness/variance check produces a clean fallback. It never throws.
 */
object ProofAuditor {

    const val VERDICT_PASS = "PASS"
    const val VERDICT_SUSPICIOUS = "SUSPICIOUS"
    const val VERDICT_BS = "BS_DETECTED"

    private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
    private val GROQ_VISION_MODELS = listOf(
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "llama-3.2-11b-vision-preview"
    )
    private const val MAX_GEMINI_ATTEMPTS = 3
    private const val MAX_REASON_CHARS = 140

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Fire-and-forget: audits [proofPhotoBase64] on an app-level scope (so leaving the camera screen does not
     * cancel it) and writes the verdict back to the task through the repository and Firestore.
     */
    fun auditInBackground(task: Task, proofPhotoBase64: String) {
        scope.launch {
            val result = auditProofPhoto(task, proofPhotoBase64)
            SyndicateRepository.applyAiAudit(task.id, result.score, result.verdict, result.reason)
        }
    }

    suspend fun auditProofPhoto(task: Task, proofPhotoBase64: String): AuditResult =
        withContext(Dispatchers.IO) {
            try {
                val key = resolveKey()
                if (key.isEmpty()) {
                    return@withContext localFallback(proofPhotoBase64, "No AI key")
                }
                val prompt = buildPrompt(task)
                val raw = if (key.startsWith("gsk_")) {
                    askGroq(prompt, proofPhotoBase64, key)
                } else {
                    askGemini(prompt, proofPhotoBase64, key)
                }
                parseResult(raw) ?: localFallback(proofPhotoBase64, "Unreadable AI reply")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                localFallback(proofPhotoBase64, "AI unavailable")
            }
        }

    /** Same priority as the goal breakdown: saved key, local.properties key, then the shared beta key. */
    private suspend fun resolveKey(): String =
        SyndicateRepository.geminiApiKey.value.trim()
            .ifEmpty { BuildConfig.GEMINI_API_KEY.trim() }
            .ifEmpty { SyndicateRepository.sharedBetaKey().orEmpty() }

    private fun buildPrompt(task: Task): String =
        "You are Syndicate's ruthless AI Proof Auditor. The user committed to task: '${task.action}' " +
            "with required camera proof: '${task.proofDescription}'. Inspect the attached live photo. " +
            "Note that the task title and timestamp are stamped at the bottom of the image by our app" +
            "—ignore that text overlay and judge the actual scene/objects in the photo! " +
            "Return strict JSON: {\"score\": <0-100 int>, \"verdict\": \"PASS\" | \"SUSPICIOUS\" | " +
            "\"BS_DETECTED\", \"reason\": \"<1 punchy sentence under 18 words explaining what you actually " +
            "see vs what was required>\"}"

    // ------------------------------------------------------------------ Gemini

    private fun askGemini(prompt: String, imageBase64: String, apiKey: String): String {
        val headers = mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "x-goog-api-key" to apiKey
        )
        var lastNotFound: GoalDecomposer.HttpStatusException? = null
        for (model in GoalDecomposer.geminiCandidates(apiKey).take(MAX_GEMINI_ATTEMPTS)) {
            val url = "${GoalDecomposer.GEMINI_BASE}/$model:generateContent"
            val thinking = GoalDecomposer.thinkingConfigFor(model)
            try {
                val response = try {
                    GoalDecomposer.httpRequest(url, "POST", headers, geminiBody(prompt, imageBase64, thinking).toString())
                } catch (e: GoalDecomposer.HttpStatusException) {
                    if (e.code == 400 && thinking != null) {
                        GoalDecomposer.httpRequest(url, "POST", headers, geminiBody(prompt, imageBase64, null).toString())
                    } else {
                        throw e
                    }
                }
                val parts = JSONObject(response)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                return buildString {
                    for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text"))
                }
            } catch (e: GoalDecomposer.HttpStatusException) {
                if (e.code != 404) throw e
                lastNotFound = e
            }
        }
        throw lastNotFound ?: java.io.IOException("no Gemini model available")
    }

    private fun geminiBody(prompt: String, imageBase64: String, thinking: JSONObject?): JSONObject {
        val generationConfig = JSONObject()
            .put("maxOutputTokens", 512)
            .put("temperature", 0.2)
            .put("responseMimeType", "application/json")
        if (thinking != null) generationConfig.put("thinkingConfig", thinking)
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", imageBase64)
                )
            )
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", generationConfig)
    }

    // ------------------------------------------------------------------ Groq

    private fun askGroq(prompt: String, imageBase64: String, apiKey: String): String {
        var last: GoalDecomposer.HttpStatusException? = null
        for (model in GROQ_VISION_MODELS) {
            try {
                return try {
                    requestGroq(model, prompt, imageBase64, apiKey, jsonMode = true)
                } catch (e: GoalDecomposer.HttpStatusException) {
                    // Some vision models reject JSON mode alongside images; the prompt asks for JSON anyway.
                    if (e.code != 400) throw e
                    requestGroq(model, prompt, imageBase64, apiKey, jsonMode = false)
                }
            } catch (e: GoalDecomposer.HttpStatusException) {
                if (e.code != 400 && e.code != 404 && e.code != 410) throw e
                last = e
            }
        }
        throw last ?: java.io.IOException("no Groq vision model available")
    }

    private fun requestGroq(
        model: String,
        prompt: String,
        imageBase64: String,
        apiKey: String,
        jsonMode: Boolean
    ): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64"))
            )
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put("max_tokens", 300)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        if (jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        val response = GoalDecomposer.httpRequest(
            url = GROQ_URL,
            method = "POST",
            headers = mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Authorization" to "Bearer $apiKey"
            ),
            body = body.toString()
        )
        return JSONObject(response)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
    }

    // ------------------------------------------------------------------ parsing

    /** Pulls {"score", "verdict", "reason"} out of model text, tolerating code fences and stray prose. */
    private fun parseResult(raw: String): AuditResult? {
        val cleaned = raw.replace("```json", "").replace("```", "").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = runCatching { JSONObject(cleaned.substring(start, end + 1)) }.getOrNull() ?: return null
        if (!json.has("score")) return null
        val score = json.optDouble("score", Double.NaN).takeIf { !it.isNaN() }?.toInt()?.coerceIn(0, 100)
            ?: return null
        val said = json.optString("verdict").trim().uppercase().replace(' ', '_').replace('.', '_').trim('_')
        val verdict = when {
            said == VERDICT_PASS || said == VERDICT_SUSPICIOUS || said == VERDICT_BS -> said
            said.startsWith("BS") || said.contains("B_S") -> VERDICT_BS
            else -> verdictFor(score)
        }
        val reason = json.optString("reason").trim().ifEmpty { defaultReason(verdict) }.take(MAX_REASON_CHARS)
        return AuditResult(score, verdict, reason, usedAi = true)
    }

    private fun verdictFor(score: Int) = when {
        score >= 75 -> VERDICT_PASS
        score >= 40 -> VERDICT_SUSPICIOUS
        else -> VERDICT_BS
    }

    private fun defaultReason(verdict: String) = when (verdict) {
        VERDICT_PASS -> "The photo matches the required proof."
        VERDICT_SUSPICIOUS -> "The photo only partly matches the required proof."
        else -> "This photo does not show the required proof."
    }

    // ------------------------------------------------------------------ offline fallback

    /**
     * Judges the photo by brightness and variance only (no network): black, blown-out or flat frames score low.
     * A healthy-looking photo is capped at "Questionable" because its content cannot be verified offline.
     */
    private fun localFallback(imageBase64: String, why: String): AuditResult {
        return try {
            val bytes = Base64.decode(imageBase64, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 160)
            val bitmap = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return unknownFallback(why)
            val (mean, variance) = brightnessStats(bitmap)
            bitmap.recycle()
            when {
                mean < 25 -> AuditResult(18, VERDICT_BS, "Offline check: the photo is almost pure black, so nothing is provable.", false)
                mean > 240 -> AuditResult(22, VERDICT_BS, "Offline check: the photo is washed out white, so nothing is provable.", false)
                variance < 150 -> AuditResult(32, VERDICT_BS, "Offline check: the frame is flat and blank, with no real scene or objects.", false)
                variance < 600 -> AuditResult(52, VERDICT_SUSPICIOUS, "Offline check: little detail in frame, so the proof is hard to confirm.", false)
                else -> AuditResult(68, VERDICT_SUSPICIOUS, "Offline check: a sharp, well-lit photo, but the scene itself was not AI-verified.", false)
            }
        } catch (e: Exception) {
            unknownFallback(why)
        }
    }

    private fun unknownFallback(why: String) =
        AuditResult(55, VERDICT_SUSPICIOUS, "$why, so this photo could not be checked.", false)

    /** Mean and variance of luminance over a sampled grid, ignoring the bottom band the app stamps on. */
    private fun brightnessStats(bitmap: Bitmap): Pair<Double, Double> {
        val usableHeight = (bitmap.height * 0.84).toInt().coerceAtLeast(1)
        val stepX = maxOf(1, bitmap.width / 48)
        val stepY = maxOf(1, usableHeight / 48)
        var count = 0
        var sum = 0.0
        var sumSq = 0.0
        var y = 0
        while (y < usableHeight) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                sum += luma
                sumSq += luma * luma
                count++
                x += stepX
            }
            y += stepY
        }
        if (count == 0) return 0.0 to 0.0
        val mean = sum / count
        return mean to (sumSq / count - mean * mean).coerceAtLeast(0.0)
    }
}
