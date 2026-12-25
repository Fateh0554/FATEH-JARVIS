package com.fateh.jarvis

import android.Manifest
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    companion object {
        private const val MODEL_NAME = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
        private const val MODEL_URL = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"
        private const val MODEL_MIN_BYTES = 1_000_000_000L
        private const val MIC_REQUEST = 501
    }

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var speechCallback: ((String) -> Unit)? = null
    private lateinit var modelFile: File
    private var downloadId = 0L
    private var modelReady by mutableStateOf(false)
    private var modelStatus by mutableStateOf("العقل المحلي غير محمّل")
    private var modelLoaded by mutableStateOf(false)

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (completedId != downloadId) return
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val cursor = manager.query(DownloadManager.Query().setFilterById(completedId))
            cursor?.use {
                if (it.moveToFirst()) {
                    val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    if (status == DownloadManager.STATUS_SUCCESSFUL && modelFile.exists() &&
                        modelFile.length() >= MODEL_MIN_BYTES) {
                        modelReady = true
                        modelStatus = "اكتمل تنزيل النموذج. يمكنك الآن فصل الإنترنت."
                    } else {
                        val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        modelStatus = "فشل التنزيل (رمز $reason). أعد المحاولة."
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        modelFile = File(getExternalFilesDir("models"), MODEL_NAME)
        modelReady = modelFile.exists() && modelFile.length() >= MODEL_MIN_BYTES
        modelStatus = if (modelReady) "النموذج موجود على الهاتف" else "يلزم تنزيل العقل المحلي مرة واحدة (1.12 GB)"
        tts = TextToSpeech(this, this)
        registerReceiver(downloadReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), RECEIVER_NOT_EXPORTED)

        setContent {
            JarvisScreen(
                modelReady = modelReady,
                modelLoaded = modelLoaded,
                modelStatus = modelStatus,
                onDownloadModel = { downloadModel() },
                onLoadModel = {
                    val result = withContext(Dispatchers.IO) {
                        OfflineLlmEngine.nativeLoad(modelFile.absolutePath)
                    }
                    if (result.isBlank()) {
                        modelLoaded = true
                        modelStatus = "جارفيس جاهز ويعمل محلياً دون إنترنت"
                        "تم تشغيل العقل المحلي بنجاح."
                    } else {
                        modelLoaded = false
                        modelStatus = result
                        result
                    }
                },
                onAsk = { prompt ->
                    val command = withContext(Dispatchers.Main) {
                        CommandRouter.execute(this@MainActivity, prompt)
                    }
                    if (command != null) command
                    else withContext(Dispatchers.IO) {
                        OfflineLlmEngine.nativeGenerate(prompt)
                    }
                },
                onSpeak = { speak(it) },
                onListen = { callback -> startOfflineListening(callback) },
                onEnableAutomation = {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            )
        }
    }

    private fun downloadModel() {
        if (modelFile.exists() && modelFile.length() >= MODEL_MIN_BYTES) {
            modelReady = true
            modelStatus = "النموذج موجود بالفعل."
            return
        }
        try {
            modelFile.parentFile?.mkdirs()
            val request = DownloadManager.Request(Uri.parse(MODEL_URL))
                .setTitle("FATEH JARVIS – Qwen AI")
                .setDescription("تنزيل العقل المحلي مرة واحدة (1.12 GB)")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(this, "models", MODEL_NAME)
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            downloadId = manager.enqueue(request)
            modelStatus = "بدأ التنزيل. اترك التطبيق حتى يكتمل، ويمكنك متابعة الإشعار."
        } catch (e: Exception) {
            modelStatus = "تعذر بدء التنزيل: ${e.message ?: "خطأ غير معروف"}"
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val arabic = Locale("ar", "DZ")
        val localArabicVoice = tts?.voices
            ?.filter { it.locale.language == "ar" && !it.isNetworkConnectionRequired }
            ?.maxWithOrNull(compareBy<Voice> { if (it.locale.country.equals("DZ", true)) 1 else 0 }
                .thenBy { it.quality }
                .thenBy { if (it.latency == Voice.LATENCY_LOW) 1 else 0 })
        if (localArabicVoice != null) {
            tts?.voice = localArabicVoice
            tts?.setLanguage(localArabicVoice.locale)
        } else {
            tts?.setLanguage(arabic)
        }
        // Avoid the unnaturally low pitch used in the first build.
        tts?.setPitch(0.98f)
        tts?.setSpeechRate(0.94f)
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "fateh_jarvis_reply")
    }

    private fun startOfflineListening(callback: (String) -> Unit) {
        speechCallback = callback
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            speak("التعرف الصوتي المحلي غير متوفر. ثبّت حزمة اللغة العربية دون إنترنت من إعدادات الصوت.")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
            return
        }
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { speak("أنا أستمع.") }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) { speak("لم أتمكن من فهم الصوت. حاول مرة أخرى.") }
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!text.isNullOrBlank()) speechCallback?.invoke(text)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-DZ")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            speak("تعذر تشغيل التعرف الصوتي المحلي.")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == MIC_REQUEST && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            speechCallback?.let { startOfflineListening(it) }
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(downloadReceiver) } catch (_: Exception) {}
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        if (modelLoaded) OfflineLlmEngine.nativeRelease()
        super.onDestroy()
    }
}

@Composable
private fun JarvisScreen(
    modelReady: Boolean,
    modelLoaded: Boolean,
    modelStatus: String,
    onDownloadModel: () -> Unit,
    onLoadModel: suspend () -> String,
    onAsk: suspend (String) -> String,
    onSpeak: (String) -> Unit,
    onListen: ((String) -> Unit) -> Unit,
    onEnableAutomation: () -> Unit
) {
    var prompt by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("مساء الخير. أنا FATEH JARVIS. عقلي المحلي جاهز عندما تحمّل النموذج.") }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val bg = Color(0xFF050B16)
    val cyan = Color(0xFF36D9F5)

    MaterialTheme(colorScheme = darkColorScheme(
        primary = cyan, background = bg, surface = Color(0xFF101D30),
        onBackground = Color(0xFFE8F7FF), onSurface = Color(0xFFE8F7FF)
    )) {
        Column(
            Modifier.fillMaxSize().background(bg).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(20.dp))
            Text("F A T E H", color = cyan, fontSize = 13.sp, letterSpacing = 7.sp)
            Text("J.A.R.V.I.S", color = Color.White, fontSize = 32.sp, letterSpacing = 4.sp)
            Text("LOCAL INTELLIGENCE SYSTEM", color = cyan.copy(alpha = .7f), fontSize = 10.sp, letterSpacing = 2.sp)
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.size(150.dp).background(Color(0xFF0D2638), RoundedCornerShape(100.dp)),
                contentAlignment = Alignment.Center
            ) { Text("◉", color = cyan, fontSize = 82.sp) }
            Spacer(Modifier.height(18.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101D30))) {
                Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (modelLoaded) "العقل المحلي يعمل" else "حالة العقل المحلي", color = cyan, fontSize = 14.sp)
                    Text(modelStatus, color = Color(0xFFE8F7FF), fontSize = 12.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    if (!modelReady) {
                        Button(onClick = onDownloadModel, modifier = Modifier.fillMaxWidth()) {
                            Text("تنزيل نموذج الذكاء الاصطناعي (1.12 GB)")
                        }
                    } else if (!modelLoaded) {
                        Button(
                            onClick = {
                                if (!loading) {
                                    loading = true
                                    scope.launch {
                                        try {
                                            reply = onLoadModel()
                                            onSpeak(reply)
                                        } catch (e: Exception) {
                                            reply = "تعذر تشغيل العقل المحلي: ${e.message ?: "خطأ غير معروف"}"
                                        } finally {
                                            loading = false
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !loading
                        ) { Text(if (loading) "جارٍ تحميل العقل..." else "تشغيل العقل المحلي") }
                    } else {
                        Text("✓ جاهز للعمل دون إنترنت", color = Color(0xFF70E0A0), fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101D30))) {
                Text(reply, Modifier.fillMaxWidth().padding(16.dp), color = Color(0xFFE8F7FF), fontSize = 15.sp)
            }
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = prompt, onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("أعطِ أمراً لجارفيس") },
                placeholder = { Text("مثال: افتح يوتيوب أو اشرح لي...") },
                minLines = 2
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        if (prompt.isNotBlank() && !busy) {
                            val question = prompt
                            busy = true
                            scope.launch {
                                try {
                                    reply = onAsk(question)
                                    onSpeak(reply)
                                } catch (e: Exception) {
                                    reply = "حدث خطأ أثناء التفكير: ${e.message ?: "أعد المحاولة"}"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = modelLoaded && !busy
                ) { Text(if (busy) "جارٍ التفكير..." else "إرسال") }
                OutlinedButton(
                    onClick = { onListen { heard ->
                        prompt = heard
                        if (!busy && modelLoaded) {
                            busy = true
                            scope.launch {
                                try {
                                    reply = onAsk(heard)
                                    onSpeak(reply)
                                } catch (e: Exception) {
                                    reply = "حدث خطأ أثناء التفكير: ${e.message ?: "أعد المحاولة"}"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    } },
                    modifier = Modifier.weight(1f),
                    enabled = modelLoaded && !busy
                ) { Text("🎙 تحدث محلياً") }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onEnableAutomation, modifier = Modifier.fillMaxWidth()) {
                Text("تفعيل صلاحية التحكم بالتطبيقات")
            }
            Text(
                "التنزيل يحتاج الإنترنت مرة واحدة فقط. بعد اكتمال النموذج وتشغيله، أوقف الإنترنت وجرب جارفيس.",
                color = Color.Gray, fontSize = 11.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 14.dp, bottom = 20.dp)
            )
        }
    }
}
