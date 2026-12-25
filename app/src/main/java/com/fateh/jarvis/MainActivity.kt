package com.fateh.jarvis

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(100, TimeUnit.SECONDS)
        .build()
    private lateinit var prefs: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("jarvis_private", MODE_PRIVATE)
        tts = TextToSpeech(this, this)
        setContent {
            JarvisScreen(
                savedKey = prefs.getString("openai_key", "") ?: "",
                onSaveKey = { prefs.edit().putString("openai_key", it.trim()).apply() },
                onAsk = { prompt ->
                    withContext(Dispatchers.Main) { CommandRouter.execute(this@MainActivity, prompt) }
                        ?: withContext(Dispatchers.IO) { askOpenAI(prompt) }
                },
                onSpeak = { speak(it) },
                onEnableAutomation = {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                },
                onListen = { receive -> startListening(receive) }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "US")
            tts?.setPitch(0.82f)
            tts?.setSpeechRate(0.88f)
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
    }

    private var speechCallback: ((String) -> Unit)? = null

    private fun startListening(onResult: (String) -> Unit) {
        speechCallback = onResult
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("Speech recognition is not available on this device.")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-DZ")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تكلم مع جارفيس")
        }
        try { startActivityForResult(intent, 71) } catch (_: Exception) {
            speak("لم أتمكن من تشغيل التعرف على الصوت.")
        }
    }

    @Deprecated("Legacy activity result used for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 71 && resultCode == RESULT_OK) {
            val phrase = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!phrase.isNullOrBlank()) speechCallback?.invoke(phrase)
        }
    }

    private fun askOpenAI(prompt: String): String {
        val key = prefs.getString("openai_key", "").orEmpty()
        if (key.isBlank()) return "أدخل OpenAI API Key في خانة الإعدادات ثم احفظه."
        return try {
            val payload = JSONObject()
                .put("model", "gpt-6-luna")
                .put("input", prompt)
                .put("reasoning", JSONObject().put("effort", "none"))
                .put("text", JSONObject().put("verbosity", "low"))
                .put("max_output_tokens", 700)

            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder()
                .url("https://api.openai.com/v1/responses")
                .addHeader("Authorization", "Bearer " + key)
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = try {
                        val error = JSONObject(raw).optJSONObject("error")
                        error?.optString("message")?.takeIf { it.isNotBlank() } ?: raw.take(500)
                    } catch (_: Exception) { raw.take(500) }

                    return when (response.code) {
                        401 -> "مفتاح OpenAI غير صحيح أو غير صالح. راجع API Key."
                        429 -> "وصلت إلى حد الاستخدام أو لا يوجد رصيد API كافٍ في حساب OpenAI. تحقق من Billing وUsage. التفاصيل: " + detail
                        400 -> "طلب OpenAI غير مقبول. التفاصيل: " + detail
                        else -> "خطأ OpenAI (" + response.code + "): " + detail
                    }
                }

                val root = JSONObject(raw)
                val output = root.optJSONArray("output") ?: JSONArray()
                val answer = StringBuilder()
                for (i in 0 until output.length()) {
                    val item = output.optJSONObject(i) ?: continue
                    if (item.optString("type") != "message") continue
                    val parts = item.optJSONArray("content") ?: continue
                    for (j in 0 until parts.length()) {
                        val part = parts.optJSONObject(j) ?: continue
                        if (part.optString("type") == "output_text") {
                            answer.append(part.optString("text"))
                        }
                    }
                }
                answer.toString().trim().ifBlank {
                    "وصل رد من OpenAI لكن ما لقيتش فيه نص. جرّب أمر أقصر."
                }
            }
        } catch (_: SocketTimeoutException) {
            "انتهت مهلة الاتصال بخدمة OpenAI. تحقق من الإنترنت ثم أعد المحاولة."
        } catch (e: Exception) {
            "تعذر الاتصال بـ OpenAI: " + (e.message ?: "خطأ غير معروف")
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun JarvisScreen(
    savedKey: String,
    onSaveKey: (String) -> Unit,
    onAsk: suspend (String) -> String,
    onSpeak: (String) -> Unit,
    onEnableAutomation: () -> Unit,
    onListen: ((String) -> Unit) -> Unit
) {
    var key by remember { mutableStateOf(savedKey) }
    var prompt by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("مساء الخير. أنا FATEH JARVIS. كيف أستطيع مساعدتك؟") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val bg = Color(0xFF050B16)
    val cyan = Color(0xFF36D9F5)

    MaterialTheme(colorScheme = darkColorScheme(
        primary = cyan, background = bg, surface = Color(0xFF101D30),
        onBackground = Color(0xFFE8F7FF), onSurface = Color(0xFFE8F7FF)
    )) {
        Column(
            Modifier.fillMaxSize().background(bg).verticalScroll(rememberScrollState()).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(28.dp))
            Text("F A T E H", color = cyan, fontSize = 14.sp, letterSpacing = 7.sp)
            Text("J.A.R.V.I.S", color = Color.White, fontSize = 34.sp, letterSpacing = 4.sp)
            Text("PERSONAL AI SYSTEM", color = cyan.copy(alpha = .7f), fontSize = 10.sp, letterSpacing = 3.sp)
            Spacer(Modifier.height(28.dp))
            Box(
                Modifier.size(174.dp).background(Color(0xFF0D2638), RoundedCornerShape(100.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("◉", color = cyan, fontSize = 92.sp)
            }
            Spacer(Modifier.height(24.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101D30))) {
                Text(reply, Modifier.padding(18.dp), color = Color(0xFFE8F7FF), fontSize = 15.sp)
            }
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(
                value = prompt, onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("أعطِ أمراً لجارفيس") },
                placeholder = { Text("مثال: اشرح لي...") },
                minLines = 2
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        if (prompt.isNotBlank() && !busy) {
                            val question = prompt
                            busy = true
                            scope.launch {
                                reply = onAsk(question)
                                busy = false
                                onSpeak(reply)
                            }
                        }
                    }, modifier = Modifier.weight(1f), enabled = !busy
                ) { Text(if (busy) "جارٍ الرد..." else "إرسال") }
                OutlinedButton(onClick = { onListen { heard ->
                    prompt = heard
                    if (!busy) {
                        busy = true
                        scope.launch {
                            reply = onAsk(heard)
                            busy = false
                            onSpeak(reply)
                        }
                    }
                } }, modifier = Modifier.weight(1f)) { Text("🎙 تحدث") }
            }
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(
                value = key, onValueChange = { key = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("OpenAI API Key") },
                placeholder = { Text("أدخل مفتاح OpenAI هنا") },
                singleLine = true
            )
            Button(onClick = { onSaveKey(key); reply = "تم حفظ OpenAI API Key على هذا الهاتف." },
                modifier = Modifier.fillMaxWidth()) { Text("حفظ المفتاح") }
            OutlinedButton(onClick = onEnableAutomation, modifier = Modifier.fillMaxWidth()) {
                Text("إعداد صلاحية التحكم بالتطبيقات")
            }
            Text(
                "OpenAI API • gpt-6-luna • وضع الاستجابة السريعة",
                color = Color.Gray, fontSize = 11.sp,
                modifier = Modifier.padding(top = 18.dp, bottom = 20.dp)
            )
        }
    }
}
