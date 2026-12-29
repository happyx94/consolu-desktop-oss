package com.lulabs.consolu.desktop.platform

import java.io.File

/**
 * 0.1.18: Settings → About → "Copy diagnostics" and the "closed unexpectedly" notice's "Copy details": version, OS,
 * display scale, Java runtime and the last [LOG_LINES] log lines, with host names, user names and IP addresses
 * replaced ([redactPersonal]) on top of the log's own secret masking ([AppLog.redact]). Text only; nothing is sent.
 */
object Diagnostics {
    const val LOG_LINES = 200

    /** The report. [names] = saved host names / addresses / user names to mask too; [crash] = a crash report to include. */
    fun report(appVersion: String, scale: Double, names: Collection<String> = emptyList(), crash: File? = null, dir: File = AppLog.dir()): String {
        val sb = StringBuilder()
        sb.append("Consolu for Windows ").append(appVersion).append('\n')
        sb.append("OS: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version")).append(" (").append(System.getProperty("os.arch")).append(")\n")
        sb.append("Display scale: ").append(String.format(java.util.Locale.ROOT, "%.0f%%", scale * 100)).append('\n')
        sb.append("Java: ").append(System.getProperty("java.runtime.version") ?: System.getProperty("java.version"))
            .append(" (").append(System.getProperty("java.vm.name")).append(", ").append(System.getProperty("java.vendor")).append(")\n")
        sb.append("Locale: ").append(java.util.Locale.getDefault()).append("; max heap ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append(" MB\n")
        if (crash != null) {
            val text = try { crash.readText().take(64 * 1024) } catch (_: Exception) { null }
            if (text != null) sb.append("\n--- ").append(crash.name).append(" ---\n").append(text.trimEnd()).append('\n')
        }
        val lines = lastLines(dir, LOG_LINES)
        sb.append("\n--- last ").append(lines.size).append(" log lines ---\n")
        lines.forEach { sb.append(it).append('\n') }
        return redactPersonal(AppLog.redact(sb.toString()), names)
    }

    /** The newest [n] lines of consolu.log (topped up from consolu.1.log after a roll). */
    fun lastLines(dir: File, n: Int): List<String> {
        fun read(f: File) = try { if (f.isFile) f.readLines(Charsets.UTF_8) else emptyList() } catch (_: Exception) { emptyList() }
        val cur = read(File(dir, "consolu.log"))
        if (cur.size >= n) return cur.takeLast(n)
        return (read(File(dir, "consolu.1.log")).takeLast(n - cur.size)) + cur
    }

    private val ipv4 = Regex("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])")
    // five+ groups (full form), or a '::' form with at least one group; times like 01:40:12 (three groups) stay
    private val ipv6 = Regex("(?i)(?<![0-9a-f:])(?:(?:[0-9a-f]{1,4}:){4,7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){1,7}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})?|::[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})(?![0-9a-f:])")
    private val userAt = Regex("(?<![\\w.-])[A-Za-z0-9._-]{1,64}@(?=[A-Za-z0-9\\[])")
    private val homePath = Regex("(?i)([A-Z]:\\\\Users\\\\|/home/|/Users/)[^\\\\/\\s\"']+")
    private val tlds = "com|net|org|io|dev|app|xyz|cc|me|info|biz|co|us|uk|de|tw|cn|jp|local|lan|home|internal|intranet|lab|corp|box|localdomain|test|example|arpa|cloud|ai|sh|site|online|tech"
    private val fqdn = Regex("(?i)(?<![\\w.-])(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:$tlds)(?![\\w-]|\\.[a-z0-9])")

    // 0.1.20 (review 3b): MAC addresses (aa:bb:cc:dd:ee:ff / aa-bb-cc-dd-ee-ff), masked before the IPv6 rule sees them
    private val mac = Regex("(?i)(?<![0-9a-f:-])[0-9a-f]{2}([:-])[0-9a-f]{2}(?:\\1[0-9a-f]{2}){4}(?![0-9a-f:-])")
    // a one-word host name (no dots, so the suffix rule can't see it) right after `user@`, `ssh ` or `host=`
    private val labelAfterAt = Regex("(?<=<user>@)[A-Za-z0-9][A-Za-z0-9_-]{0,62}(?![\\w.-])")
    private val labelAfterSsh = Regex("(?i)(?<![\\w-])(ssh\\s+|host=)([A-Za-z0-9][A-Za-z0-9_-]{0,62})(?![\\w.:-])")
    // JSch's "Connecting to <host> port 22" with a one-word (quick-connect) host that no saved name covers
    private val labelAfterConnecting = Regex("(?i)(?<=connecting to )[A-Za-z0-9][A-Za-z0-9_-]{0,62}(?![\\w.:-])")
    private val uuid = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    /** Words after `ssh ` / `host=` that are the app talking, not a host. */
    private val LABEL_KEEP = setOf("localhost", "config", "agent", "key", "keys", "session", "sessions", "connect", "connected",
        "connection", "handshake", "server", "client", "proxycommand", "proxyjump", "sshd", "reload", "error", "failed", "ok",
        "auth", "none", "null", "unknown", "and", "or", "the", "to", "via", "host", "hosts", "user", "port", "jump", "tunnel",
        "engine", "route", "private", "channel", "transport", "exec", "kex", "version", "protocol", "banner")

    /**
     * Replaces IPv4 / IPv6 addresses, MAC addresses, `user@` prefixes, home-folder user names, host names with a common or local
     * suffix (incl. .lab / .corp / .box / .intranet / .lan / .home / .internal), one-word host
     * names after `user@`, `ssh ` or `host=` (not host ids), this PC's user name and every string in [names] (exact, case-insensitive, 3+ chars). Java class names
     * and versions survive (their last part isn't a domain suffix), so stack traces stay readable.
     */
    fun redactPersonal(text: String, names: Collection<String> = emptyList()): String {
        var s = text
        val exact = (names + listOfNotNull(System.getProperty("user.name"), (try { java.net.InetAddress.getLocalHost().hostName } catch (_: Throwable) { null })))
            .map { it.trim() }.filter { it.length >= 3 && it.lowercase() !in KEEP }.distinct().sortedByDescending { it.length }
        s = homePath.replace(s) { m -> m.groupValues[1] + "<user>" }
        s = userAt.replace(s, "<user>@")
        for (n in exact) s = Regex("(?i)(?<![\\w.-])" + Regex.escape(n) + "(?![\\w-])").replace(s, "<name>")
        s = mac.replace(s, "<mac>")
        s = labelAfterAt.replace(s) { m -> if (m.value.lowercase() in LABEL_KEEP) m.value else "<host>" }
        s = labelAfterConnecting.replace(s) { m -> if (m.value.lowercase() in LABEL_KEEP || m.value.lowercase() in KEEP) m.value else "<host>" }
        s = labelAfterSsh.replace(s) { m ->
            val v = m.groupValues[2]
            if (v.lowercase() in LABEL_KEEP || v.lowercase() in KEEP || uuid.matches(v)) m.value else m.groupValues[1] + "<host>"
        }
        s = ipv4.replace(s) { m -> if (m.value == "127.0.0.1" || m.value == "0.0.0.0") m.value else "<ip>" }
        s = ipv6.replace(s) { m -> if (m.value == "::1" || m.value == "::") m.value else "<ip>" }
        s = fqdn.replace(s, "<host>")
        return s
    }

    /** Words that are never masked even when a saved name equals them (they'd wreck the report). */
    private val KEEP = setOf("consolu", "info", "warn", "error", "java", "main", "true", "false", "null", "root", "user", "host", "localhost", "ssh")
}

/**
 * Builds [Diagnostics.report] off the UI thread (saved hosts' names, addresses and users masked), puts it on the
 * clipboard and says so. [crash] = the crash report to include (the "closed unexpectedly" notice).
 */
fun copyDiagnostics(app: com.lulabs.consolu.desktop.app.AppState, crash: File? = null) {
    val names = try { app.stores.hosts.all().flatMap { listOf(it.name, it.hostname, it.username) } } catch (_: Exception) { emptyList() }
    val scale = try { FilePicker.owner?.graphicsConfiguration?.defaultTransform?.scaleX } catch (_: Throwable) { null } ?: 1.0
    Thread({
        val text = try { Diagnostics.report(com.lulabs.consolu.desktop.app.APP_VERSION, scale, names, crash) } catch (e: Throwable) { null }
        javax.swing.SwingUtilities.invokeLater {
            val ok = text != null && try {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null); true
            } catch (_: Throwable) { false }
            lastCopied = if (ok) text else null
            app.toast(com.lulabs.consolu.desktop.i18n.tr(if (ok) "diag.copied" else "diag.copy_failed"))
        }
    }, "consolu-diagnostics").apply { isDaemon = true }.start()
}

/** Test hook: the last text [copyDiagnostics] put on the clipboard. */
@Volatile internal var lastCopied: String? = null
