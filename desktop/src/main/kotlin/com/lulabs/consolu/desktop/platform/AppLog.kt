package com.lulabs.consolu.desktop.platform

import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local log for support: `%LOCALAPPDATA%\Lu Labs\Consolu\logs\consolu.log` on Windows (`~/.cache/consolu/logs` elsewhere,
 * `-Dconsolu.logDir` / `CONSOLU_LOG_DIR` override). Rolls at [MAX_BYTES] and keeps [KEEP] old files, so it never grows
 * past ~2 MB. Crash reports go next to it as `crash-<time>.txt` (the newest [KEEP_CRASHES] are kept).
 *
 * Nothing secret is written: every line passes [redact], which masks passwords, passphrases, tokens, Cloudflare Access
 * secrets, bearer/basic auth headers and private key blocks. Callers still log events, not data (never a typed
 * password, a key file or terminal output).
 *
 * Not inside the install folder (`%LOCALAPPDATA%\Consolu`) on purpose: the MSI owns that folder and an upgrade or
 * uninstall should not have to care about our files.
 */
object AppLog {
    const val MAX_BYTES = 512L * 1024
    const val KEEP = 3
    const val KEEP_CRASHES = 5
    /** Longest stderr line kept; the rest of a longer line is dropped (never split, so a secret can't straddle two lines). */
    const val MAX_LINE = 8192

    /** Crash files written by this process: a repaint loop that throws on every frame must not push out the first one. */
    private val crashesThisRun = AtomicInteger()

    private val lock = Any()
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    @Volatile private var dirOverride: File? = null

    fun dir(): File {
        dirOverride?.let { return it }
        val o = System.getProperty("consolu.logDir") ?: System.getenv("CONSOLU_LOG_DIR")
        val d = when {
            !o.isNullOrBlank() -> File(o)
            Platform.isWindows -> File(System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Local"), "Lu Labs\\Consolu\\logs")
            else -> File(System.getProperty("user.home"), ".cache/consolu/logs")
        }
        return d
    }

    /** Tests: write into [d] instead. */
    internal fun useDir(d: File?) { dirOverride = d; crashesThisRun.set(0) }

    val file: File get() = File(dir(), "consolu.log")

    fun info(msg: String) = write("INFO", msg, null)
    fun warn(msg: String, t: Throwable? = null) = write("WARN", msg, t)
    fun error(msg: String, t: Throwable? = null) = write("ERROR", msg, t)

    private fun write(level: String, msg: String, t: Throwable?) {
        val sb = StringBuilder()
        sb.append(LocalDateTime.now().format(stamp)).append(' ').append(level).append(" [").append(Thread.currentThread().name).append("] ").append(msg).append('\n')
        if (t != null) sb.append(stackOf(t))
        append(redact(sb.toString()))
    }

    private fun append(text: String) {
        synchronized(lock) {
            try {
                val d = dir(); d.mkdirs()
                val f = File(d, "consolu.log")
                if (f.length() + text.length > MAX_BYTES) roll(d)
                f.appendText(text, Charsets.UTF_8)
            } catch (_: Throwable) { }
        }
    }

    private fun roll(d: File) {
        for (i in KEEP - 1 downTo 1) {
            val from = File(d, "consolu.$i.log")
            if (from.exists()) { val to = File(d, "consolu.${i + 1}.log"); to.delete(); from.renameTo(to) }
        }
        val cur = File(d, "consolu.log")
        val one = File(d, "consolu.1.log"); one.delete(); cur.renameTo(one)
        File(d, "consolu.${KEEP + 1}.log").delete()
    }

    /** Writes a crash report and returns it (null when the disk refused). */
    fun crash(where: String, t: Throwable, appVersion: String): File? = try {
        val n = crashesThisRun.incrementAndGet()
        if (n > KEEP_CRASHES) {
            // Same failure over and over (e.g. every frame): one short line each for a while, then nothing.
            if (n <= KEEP_CRASHES + 50) error("crash again in $where: ${t.javaClass.name}: ${t.message} (no report, $KEEP_CRASHES written this run)")
            null
        } else crashFile(where, t, appVersion)
    } catch (_: Throwable) { null }

    private fun crashFile(where: String, t: Throwable, appVersion: String): File {
        val d = dir(); d.mkdirs()
        val name = "crash-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")) + ".txt"
        val f = File(d, name)
        f.writeText(redact(buildString {
            append("Consolu for Windows ").append(appVersion).append(" crash report\n")
            append("time: ").append(LocalDateTime.now()).append('\n')
            append("where: ").append(where).append(" (thread ").append(Thread.currentThread().name).append(")\n")
            append(environment()).append('\n')
            append(stackOf(t))
        }), Charsets.UTF_8)
        error("crash in $where: ${t.javaClass.name}: ${t.message} -> ${f.name}", t)
        d.listFiles { x -> x.name.startsWith("crash-") && x.name.endsWith(".txt") }?.sortedByDescending { it.name }?.drop(KEEP_CRASHES)?.forEach { it.delete() }
        return f
    }

    fun environment(): String = "os: ${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}; " +
        "java: ${System.getProperty("java.runtime.version") ?: System.getProperty("java.version")} (${System.getProperty("java.vm.name")}); " +
        "locale: ${java.util.Locale.getDefault()}; maxHeap: ${Runtime.getRuntime().maxMemory() / (1024 * 1024)} MB"

    private fun stackOf(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    private val patterns: List<Pair<Regex, String>> = listOf(
        // PEM / OpenSSH private keys (whole block)
        Regex("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z0-9 ]*PRIVATE KEY-----|$)") to "[private key removed]",
        // PuTTY .ppk private part
        Regex("(?i)Private-Lines:\\s*\\d+[\\s\\S]*?(Private-MAC:\\s*\\S+|$)") to "[private key removed]",
        // cookies (CF_Authorization, sessions)
        Regex("(?i)\\b(set-cookie|cookie)\\s*:\\s*[^\\r\\n]+") to "$1: [removed]",
        // HTTP auth headers
        Regex("(?i)\\b(authorization|proxy-authorization)\\s*[:=]\\s*\\S+(\\s+\\S+)?") to "$1: [removed]",
        Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}") to "$1 [removed]",
        // Cloudflare Access service-token headers / JWTs
        Regex("(?i)\\b(cf-access-client-(id|secret)|cf-access-token|cf_authorization)\\s*[:=]\\s*\\S+") to "$1=[removed]",
        Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}") to "[jwt removed]",
        // key=value / "key": "value" style secrets
        Regex("(?i)(\"?(?:password|passwd|pwd|passphrase|pass|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|client[_-]?secret|otp|totp)\"?\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;}&]+)") to "$1[removed]",
        // credentials in URLs (scheme://user:pass@host)
        Regex("(?i)\\b([a-z][a-z0-9+.-]*://[^\\s/:@]+):[^\\s/@]+@") to "$1:[removed]@",
    )

    /** Masks secrets in [s] (see the class doc). */
    fun redact(s: String): String = patterns.fold(s) { acc, (re, rep) -> re.replace(acc, rep) }

    /**
     * Mirrors stderr (library warnings, stray stack traces) into the log, redacted, while still printing it.
     * Safe to call more than once.
     */
    fun captureStderr() {
        val orig = System.err
        if (orig is TeeStream) return
        System.setErr(TeeStream(orig))
    }

    private class TeeStream(private val orig: PrintStream) : PrintStream(LineSink(), true, Charsets.UTF_8.name()) {
        override fun write(b: Int) { super.write(b); orig.write(b) }
        override fun write(buf: ByteArray, off: Int, len: Int) { super.write(buf, off, len); orig.write(buf, off, len) }
        override fun flush() { super.flush(); orig.flush() }
    }

    /** Tests: the stderr line sink without swapping System.err. */
    internal fun stderrSink(): OutputStream = LineSink()

    private class LineSink : OutputStream() {
        private val buf = java.io.ByteArrayOutputStream()
        private var cut = false
        private val keys = KeyBlockFilter()
        override fun write(b: Int) {
            if (b == '\n'.code) flushLine() else if (buf.size() < MAX_LINE) buf.write(b) else cut = true
        }
        private fun flushLine() {
            val raw = buf.toString(Charsets.UTF_8.name()).trimEnd('\r'); buf.reset()
            val truncated = cut; cut = false
            val line = keys.filter(raw) ?: return
            if (line.isNotBlank()) append(redact(LocalDateTime.now().format(stamp) + " STDERR " + line + (if (truncated) " [line truncated]" else "") + "\n"))
        }
    }

    /**
     * stderr arrives line by line, so a whole-text pattern can't see a key block: drop every line from a
     * `BEGIN ... PRIVATE KEY` (or PuTTY `Private-Lines:`) to its end marker.
     */
    internal class KeyBlockFilter {
        private var inKey = false
        private var lines = 0

        /** The line to log, or null to drop it. */
        fun filter(line: String): String? {
            if (inKey) {
                lines++
                if ((line.contains("-----END") && line.contains("PRIVATE KEY-----")) || line.contains("Private-MAC:", true) || lines > 500) inKey = false
                return null
            }
            val pem = line.contains("-----BEGIN") && line.contains("PRIVATE KEY-----") && !line.contains("-----END")
            val ppk = Regex("(?i)Private-Lines:\\s*\\d+").containsMatchIn(line)
            if (pem || ppk) { inKey = true; lines = 0; return line.substringBefore(if (pem) "-----BEGIN" else "Private-Lines").trimEnd() + " [private key removed]" }
            return line
        }
    }
}
