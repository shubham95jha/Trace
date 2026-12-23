package app.trace.aibench

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.IBinder
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs one bench task, chosen by the intent extra "task":
 * embed (CPU), embed-gpu, ask (GPU preferred), ask-cpu, all, or "prompts <config> [count]" (the PC bench's saved prompts).
 * Results: logcat tag AiBench, and <external files>/report.txt (appended).
 */
object BenchRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile var running = false
        private set

    fun start(context: Context, task: String, onLine: (String) -> Unit = {}, onDone: () -> Unit = {}) {
        if (running) return
        running = true
        val report = File(context.getExternalFilesDir(null), "report.txt")
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)
        val log: (String) -> Unit = { line ->
            Bench.logLine(line)
            report.appendText("${stamp.format(Date())} $line\n")
            onLine(line)
        }
        scope.launch {
            try {
                log("#### task=$task")
                val bench = Bench(context.applicationContext, scope, log)
                when (task) {
                    "embed" -> bench.embeddings(useGpu = false)
                    "embed-gpu" -> bench.embeddings(useGpu = true)
                    "ask" -> bench.ask(preferGpu = true)
                    "ask-cpu" -> bench.ask(preferGpu = false)
                    "all" -> { bench.embeddings(false); bench.ask(true) }
                    // "prompts gpu", "prompts gpu-f32 20" (first 20 only): see Bench.prompts.
                    else -> if (task.startsWith("prompts ")) {
                        val words = task.split(' ')
                        bench.prompts(words[1], words.getOrNull(2)?.toInt() ?: Int.MAX_VALUE)
                    } else log("unknown task $task")
                }
                log("#### done")
            } catch (t: Throwable) {
                log("#### FAILED: ${t.javaClass.simpleName}: ${t.message}")
                Bench.logLine(t.stackTraceToString())
            } finally {
                running = false
                onDone()
            }
        }
    }
}

class BenchService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bench", "Bench", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, "bench")
            .setContentTitle("Trace AI bench running")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        BenchRunner.start(this, intent?.getStringExtra("task") ?: "embed", onDone = { stopSelf() })
        return START_NOT_STICKY
    }
}

/** Same bench, with the screen on: `am start -n app.trace.aibench/.BenchActivity --es task ask`. */
class BenchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this).apply { setPadding(32, 96, 32, 32); textSize = 12f }
        setContentView(ScrollView(this).apply { addView(text) })
        BenchRunner.start(
            this,
            intent.getStringExtra("task") ?: "embed",
            onLine = { line -> runOnUiThread { text.append(line + "\n") } },
            onDone = { runOnUiThread { text.append("(done; press Back)\n") } },
        )
    }
}
