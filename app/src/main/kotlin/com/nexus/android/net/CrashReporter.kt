package com.nexus.android.net

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Debug-only crash catcher: records the fatal stack to app-external files and
 * shows it on screen with copy/share actions, so a crash can be diagnosed from
 * the phone alone. Never installed in release builds.
 */
object CrashReporter {

    private const val FILE_NAME = "nexus-crash-last.log"

    fun install(app: android.app.Application) {
        if (!com.nexus.android.BuildConfig.DEBUG) return
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val stack = StringWriter().also { sw -> throwable.printStackTrace(PrintWriter(sw)) }
            val trace = buildString {
                append("Nexus crash — thread ${thread.name}\n")
                append("device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, ")
                append("android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})\n\n")
                append(stack.toString())
            }
            // 1) always persist the trace to disk first — this survives process death
            runCatching {
                val dir = app.getExternalFilesDir(null) ?: app.filesDir
                File(dir, FILE_NAME).writeText(trace)
            }
            // 2) try to show the crash screen (may fail if the main thread is unwinding)
            runCatching {
                val intent = Intent(app, CrashReportActivity::class.java).apply {
                    putExtra(CrashReportActivity.EXTRA_TRACE, trace)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                app.startActivity(intent)
            }
            // 3) kill the process from a SEPARATE thread: the main looper may be
            //    broken/unwinding, so postDelayed on it might never execute.
            Thread {
                Thread.sleep(1_200)
                Process.killProcess(Process.myPid())
                kotlin.system.exitProcess(10)
            }.start()
            // if the crash came from a background thread, also let the system handle it
            if (thread != Looper.getMainLooper().thread) system?.uncaughtException(thread, throwable)
        }
    }

    fun readLast(context: Context): String? = runCatching {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        File(dir, FILE_NAME).takeIf { it.exists() }?.readText()
    }.getOrNull()

    fun clearLast(context: Context) {
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, FILE_NAME).delete()
        }
    }
}

/** Shows the last fatal stack with copy + share actions. */
class CrashReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trace = intent.getStringExtra(EXTRA_TRACE) ?: "(no trace)"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1116"))
            setPadding(32, 48, 32, 32)
        }

        val title = TextView(this).apply {
            text = "سجل الانهيار — انسخه وأرسله"
            setTextColor(Color.parseColor("#FF8A80"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        }
        val body = TextView(this).apply {
            text = trace
            setTextColor(Color.parseColor("#E6E1E5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(body)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 8)
        }
        val copy = Button(this).apply {
            text = "نسخ"
            setOnClickListener {
                val cm = getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("nexus crash", trace))
                Toast.makeText(this@CrashReportActivity, "تم النسخ", Toast.LENGTH_SHORT).show()
            }
        }
        val share = Button(this).apply {
            text = "مشاركة"
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, trace)
                }
                startActivity(Intent.createChooser(send, "إرسال السجل"))
            }
        }
        actions.addView(copy)
        actions.addView(share)

        root.addView(title)
        root.addView(scroll)
        root.addView(actions)
        setContentView(root)
    }

    companion object {
        const val EXTRA_TRACE = "trace"
    }
}