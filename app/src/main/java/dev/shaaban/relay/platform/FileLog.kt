package dev.shaaban.relay.platform

import android.content.Context
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.maskAddresses
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

private const val MAX_BYTES = 1_000_000L

/** Connection diary in the app's private files (previous one in `relay.log.1`). Users send it with [export]. */
class FileLog(private val context: Context) : RelayLog {
    private val directory = File(context.filesDir, "logs").apply { mkdirs() }
    private val file = File(directory, "relay.log")
    private val previous = File(directory, "relay.log.1")
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "relay-log").apply { isDaemon = true } }
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    override fun write(message: String) {
        val line = "${LocalDateTime.now().format(format)}  ${maskAddresses(message)}\n"
        writer.execute {
            runCatching {
                if (file.length() > MAX_BYTES) file.renameTo(previous.apply { delete() })
                file.appendText(line)
            }
        }
    }

    /** Joins the previous and current log into one shareable file in the cache folder (see `res/xml/log_paths.xml`). */
    fun export(): File = writer.submit<File> {
        val export = File(context.cacheDir, "logs/relay-log.txt").apply { parentFile?.mkdirs() }
        export.outputStream().use { out ->
            listOf(previous, file).filter { it.exists() }.forEach { log -> log.inputStream().use { it.copyTo(out) } }
        }
        export
    }.get()
}
