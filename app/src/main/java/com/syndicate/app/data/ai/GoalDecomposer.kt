package com.syndicate.app.data.ai

import com.syndicate.app.data.model.TimeWindow
import com.syndicate.app.data.repository.SyndicateRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class GeneratedTask(
    val action: String,
    val timeWindow: String,
    val proofDescription: String
)

data class DecomposeResult(
    val tasks: List<GeneratedTask>,
    /** True when the tasks came from an AI provider, false when the offline planner produced them. */
    val usedAi: Boolean,
    /** Human-readable explanation when the offline planner was used. */
    val note: String?
)

/**
 * Turns a vague goal into concrete implementation intentions (action, time window, live proof).
 * Keys starting with "gsk_" go to Groq, anything else to Gemini, both over plain HTTPS. With no key,
 * or whenever a request fails, a keyword-driven offline planner produces the tasks instead.
 */
object GoalDecomposer {

    const val DEFAULT_WINDOW = "16:00 - 20:00"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 40_000
    internal const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
    private const val GROQ_MODEL = "llama-3.3-70b-versatile"
    private const val DIRECT_FALLBACK_MODEL = "gemini-flash-latest"
    private const val MAX_MODEL_ATTEMPTS = 3

    /** Fastest non-pro flash models first. */
    private val PREFERRED_MODELS = listOf(
        "gemini-2.0-flash",
        "gemini-2.5-flash-lite",
        "gemini-3-flash-preview",
        "gemini-flash-latest"
    )
    private val EXCLUDED_MODEL_PARTS = listOf("pro", "image", "tts", "audio", "live", "embedding", "thinking", "robotics")

    private val WINDOW_REGEX = Regex("""^\s*([01]?\d|2[0-3]):([0-5]\d)\s*-\s*([01]?\d|2[0-3]):([0-5]\d)\s*$""")

    private var cachedKey: String? = null
    private var cachedModels: List<String> = emptyList()

    /** Length in minutes of a valid "HH:MM - HH:MM" window, or null when it is malformed. */
    fun windowMinutes(window: String): Int? =
        parseWindow(window)?.takeIf { it.second > it.first }?.let { it.second - it.first }

    fun isValidWindow(window: String): Boolean {
        val range = parseWindow(window) ?: return false
        return range.second > range.first
    }

    suspend fun decompose(goal: String, window: String, count: Int, apiKey: String): DecomposeResult =
        withContext(Dispatchers.IO) {
            val n = count.coerceIn(1, 3)
            // A blank or invalid window means "let the AI pick the best time for this goal".
            val promptWindow: String? = window.trim().takeIf { isValidWindow(it) }
            val planWindow = promptWindow ?: explicitWindow(goal) ?: DEFAULT_WINDOW
            // A key the user typed, saved or compiled in wins; otherwise fall back to the shared beta key
            // the founder keeps in Firestore config/beta so testers need no key of their own.
            val key = apiKey.trim().ifEmpty { SyndicateRepository.sharedBetaKey().orEmpty() }
            if (key.isEmpty()) {
                return@withContext DecomposeResult(
                    tasks = offlinePlan(goal, planWindow, n),
                    usedAi = false,
                    note = "No AI API key set, so the offline planner built these."
                )
            }
            val provider = if (key.startsWith("gsk_")) "Groq" else "Gemini"
            try {
                val tasks = if (provider == "Groq") {
                    askGroq(goal, promptWindow, planWindow, n, key)
                } else {
                    askGemini(goal, promptWindow, planWindow, n, key)
                }
                DecomposeResult(tasks = tasks, usedAi = true, note = null)
            } catch (e: Exception) {
                DecomposeResult(
                    tasks = offlinePlan(goal, planWindow, n),
                    usedAi = false,
                    note = "$provider was unavailable (${e.message?.take(140) ?: e.javaClass.simpleName}); " +
                        "the offline planner built these."
                )
            }
        }

    // ------------------------------------------------------------------ shared

    internal class HttpStatusException(val code: Int, message: String) : IOException(message)

    private const val CAMERA_PROOF_RULE = """CAMERA PROOF REALITY RULE: The user captures proof using their OWN smartphone's live rear/front camera inside the Syndicate app. NEVER ask the user to take a photo OF their own phone screen from across the room, and NEVER ask them to take a photo of themselves sleeping in bed from the doorway. Every proof must be a physically possible first-person live camera shot (for sleep: "Photo of bedroom lights off, bed turned down, and toothbrush/alarm clock on nightstand at 23:15 before plugging phone in across the room"; for SAT/study: "Photo of laptop screen or handwritten scratch paper with today's date")."""

    private fun buildPrompt(goal: String, window: String?, count: Int, wrapped: Boolean): String {
        val shape = if (wrapped) "a JSON object {\"tasks\": [ ... ]} holding $count objects" else "a JSON array of $count objects"
        val timing = if (window != null) {
            "Preferred window today: $window (24h clock). If the goal itself names a specific time, schedule around that time instead."
        } else {
            "Pick the best time of day for this goal yourself. If the goal names a specific time (\"sleep by 11:30\", \"wake up at 6am\", \"gym at 7pm\"), schedule the window around that time, e.g. \"22:45 - 23:30\" for sleeping by 11:30 PM. Bedtimes are PM."
        }
        return """
            Turn this goal into exactly $count Implementation Intention task(s) for TODAY.
            Goal: "$goal"
            $timing
            Time windows use the format "HH:MM - HH:MM" (24h), must not cross midnight, and must not overlap.
            Each task must be clearly distinct; never split a simple single habit into redundant tasks or pad the list.
            $CAMERA_PROOF_RULE
            Return ONLY $shape, no prose, no markdown. Each object has exactly these string fields:
            "action": specific, measurable, starts with a verb, under 90 characters.
            "timeWindow": "HH:MM - HH:MM".
            "proofDescription": a live-camera photo that proves completion and is physically possible to take.
        """.trimIndent()
    }

    internal fun httpRequest(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val reason = runCatching {
                    val error = JSONObject(text).get("error")
                    if (error is JSONObject) error.getString("message") else error.toString()
                }.getOrDefault(text)
                throw HttpStatusException(code, "HTTP $code: ${reason.take(120)}")
            }
            return text
        } finally {
            connection.disconnect()
        }
    }

    /** Pulls the task array out of model text, tolerating code fences and a {"tasks": [...]} wrapper. */
    private fun parseTasks(raw: String, fallbackWindow: String, count: Int): List<GeneratedTask> {
        val cleaned = raw.replace("```json", "").replace("```", "").trim()
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        if (start < 0 || end <= start) throw IOException("the model returned no JSON array")
        val array = JSONArray(cleaned.substring(start, end + 1))

        val slots = splitWindow(fallbackWindow, count)
        val tasks = mutableListOf<GeneratedTask>()
        for (i in 0 until minOf(array.length(), count)) {
            val item = array.optJSONObject(i) ?: continue
            val action = item.optString("action").trim()
            val proof = item.optString("proofDescription").trim()
            if (action.isEmpty() || proof.isEmpty()) continue
            // Respect any well-formed time from the model (it may follow a time named in the goal);
            // only a malformed or reversed window is replaced by an evenly split slot.
            val proposedRange = parseWindow(item.optString("timeWindow").trim())
            val finalWindow = if (proposedRange != null && proposedRange.second > proposedRange.first) {
                formatWindow(proposedRange.first, proposedRange.second)
            } else {
                slots[i]
            }
            tasks += GeneratedTask(action = action, timeWindow = finalWindow, proofDescription = proof)
        }
        if (tasks.isEmpty()) throw IOException("the model returned no usable tasks")
        return tasks
    }

    // ------------------------------------------------------------------ Groq

    private fun askGroq(
        goal: String,
        window: String?,
        planWindow: String,
        count: Int,
        apiKey: String
    ): List<GeneratedTask> {
        val body = JSONObject()
            .put("model", GROQ_MODEL)
            .put("temperature", 0.4)
            .put("max_tokens", 600)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put(
                                "content",
                                "You are a behavioral-science coach. You reply with JSON only. $CAMERA_PROOF_RULE"
                            )
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", buildPrompt(goal, window, count, wrapped = true))
                    )
            )
        val response = httpRequest(
            url = GROQ_URL,
            method = "POST",
            headers = mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Authorization" to "Bearer $apiKey"
            ),
            body = body.toString()
        )
        val text = JSONObject(response)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
        return parseTasks(text, planWindow, count)
    }

    // ------------------------------------------------------------------ Gemini

    private fun askGemini(
        goal: String,
        window: String?,
        planWindow: String,
        count: Int,
        apiKey: String
    ): List<GeneratedTask> {
        val prompt = buildPrompt(goal, window, count, wrapped = false)
        val candidates = geminiCandidates(apiKey)
        var lastNotFound: IOException? = null
        for (model in candidates.take(MAX_MODEL_ATTEMPTS)) {
            try {
                return parseTasks(requestGemini(model, prompt, apiKey), planWindow, count)
            } catch (e: HttpStatusException) {
                if (e.code != 404) throw e
                lastNotFound = e
            }
        }
        throw lastNotFound ?: IOException("no Gemini model available")
    }

    /**
     * Models to try, best first. Asks the API which models this key can use and keeps the fast flash
     * ones; if that listing fails, goes straight to gemini-flash-latest so no time is lost on 404 hops.
     */
    internal fun geminiCandidates(apiKey: String): List<String> {
        if (cachedKey == apiKey && cachedModels.isNotEmpty()) return cachedModels
        val ordered = try {
            val response = httpRequest(
                url = "$GEMINI_BASE?key=$apiKey",
                method = "GET",
                headers = mapOf("x-goog-api-key" to apiKey),
                body = null
            )
            val models = JSONObject(response).optJSONArray("models") ?: JSONArray()
            val usable = (0 until models.length()).mapNotNull { index ->
                val model = models.optJSONObject(index) ?: return@mapNotNull null
                val methods = model.optJSONArray("supportedGenerationMethods")
                val canGenerate = methods != null &&
                    (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                if (canGenerate) model.optString("name").removePrefix("models/") else null
            }
            val preferred = PREFERRED_MODELS.filter { it in usable }
            val otherFlash = usable.filter { name ->
                val lower = name.lowercase(Locale.ROOT)
                "flash" in lower && name !in preferred && EXCLUDED_MODEL_PARTS.none { it in lower }
            }
            (preferred + otherFlash).ifEmpty { listOf(DIRECT_FALLBACK_MODEL) }
        } catch (e: IOException) {
            listOf(DIRECT_FALLBACK_MODEL)
        }
        cachedKey = apiKey
        cachedModels = ordered
        return ordered
    }

    private fun requestGemini(model: String, prompt: String, apiKey: String): String {
        val url = "$GEMINI_BASE/$model:generateContent"
        val headers = mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "x-goog-api-key" to apiKey
        )
        // Thinking models can burn the whole output budget before answering, so ask for minimal
        // thinking first and retry without that setting if the model rejects it.
        val thinking = thinkingConfigFor(model)
        val text = try {
            httpRequest(url, "POST", headers, geminiBody(prompt, thinking).toString())
        } catch (e: HttpStatusException) {
            if (e.code == 400 && thinking != null) {
                httpRequest(url, "POST", headers, geminiBody(prompt, null).toString())
            } else {
                throw e
            }
        }
        val parts = JSONObject(text)
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
        return buildString {
            for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text"))
        }
    }

    internal fun thinkingConfigFor(model: String): JSONObject? = when {
        "2.5" in model -> JSONObject().put("thinkingBudget", 0)
        "gemini-3" in model || "latest" in model -> JSONObject().put("thinkingLevel", "minimal")
        else -> null
    }

    private fun geminiBody(prompt: String, thinking: JSONObject?): JSONObject {
        val generationConfig = JSONObject()
            .put("maxOutputTokens", 1024)
            .put("temperature", 0.4)
            .put("responseMimeType", "application/json")
        if (thinking != null) generationConfig.put("thinkingConfig", thinking)
        return JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            .put("generationConfig", generationConfig)
    }

    // ------------------------------------------------------------------ offline planner

    private enum class Domain { SLEEP, STUDY, FITNESS, CODING, READING, GENERAL }

    private val TIME_REGEX =
        Regex("""(?i)\b(\d{1,2})(?::([0-5]\d))?\s*(am|pm)\b|\b([01]?\d|2[0-3]):([0-5]\d)\b""")

    /**
     * Builds a window around a time named in the goal ("sleep by 11:30" gives 22:45 - 23:30,
     * "gym at 7pm" gives 19:00 - 20:00), or null when the goal names no time.
     */
    private fun explicitWindow(goal: String): String? {
        val match = TIME_REGEX.find(goal) ?: return null
        val g = goal.lowercase(Locale.ROOT)
        val sleepLike = detectDomain(goal) == Domain.SLEEP
        val minutes = if (match.groupValues[3].isNotEmpty()) {
            val hour = match.groupValues[1].toInt() % 12 + if (match.groupValues[3].equals("pm", true)) 12 else 0
            val minute = match.groupValues[2].ifEmpty { "0" }.toInt()
            hour * 60 + minute
        } else {
            var hour = match.groupValues[4].toInt()
            val minute = match.groupValues[5].toInt()
            // Bedtimes written without am/pm ("sleep by 11:30") mean the evening.
            if (sleepLike && !g.contains("wake") && hour in 8..11) hour += 12
            hour * 60 + minute
        }
        val deadline = sleepLike || Regex("""\b(by|before)\b""").containsMatchIn(g)
        val start = if (deadline) (minutes - 45).coerceAtLeast(0) else minutes
        val end = if (deadline) minutes else (minutes + 60).coerceAtMost(23 * 60 + 59)
        return if (end > start) formatWindow(start, end) else null
    }

    private fun detectDomain(goal: String): Domain {
        val g = goal.lowercase(Locale.ROOT)
        fun has(vararg words: String) = words.any { g.contains(it) }
        return when {
            has("sleep", "bedtime", "go to bed", "wake up", "wake-up") -> Domain.SLEEP
            has("gym", "bulk", "workout", "fitness", "lift", "muscle", "nutrition", "diet", "protein", "weight", "run ") -> Domain.FITNESS
            has("code", "coding", "program", "developer", "software", "leetcode", "python", "kotlin", "java", "app ") -> Domain.CODING
            has("olympiad", "ipho", "imo", "exam", "sat", "math", "physics", "chemistry", "biology", "study", "prepare", "prep", "test", "calculus", "ielts", "homework", "revise") -> Domain.STUDY
            has("read", "book", "novel") -> Domain.READING
            else -> Domain.GENERAL
        }
    }

    private fun offlinePlan(goal: String, window: String, count: Int): List<GeneratedTask> {
        val topic = goal.trim().replace(Regex("\\s+"), " ").let { if (it.length > 40) it.take(40).trimEnd() else it }
            .ifEmpty { "your goal" }
        val templates: List<Pair<String, String>> = when (detectDomain(goal)) {
            Domain.SLEEP -> listOf(
                "Start your wind-down: dim the lights and turn the bed down" to
                    "Photo of the bedroom with lights dimmed, bed turned down and an alarm clock or note showing today's date on the nightstand",
                "Brush your teeth and lay out tomorrow's clothes and bag" to
                    "Photo of the laid-out clothes and packed bag next to a paper note with today's date",
                "Set tomorrow's alarm and put your phone on the charger across the room" to
                    "Photo of the alarm clock set for tomorrow and the charger across the room, with a paper note showing today's date"
            )

            Domain.STUDY -> listOf(
                "Solve 10 timed problems on the hardest part of $topic, closed book" to
                    "Handwritten page of the solved problems with today's date written at the top, photographed live",
                "Review every mistake from today and rewrite 3 solutions from scratch for $topic" to
                    "Live photo of the corrected notebook page showing today's date and the 3 rewritten solutions",
                "Write a 10-question self-test on $topic and answer it from memory" to
                    "Live photo of the answered test sheet with today's date and your score circled at the top"
            )

            Domain.FITNESS -> listOf(
                "Complete a 60-minute strength session: 5 compound lifts, 4 sets each, all logged" to
                    "Live photo of your workout log with today's date, taken next to the equipment you used",
                "Eat 3 high-protein meals and log calories and protein for each" to
                    "Live photo of today's meal log or plate next to a paper showing today's date",
                "Finish 15 minutes of mobility and stretching after training" to
                    "Live photo mid-stretch with a note showing today's date and time in the frame"
            )

            Domain.CODING -> listOf(
                "Ship one working feature for $topic: write it, run it, and commit" to
                    "Live photo of your screen showing the successful run, with a paper note of today's date in frame",
                "Solve 2 algorithm problems with all tests passing" to
                    "Live photo of the screen with accepted submissions and today's date visible",
                "Write a 10-line note on what you learned and what is blocking you" to
                    "Live photo of the handwritten note with today's date at the top"
            )

            Domain.READING -> listOf(
                "Read 30 pages of $topic with your phone out of reach" to
                    "Live photo of the open book next to a paper showing today's date and your page number",
                "Write 5 bullet notes of the key ideas from today's reading" to
                    "Live photo of the handwritten notes with today's date at the top",
                "Write a 3-sentence summary of the chapter from memory" to
                    "Live photo of the handwritten summary beside the closed book with today's date"
            )

            Domain.GENERAL -> listOf(
                "Do 45 minutes of focused deep work on $topic with no phone and one concrete output" to
                    "Live photo of the output (page, screen or sketch) with today's date written beside it",
                "Break $topic into the next 3 concrete steps and complete the first one" to
                    "Live photo of the handwritten 3-step plan with step one ticked and today's date",
                "Review today's progress and write tomorrow's single most important task" to
                    "Live photo of the handwritten review with today's date at the top"
            )
        }
        val slots = splitWindow(window, count)
        return (0 until count).map { i ->
            GeneratedTask(
                action = templates[i].first,
                timeWindow = slots[i],
                proofDescription = templates[i].second
            )
        }
    }

    // ------------------------------------------------------------------ time windows

    private fun parseWindow(window: String): Pair<Int, Int>? {
        val m = WINDOW_REGEX.matchEntire(TimeWindow.normalize(window) ?: return null) ?: return null
        val start = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
        val end = m.groupValues[3].toInt() * 60 + m.groupValues[4].toInt()
        return start to end
    }

    private fun formatWindow(startMinutes: Int, endMinutes: Int): String =
        "%02d:%02d - %02d:%02d".format(startMinutes / 60, startMinutes % 60, endMinutes / 60, endMinutes % 60)

    /** Splits the window into [count] consecutive slots, leaving a 10-minute break between them when roomy. */
    private fun splitWindow(window: String, count: Int): List<String> {
        val range = parseWindow(window)?.takeIf { it.second > it.first } ?: parseWindow(DEFAULT_WINDOW)!!
        val total = range.second - range.first
        val slotLength = total / count
        val gap = if (count > 1 && slotLength > 30) 10 else 0
        return (0 until count).map { i ->
            val start = range.first + i * slotLength
            val end = if (i == count - 1) range.second else start + slotLength - gap
            formatWindow(start, end)
        }
    }
}
