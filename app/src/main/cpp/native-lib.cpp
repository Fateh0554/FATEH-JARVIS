#include <jni.h>
#include <android/log.h>
#include <llama.h>
#include <algorithm>
#include <mutex>
#include <string>
#include <vector>

#define TAG "FATEH_JARVIS"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static llama_model *g_model = nullptr;
static llama_context *g_context = nullptr;
static std::mutex g_mutex;
static bool g_backend_ready = false;

static std::string fromJString(JNIEnv *env, jstring value) {
    if (!value) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

static bool addToken(llama_batch_ext *batch, llama_token token, llama_pos pos, bool output) {
    const int32_t index = llama_batch_ext_add_token(batch, 0, token);
    if (index < 0) return false;
    if (!llama_batch_ext_set_pos(batch, index, &pos)) return false;
    if (output && !llama_batch_ext_set_output_logits(batch, index, true)) return false;
    return true;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_fateh_jarvis_OfflineLlmEngine_nativeLoad(JNIEnv *env, jobject, jstring jPath) {
    std::lock_guard<std::mutex> guard(g_mutex);
    const std::string path = fromJString(env, jPath);
    if (path.empty()) return env->NewStringUTF("مسار النموذج غير صالح.");

    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }

    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }

    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(path.c_str(), modelParams);
    if (!g_model) {
        return env->NewStringUTF("تعذر تحميل ملف النموذج. تأكد من اكتمال تنزيله وأنه ملف GGUF صحيح.");
    }

    llama_context_params contextParams = llama_context_default_params();
    contextParams.n_ctx = 2048;
    contextParams.n_batch = 512;
    contextParams.n_threads = 4;
    contextParams.n_threads_batch = 4;
    contextParams.no_perf = true;
    g_context = llama_init_from_model(g_model, contextParams);
    if (!g_context) {
        llama_model_free(g_model);
        g_model = nullptr;
        return env->NewStringUTF("لم أتمكن من إنشاء ذاكرة الاستدلال. أغلق التطبيقات الأخرى وحاول مجدداً.");
    }
    return env->NewStringUTF("");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_fateh_jarvis_OfflineLlmEngine_nativeGenerate(JNIEnv *env, jobject, jstring jPrompt) {
    std::lock_guard<std::mutex> guard(g_mutex);
    if (!g_model || !g_context) {
        return env->NewStringUTF("حمّل العقل المحلي أولاً من لوحة جارفيس.");
    }

    const std::string userPrompt = fromJString(env, jPrompt);
    if (userPrompt.empty()) return env->NewStringUTF("اكتب سؤالك أولاً.");
    LOGE("Generation started");
    const std::string prompt =
        "<|im_start|>system\n"
        "أنت FATEH JARVIS، مساعد شخصي ذكي. أجب بالعربية أو الدارجة الجزائرية حسب لغة المستخدم. "
        "كن واضحاً ومختصراً، ولا تدّع تنفيذ أي إجراء على الهاتف بنفسك. "
        "إذا طُلب منك تنفيذ إجراء، اشرح أن محرك الأوامر هو الذي ينفذه بعد التحقق والتأكيد. "
        "لا تخترع معلومات لا تعرفها.<|im_end|>\n"
        "<|im_start|>user\n" + userPrompt +
        "<|im_end|>\n<|im_start|>assistant\n";

    const llama_vocab *vocab = llama_model_get_vocab(g_model);
    const int32_t needed = -llama_tokenize(vocab, prompt.c_str(),
        static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (needed <= 0 || needed > 1500) {
        return env->NewStringUTF("الطلب طويل جداً على إعدادات الذاكرة الحالية. اختصره قليلاً.");
    }

    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    const int32_t tokenCount = llama_tokenize(vocab, prompt.c_str(),
        static_cast<int32_t>(prompt.size()), tokens.data(),
        static_cast<int32_t>(tokens.size()), true, true);
    if (tokenCount < 0) return env->NewStringUTF("تعذر تحويل النص إلى رموز للنموذج.");

    llama_memory_clear(llama_get_memory(g_context), true);
    llama_batch_ext *batch = llama_batch_ext_init(g_context);
    if (!batch) return env->NewStringUTF("تعذر تجهيز ذاكرة المحادثة.");

    bool ok = true;
    for (int start = 0; start < tokenCount && ok; start += 512) {
        llama_batch_ext_clear(batch);
        const int end = std::min(start + 512, tokenCount);
        for (int i = start; i < end; ++i) {
            const bool isLast = (i == tokenCount - 1);
            if (!addToken(batch, tokens[static_cast<size_t>(i)], i, isLast)) {
                ok = false;
                break;
            }
        }
        if (ok && llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch) < 0) ok = false;
    }

    std::string answer;
    if (ok) {
        llama_sampler *sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.72f));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

        for (int i = 0; i < 128; ++i) {
            const llama_token next = llama_sampler_sample(sampler, g_context, -1);
            if (llama_vocab_is_eog(vocab, next)) break;

            char piece[1024];
            int pieceSize = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, true);
            if (pieceSize < 0) {
                std::vector<char> large(static_cast<size_t>(-pieceSize) + 1);
                pieceSize = llama_token_to_piece(vocab, next, large.data(),
                    static_cast<int32_t>(large.size()), 0, true);
                if (pieceSize > 0) answer.append(large.data(), static_cast<size_t>(pieceSize));
            } else if (pieceSize > 0) {
                answer.append(piece, static_cast<size_t>(pieceSize));
            }

            llama_batch_ext_clear(batch);
            if (!addToken(batch, next, tokenCount + i, true) ||
                llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch) < 0) {
                break;
            }
        }
        llama_sampler_free(sampler);
    }

    llama_batch_ext_free(batch);
    if (!ok) {
        LOGE("Prompt evaluation failed");
        return env->NewStringUTF("حدث خطأ أثناء معالجة الطلب. حاول مرة أخرى.");
    }
    LOGE("Generation finished, output bytes=%zu", answer.size());
    if (answer.empty()) answer = "لم أتمكن من تكوين إجابة. حاول بصياغة أخرى.";
    return env->NewStringUTF(answer.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_fateh_jarvis_OfflineLlmEngine_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> guard(g_mutex);
    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}
