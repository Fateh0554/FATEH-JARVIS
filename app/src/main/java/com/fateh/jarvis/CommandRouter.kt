package com.fateh.jarvis

import android.content.Context
import android.content.Intent
import android.net.Uri

object CommandRouter {
    private val apps = listOf(
        AppCommand(listOf("chatgpt", "شات جي بي تي", "شات جيبتي"), "com.openai.chatgpt", "ChatGPT"),
        AppCommand(listOf("whatsapp", "واتساب", "واتس اب"), "com.whatsapp", "WhatsApp"),
        AppCommand(listOf("telegram", "تلغرام", "تيليغرام"), "org.telegram.messenger", "Telegram"),
        AppCommand(listOf("youtube", "يوتيوب"), "com.google.android.youtube", "YouTube"),
        AppCommand(listOf("chrome", "كروم"), "com.android.chrome", "Chrome"),
        AppCommand(listOf("gmail", "جيميل", "البريد"), "com.google.android.gm", "Gmail")
    )

    fun execute(context: Context, raw: String): String? {
        val q = raw.trim()
        val lower = q.lowercase()
        if (listOf("ابعث", "أرسل", "ارسل", "احذف", "امسح", "ادفع", "اشتري", "اشتر").any { lower.contains(it) }) {
            return "هذا أمر حساس. لن أنفذه دون خطوة تأكيد صريحة داخل التطبيق."
        }
        if (lower.contains("للرئيسية") || lower == "home" || lower.contains("روح للرئيسية")) {
            val ok = JarvisAccessibilityService.home()
            return if (ok) "تم الرجوع إلى الشاشة الرئيسية." else "فعّل صلاحية التحكم بالتطبيقات أولاً."
        }
        if (lower == "رجوع" || lower == "back" || lower.contains("ارجع للخلف")) {
            val ok = JarvisAccessibilityService.back()
            return if (ok) "تم الرجوع." else "فعّل صلاحية التحكم بالتطبيقات أولاً."
        }
        if (lower.startsWith("افتح ") || lower.startsWith("open ")) {
            val target = q.substringAfter(' ').trim()
            val app = apps.firstOrNull { a -> a.names.any { target.lowercase().contains(it) } }
            if (app != null) {
                val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
                    ?: return "تطبيق ${app.label} غير مثبت على الهاتف."
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return "فتحت ${app.label}. قل لي الخطوة التالية."
            }
            if (target.contains(".") || target.contains("www")) {
                val url = if (target.startsWith("http")) target else "https://$target"
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "فتحت الرابط."
            }
        }
        if (lower.startsWith("اكتب ") || lower.startsWith("type ")) {
            val text = q.substringAfter(' ').trim()
            val ok = JarvisAccessibilityService.typeIntoFocusedField(text)
            return if (ok) "كتبت النص في الحقل النشط." else "لم أجد خانة كتابة نشطة. افتح الحقل أولاً وفعّل صلاحية التحكم."
        }
        return null
    }

    private data class AppCommand(val names: List<String>, val packageName: String, val label: String)
}
