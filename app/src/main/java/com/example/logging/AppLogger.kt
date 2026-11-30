package com.example.logging

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class LogLevel(val tag: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR")
}

data class LogEntry(
    val timestamp: String,
    val level: LogLevel,
    val source: String,
    val message: String,
    val stackTrace: String? = null
) {
    fun formatLine(): String {
        val base = "[$timestamp] [${level.tag}] [$source] $message"
        return if (stackTrace.isNullOrBlank()) base else "$base\n$stackTrace"
    }
}

object AppLogger {
    private const val MAX_MEMORY_ENTRIES = 300
    private const val MAX_FILE_BYTES = 512 * 1024L

    private val lock = Any()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val entriesBuffer = CopyOnWriteArrayList<LogEntry>()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    @Volatile
    private var logFile: File? = null
    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val app = context.applicationContext
            appContext = app
            val dir = File(app.filesDir, "logs").apply { if (!exists()) mkdirs() }
            val file = File(dir, "stretchcast_logs.txt")
            logFile = file
            loadExistingFromFile(file)
            installCrashHandler()
            initialized = true
        }
        i("AppLogger", "Sessão iniciada | Device=${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
    }

    private fun installCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                e(
                    source = "CRASH/${thread.name}",
                    message = "Exceção fatal não tratada: ${throwable.javaClass.simpleName}: ${throwable.message}",
                    throwable = throwable
                )
            } catch (_: Throwable) {
                // Ignore logging errors during crash
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    fun i(source: String, message: String) {
        Log.i("StretchCast/$source", message)
        append(LogLevel.INFO, source, message, null)
    }

    fun w(source: String, message: String, throwable: Throwable? = null) {
        Log.w("StretchCast/$source", message, throwable)
        append(LogLevel.WARN, source, message, throwable)
    }

    fun e(source: String, message: String, throwable: Throwable? = null) {
        Log.e("StretchCast/$source", message, throwable)
        append(LogLevel.ERROR, source, message, throwable)
    }

    private fun append(level: LogLevel, source: String, message: String, throwable: Throwable?) {
        val ts = synchronized(dateFmt) { dateFmt.format(Date()) }
        val stack = throwable?.let {
            val sw = StringWriter()
            it.printStackTrace(PrintWriter(sw))
            sw.toString().trimEnd()
        }
        val entry = LogEntry(
            timestamp = ts,
            level = level,
            source = source,
            message = message,
            stackTrace = stack
        )

        synchronized(lock) {
            entriesBuffer.add(0, entry)
            while (entriesBuffer.size > MAX_MEMORY_ENTRIES) {
                entriesBuffer.removeAt(entriesBuffer.size - 1)
            }
            _logs.value = entriesBuffer.toList()
            writeEntryToFile(entry)
        }
    }

    private fun writeEntryToFile(entry: LogEntry) {
        val file = logFile ?: return
        runCatching {
            if (file.exists() && file.length() > MAX_FILE_BYTES) {
                val tail = file.readLines().takeLast(400)
                file.writeText(tail.joinToString("\n") + "\n")
            }
            file.appendText(entry.formatLine() + "\n")
        }
    }

    private fun loadExistingFromFile(file: File) {
        if (!file.exists()) return
        runCatching {
            val lines = file.readLines().takeLast(120)
            val parsed = mutableListOf<LogEntry>()
            for (line in lines.reversed()) {
                if (line.startsWith("[")) {
                    val level = when {
                        line.contains(" [ERROR] ") -> LogLevel.ERROR
                        line.contains(" [WARN] ") -> LogLevel.WARN
                        else -> LogLevel.INFO
                    }
                    parsed += LogEntry(
                        timestamp = line.substringAfter("[").substringBefore("]"),
                        level = level,
                        source = line.substringAfter("] [").substringAfter("] [").substringBefore("]"),
                        message = line.substringAfterLast("] ")
                    )
                }
            }
            entriesBuffer.addAll(parsed)
            _logs.value = entriesBuffer.toList()
        }
    }

    fun clearLogs() {
        synchronized(lock) {
            entriesBuffer.clear()
            _logs.value = emptyList()
            runCatching { logFile?.writeText("") }
        }
        i("AppLogger", "Histórico de logs limpo pelo usuário.")
    }

    fun exportDiagnosticReport(extraHeader: String = ""): File? {
        val ctx = appContext ?: return null
        val dir = File(ctx.filesDir, "logs").apply { if (!exists()) mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "stretchcast_diagnostico_$ts.txt")

        val report = buildString {
            appendLine("=== STRETCHCAST RELATÓRIO DE ERROS E DIAGNÓSTICO ===")
            appendLine("Gerado em: ${SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())}")
            appendLine("Dispositivo: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            if (extraHeader.isNotBlank()) {
                appendLine()
                appendLine(extraHeader)
            }
            appendLine()
            appendLine("=== HISTÓRICO DE LOGS (MAIS RECENTES PRIMEIRO) ===")
            synchronized(lock) {
                if (entriesBuffer.isEmpty()) {
                    appendLine("(Sem entradas registradas)")
                } else {
                    entriesBuffer.forEach { appendLine(it.formatLine()) }
                }
            }
            val rawFile = logFile
            if (rawFile != null && rawFile.exists()) {
                appendLine()
                appendLine("=== LOG PERSISTENTE COMPLETO ===")
                appendLine(rawFile.readText())
            }
        }
        outFile.writeText(report)
        return outFile
    }

    fun buildShareReportIntent(context: Context, extraHeader: String = ""): Intent? {
        val file = exportDiagnosticReport(extraHeader) ?: return null
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "StretchCast - Log de Diagnóstico")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildPlainTextSummary(extraHeader: String = ""): String {
        return buildString {
            appendLine("StretchCast Diagnóstico | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            if (extraHeader.isNotBlank()) appendLine(extraHeader)
            appendLine("---")
            entriesBuffer.take(80).forEach { appendLine(it.formatLine()) }
        }
    }
}
