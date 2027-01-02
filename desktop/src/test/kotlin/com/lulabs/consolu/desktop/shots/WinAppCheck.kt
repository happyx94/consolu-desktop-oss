package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.HostColor
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.Broadcast
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.KeyChord
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.term.OutputWords
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
import com.lulabs.consolu.desktop.ui.settings.SettingsSection
import com.lulabs.consolu.service.Prompt
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.forward.AcceptAllForwardingFilter
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.server.shell.ShellFactory
import java.awt.Rectangle
import java.awt.Robot
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * Windows check (`:desktop:winAppCheck`, run by CI at 150 % scaling): the whole app on a real Windows desktop against two
 * small SSH servers started in this process (a jump host and a target, both on 127.0.0.1), with real mouse and keyboard
 * input. Covers what the release tests on a PC used to need a person for:
 *  - Split right from the tab menu and with Alt+Shift+=: the new pane gets the keyboard (typing lands there, not in the
 *    old pane), Alt+Left goes back;
 *  - Type into all tabs reaches every pane; Esc twice keeps it on, a third Esc stops it;
 *  - the multi-line paste card (dark and light): Esc pastes nothing, Paste runs each line once;
 *  - Log to file writes what the pane prints, and stops;
 *  - a click into the old pane while the new one is still connecting keeps the keyboard there;
 *  - Settings → Keyboard: a new key for Duplicate tab is captured, works in a terminal, and Reset takes it away again;
 *  - SSH config import from a CRLF config with a ProxyJump: the preview shows the chain, Import saves it in order;
 *  - a jump chain connects through the jump host;
 *  - host colour picked in the editor is saved;
 *  - a local port forward carries bytes, its switch turns it off (the port closes) and the off switch is still easy to
 *    see in dark and light (contrast of the switch against the panel);
 *  - What's new (dark and light);
 *  - at this scale the cards' buttons and the switch sit inside the window.
 * 1.2.0 adds:
 *  - a French AZERTY keyboard (no - key): Settings → Keyboard says Alt+Shift+) splits down, and that key splits;
 *  - Reconnect all dropped tabs from the tab menu brings two dropped tabs back;
 *  - Save output writes the pane's text; Reopen closed tab (palette) brings a closed split tab back, both panes;
 *  - What's new shows once after an upgrade and not again on the next start (version read back from disk);
 *  - What's new and the paste card in Traditional Chinese, inside the window.
 * 1.3.0 adds:
 *  - OSC 52: a remote program's copy (sent in two pieces) lands on the clipboard, never shows in the terminal, and
 *    nothing is copied once Settings turns it off;
 *  - Ctrl+V of files copied in Explorer uploads them over SFTP (nothing typed into the shell);
 *  - the show / hide key (Ctrl+Alt+`) brings a minimised window back and sends it down again (reported as NOTE lines
 *    while it settles in; they don't fail the build).
 * 1.4.0 adds:
 *  - Run on connect: typed into each new shell of the host; the editor field fits (English and Chinese);
 *  - Duplicate, Split and a reopened tab go back to the folder the shell reported, before Run on connect; with Settings
 *    off they don't (negative control).
 * 1.5.0 adds:
 *  - the cd line of a duplicated, split or reopened tab is taken off the screen again (printf after the cd);
 *  - the show / hide key checks are real checks now (they were NOTE lines while they settled in);
 *  - Settings → Terminal → Copy for bash / zsh puts the shell lines on the clipboard; the tab menu copies the folder;
 *  - a file transfer puts a progress bar on the taskbar button and takes it away when done.
 * 1.6.0 adds:
 *  - the shell reports where prompts and output are (OSC 7 / 133); a new pane's cd leaves one clean prompt for a
 *    one-line, a two-line and a transient (redrawn shorter after Enter) prompt;
 *  - Ctrl+Shift+Page Up / Page Down scroll to the previous / next command's prompt, and back to the bottom;
 *  - Copy last output (tab menu, English and Chinese) puts the last command's output on the clipboard;
 *  - the click-away check waits for the new pane to settle before typing (it used to race its cd).
 * 1.8.0 adds:
 *  - a click on a command's mark on the scrollbar scrolls to that command; hovering it names the command and exit code;
 *  - an idle pane, and one in a full-screen program, ask for no scrollbar repaints (they used to, 4 times a second);
 *  - the full-scrollback marks run with the scrollback really capped at 500 lines;
 *  - Settings → Terminal → Run a pasted line right away (inside the window, English and Chinese) brings back running a
 *    pasted line at once.
 * 1.9.0 adds:
 *  - Enter in a pane whose session ended reconnects it (after Disconnect, and after `exit` in Chinese); the Enter that
 *    ran `exit`, or a quick second tap, doesn't;
 *  - Files → Go to folder: a click on the path, Ctrl+L in the panel and the palette (English and Chinese) take a typed
 *    path; a file path opens its folder with the file picked; a path that isn't there says so and stays put; Esc puts
 *    the path back; Ctrl+L in the terminal still goes to the shell;
 *  - the Files list from the keyboard: arrows, type-ahead, Enter into a folder, Backspace back up with the folder picked.
 * 1.15.0 adds:
 *  - paths printed in the terminal: Ctrl+click on a folder opens Files there, on a file opens it in the editor (an
 *    absolute path, and `file:line` read from the shell's folder), on a path that isn't on the server only says so;
 *    a plain click does nothing; the notice and the link menu in Traditional Chinese.
 * 1.16.0 adds:
 *  - Ctrl+click on a path a moment after Files was never opened lists only that folder (no stop at home or the shell's
 *    folder first);
 *  - Paste-mode right-click → Copy path uses the folder from when the line was printed, not the shell's folder now;
 *  - MIME types, domain/path text and Windows switches print plain next to a real relative path that links;
 *  - a path too long for one row links on both rows as one path, and Ctrl+click on the second row uses all of it;
 *  - inside `ssh` to another machine (and when only that machine's folder reports say so) a Ctrl+clicked path says
 *    it's on the other machine, with Open anyway; after `exit` paths open as before;
 *  - Open in default app: a save the server already holds isn't called a server change; a save that keeps both the
 *    size and the time is still sent;
 *  - pinned folders in Files: pin, jump back from the pin menu, kept per host, unpin; all of it in Traditional Chinese.
 * Screenshots go to the folder in args[0]. Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
private val wr = ArrayList<String>()
@Volatile private var wWin: java.awt.Window? = null
private val sessionsOpened = AtomicInteger()
private val shellsStarted = AtomicInteger()
/** While set, the servers take a few seconds to accept a key, so a new pane stays "connecting" long enough to click away. */
@Volatile private var slowAuth = false
/** 1.6.0: the prompt [LineShell] draws: one line, two lines, or two lines redrawn as "> command" after Enter. */
private enum class PromptMode { ONE, TWO, TRANSIENT }
@Volatile private var promptMode = PromptMode.ONE
/** 1.6.0: while set, [LineShell] marks each command's output (OSC 133 C / D), as shells with the setup lines do. */
@Volatile private var markOutput = false
/** 1.16.0 review: while false, the home shell sends no folder reports (a shell without the setup lines). */
@Volatile private var homeReports = true
/** 1.23.0: the machine name the shell's folder reports carry (a real server reports its own, e.g. ip-10-0-0-5). */
@Volatile private var homeName = "localhost"
/**
 * 1.20.0: what the servers answer to the server-glance command ([com.lulabs.consolu.desktop.session.ServerGlance.COMMAND]);
 * null = they refuse it, like a server without /proc, so the glance stays away in every other check.
 */
@Volatile private var glanceAnswer: String? = null

/** 1.20.0: a one-off command (exec channel) that prints [text] and exits. */
private class CannedCommand(private val text: String) : Command {
    private lateinit var out: OutputStream
    private var exit: ExitCallback? = null
    override fun setInputStream(i: InputStream) {}
    override fun setOutputStream(o: OutputStream) { out = o }
    override fun setErrorStream(e: OutputStream) {}
    override fun setExitCallback(c: ExitCallback) { exit = c }
    override fun start(channel: ChannelSession, env: Environment) {
        Thread({ try { out.write(text.toByteArray(Charsets.UTF_8)); out.flush() } catch (_: Exception) { }; exit?.onExit(0) }, "ci-exec").apply { isDaemon = true }.start()
    }
    override fun destroy(channel: ChannelSession) {}
}

/** A tiny line shell: echoes what is typed, runs `echo …`, `clear` and `exit`. No bracketed paste (so the paste card shows). */
private class LineShell : Command, Runnable {
    private lateinit var inp: InputStream
    private lateinit var out: OutputStream
    private var exit: ExitCallback? = null
    @Volatile private var open = true
    override fun setInputStream(i: InputStream) { inp = i }
    override fun setOutputStream(o: OutputStream) { out = o }
    override fun setErrorStream(e: OutputStream) {}
    override fun setExitCallback(c: ExitCallback) { exit = c }
    override fun start(channel: ChannelSession, env: Environment) { shellsStarted.incrementAndGet(); Thread(this, "ci-shell").apply { isDaemon = true }.start() }
    override fun destroy(channel: ChannelSession) { open = false }
    private fun w(s: String) { out.write(s.toByteArray(Charsets.UTF_8)); out.flush() }
    override fun run() {
        val line = java.io.ByteArrayOutputStream()
        var last = ""; var pend = -1
        // 1.4.0: like a shell with integration, each prompt reports the folder (OSC 7)
        var cwd = "/home/ci"
        var mode = promptMode
        // 1.16.0: `ssh <host>` / `nest <host>` act as a shell on another machine until `exit` (a host named quiet…
        // reports no folder, like a shell without the setup lines)
        var nested: String? = null
        fun prompt() {
            mode = promptMode
            val n = nested
            if (n != null) {
                w((if (n.startsWith("quiet")) "" else "\u001b]7;file://$n" + cwd.replace(" ", "%20") + "\u0007") + "$n$ ")
                return
            }
            val report = if (!homeReports) "" else "\u001b]7;file://$homeName" + cwd.replace(" ", "%20") + "\u0007"
            w(report + if (mode == PromptMode.ONE) "$ " else "\r\n[$cwd]\r\n$ ")
        }
        try {
            w("ready\r\n"); prompt()
            while (open) {
                val b = if (pend >= 0) pend.also { pend = -1 } else inp.read(); if (b < 0) break
                when (b) {
                    13, 10 -> {
                        if (b == 10 && line.size() == 0) continue
                        val cmd = line.toString(Charsets.UTF_8).trim(); line.reset()
                        if (cmd.isNotEmpty()) last = cmd
                        // 1.6.0: a transient prompt goes back to where the prompt began and redraws it short
                        if (mode == PromptMode.TRANSIENT) w("\u001b[2A\r\u001b[J> $cmd\r\n") else w("\r\n")
                        if (markOutput) w("\u001b]133;C\u0007")
                        var code = 0
                        when {
                            cmd == "exit" && nested != null -> { w("logout\r\nConnection to $nested closed.\r\n"); nested = null }
                            cmd == "exit" -> { exit?.onExit(0); return }
                            // 1.16.0 review: an ssh that ends without a word (`-q`, Ctrl+C at its password prompt)
                            cmd.startsWith("ssh -q ") -> {}
                            cmd.startsWith("ssh ") || cmd.startsWith("nest ") -> { nested = cmd.substringAfterLast(' '); w("Welcome to $nested\r\n") }
                            cmd == "clear" -> w("\u001b[H\u001b[2J")
                            // 1.3.0: an OSC 52 copy, written in two pieces (the terminal must put them back together)
                            cmd.startsWith("osc52 ") -> {
                                val b = java.util.Base64.getEncoder().encodeToString(cmd.removePrefix("osc52 ").toByteArray(Charsets.UTF_8))
                                w("\u001b]52;c;" + b.take(5)); Thread.sleep(80); w(b.drop(5) + "\u0007copied\r\n")
                            }
                            // 1.4.0: a folder change reported the way shells with integration do (OSC 7)
                            // (1.6.0: silent, like a real shell; the next prompt's report says where it is)
                            cmd.startsWith("cd ") -> {
                                var p = cmd.removePrefix("cd ").trim()
                                if (p.startsWith("'") && p.endsWith("'") && p.length >= 2) p = p.substring(1, p.length - 1).replace("'\\''", "'")
                                cwd = p
                            }
                            cmd == "pwd" -> w(cwd + "\r\n")
                            // 1.6.0: enough output to scroll
                            cmd.startsWith("rows ") -> w((1..(cmd.removePrefix("rows ").toIntOrNull() ?: 1)).joinToString("") { "row $it\r\n" })
                            cmd.startsWith("echo ") -> w(cmd.removePrefix("echo ") + "\r\n")
                            // 1.11.0: a command that takes a while (ms)
                            // 1.20.0: a command still running after its first line (no prompt yet)
                            cmd.startsWith("slowecho ") -> { w(cmd.removePrefix("slowecho ") + "\r\n"); Thread.sleep(3_000); w("finished\r\n") }
                            cmd.startsWith("sleep ") -> { Thread.sleep(cmd.removePrefix("sleep ").trim().toLongOrNull() ?: 0L); w("slept\r\n") }
                            // 1.25.0: a job that prints a line every few hundred ms (n lines, ms apart, "<label> k"), then "<label> done"
                            cmd.startsWith("ticks ") -> {
                                val a = cmd.removePrefix("ticks ").trim().split(' ')
                                val n = a.getOrNull(0)?.toIntOrNull() ?: 1; val ms = a.getOrNull(1)?.toLongOrNull() ?: 500L
                                val label = a.getOrNull(2) ?: "tick"
                                for (k in 1..n) { w("$label $k\r\n"); Thread.sleep(ms) }
                                w("$label done\r\n")
                            }
                            // 1.25.0: tmux's status-bar clock once a second, in the bytes tmux 3.4 sends once the pane is full: hide the
                            // cursor, colours, CR LF down to the status row, the status text, then back up (no output of the job's own)
                            cmd.startsWith("clockbar ") -> {
                                val n = cmd.removePrefix("clockbar ").trim().toIntOrNull() ?: 1
                                for (k in 1..n) {
                                    Thread.sleep(1_000)
                                    w("\u001b7\u001b[?25l\u001b[30m\u001b[42m\r\n[0] 0:bash*  12:00:%02d\u001b(B\u001b[m\u001b[?12l\u001b[?25h\u001b8".format(k))
                                }
                                w("clocked\r\n")
                            }
                            // 1.7.0: a command that fails (exit code 1 in its OSC 133 D)
                            cmd == "false" -> code = 1
                            // 1.8.0: a full-screen program (vim, less, htop) and back
                            cmd == "fullscreen" -> w("\u001b[?1049h\u001b[H\u001b[2Jfull screen app\r\n")
                            cmd == "leave" -> w("\u001b[?1049l")
                            cmd.isEmpty() -> {}
                            else -> w("$cmd: done\r\n")
                        }
                        if (markOutput) w("\u001b]133;D;$code\u0007")
                        prompt()
                    }
                    127, 8 -> if (line.size() > 0) { val a = line.toByteArray(); line.reset(); line.write(a, 0, a.size - 1); w("\b \b") }
                    // 1.23.0: ↑ brings back the last command (the shell redraws the line), like readline
                    27 -> {
                        // a lone Esc (Type into all tabs' Esc ×3) isn't a key sequence: the next byte is read as itself
                        val k1 = inp.read()
                        if (k1 == '['.code || k1 == 'O'.code) {
                            var k2 = inp.read()
                            while (k1 == '['.code && k2 in 0x20..0x3f) k2 = inp.read()
                            if (k2 == 'A'.code && last.isNotEmpty()) {
                                w("\b \b".repeat(line.size())); line.reset()
                                line.write(last.toByteArray(Charsets.UTF_8)); w(last)
                            }
                        } else if (k1 >= 0) pend = k1
                    }
                    // 1.23.0: Tab completes a word the shell knows ("sta" → "started"), else it's a Tab as before
                    9 -> {
                        val now = line.toString(Charsets.UTF_8)
                        val word = now.substringAfterLast(' ')
                        val full = listOf("started", "deployed").firstOrNull { word.isNotEmpty() && it.startsWith(word) && it != word }
                        if (full != null) { val rest = full.removePrefix(word); line.write(rest.toByteArray(Charsets.UTF_8)); w(rest) }
                        else { line.write(b); out.write(b); out.flush() }
                    }
                    else -> if (b >= 32) { line.write(b); out.write(b); out.flush() }
                }
            }
        } catch (_: Exception) { }
        exit?.onExit(0)
    }
}

private fun server(dir: File, name: String): SshServer = SshServer.setUpDefaultServer().apply {
    host = "127.0.0.1"; port = 0
    keyPairProvider = SimpleGeneratorHostKeyProvider(File(dir, "$name-hostkey").toPath())
    publickeyAuthenticator = org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator { _, _, _ -> if (slowAuth) Thread.sleep(4000); true }
    // 1.18.0: hosts that ask for a password (Connect all takes them in turns)
    passwordAuthenticator = org.apache.sshd.server.auth.password.PasswordAuthenticator { _, pw, _ -> pw == CI_PASSWORD }
    forwardingFilter = AcceptAllForwardingFilter.INSTANCE
    shellFactory = ShellFactory { LineShell() }
    // 1.20.0: the server glance's command gets [glanceAnswer]; anything else is refused, as before there was a factory
    commandFactory = org.apache.sshd.server.command.CommandFactory { _, command ->
        val a = glanceAnswer
        if (a != null && command == com.lulabs.consolu.desktop.session.ServerGlance.COMMAND) CannedCommand(a)
        else throw java.io.IOException("not supported: $command")
    }
    // 1.3.0: SFTP into a folder of the check's own (uploads from Ctrl+V of copied files land here)
    subsystemFactories = listOf(org.apache.sshd.sftp.server.SftpSubsystemFactory())
    fileSystemFactory = org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory(File(dir, "sftp-root").apply { mkdirs() }.toPath())
    addSessionListener(object : org.apache.sshd.common.session.SessionListener {
        override fun sessionCreated(session: org.apache.sshd.common.session.Session) { sessionsOpened.incrementAndGet() }
    })
    start()
}

/** Echo server behind the port forward. */
private fun echoServer(): ServerSocket = ServerSocket().apply {
    bind(InetSocketAddress("127.0.0.1", 0))
    Thread({
        while (!isClosed) try {
            val s = accept()
            Thread({ s.use { c -> c.getInputStream().copyTo(c.getOutputStream()) } }, "ci-echo").apply { isDaemon = true }.start()
        } catch (_: Exception) { }
    }, "ci-echo-accept").apply { isDaemon = true }.start()
}

fun main(args: Array<String>) {
    // Windows CI; elsewhere only on request (-Pwinapp.anyOs=1, e.g. under Xvfb while working on it)
    if (!System.getProperty("os.name").lowercase().contains("win") && System.getProperty("consolu.winapp.anyOs") != "1") { println("CHECK SKIP not Windows"); return }
    val out = File(args.getOrElse(0) { "build/win-app-shots" }).apply { mkdirs() }
    // never hang the build: whatever is stuck (a modal on the UI thread, a server that won't stop), give up after 15 minutes
    Thread {
        Thread.sleep(15 * 60_000L)
        synchronized(wr) { wr.add("CHECK FAIL watchdog: still running after 15 minutes") }
        println("CHECK FAIL watchdog: still running after 15 minutes"); println("::error title=winAppCheck::watchdog: still running after 15 minutes")
        try { File(out, "checks.txt").writeText(synchronized(wr) { wr.joinToString("\n") } + "\n") } catch (_: Throwable) { }
        Runtime.getRuntime().halt(3)
    }.apply { isDaemon = true; name = "ci-watchdog" }.start()
    val dir = Files.createTempDirectory("consolu-winapp").toFile()
    val sshDir = File(dir, "dot-ssh").apply { mkdirs() }
    System.setProperty("consolu.sshDir", sshDir.path)
    System.setProperty("consolu.logDir", File(dir, "logs").path)
    val jump = server(dir, "jump"); val target = server(dir, "target")
    val echo = echoServer()
    installSessionEngine()
    val app = AppState.create(dir)
    val keyId = app.stores.keys.add(SshKeys.generate(KeyType.RSA, "ci", 3072), "CI key", "generate", false).id
    val now = System.currentTimeMillis()
    fun save(h: Host) = app.stores.hosts.save(h.copy(group = "CI", createdAt = now, updatedAt = now))
    val lab = save(Host(id = newId(), name = "lab", hostname = "127.0.0.1", port = target.port, username = "ci", auth = HostAuth.Key(keyId)))
    val gate = save(Host(id = newId(), name = "gate", hostname = "127.0.0.1", port = jump.port, username = "ci", auth = HostAuth.Key(keyId)))
    val inner = save(Host(id = newId(), name = "inner", hostname = "127.0.0.1", port = target.port, username = "ci", auth = HostAuth.Key(keyId),
        route = Route.Jump(listOf(gate.id))))
    // CRLF, as Notepad writes it
    File(sshDir, "config").writeText(listOf(
        "Host ci-gate", "  HostName 127.0.0.1", "  Port ${jump.port}", "  User ci",
        "Host ci-db", "  HostName db.internal.example", "  User ops", "  ProxyJump ci-gate", "").joinToString("\r\n"))
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            wWin = w
            Thread {
                try { drive(app, engine, lab, inner, jump.port, echo.localPort, out, dir) } catch (t: Throwable) { t.printStackTrace(); ck("no exception (${t.javaClass.simpleName}: ${t.message})", false) } finally {
                    val fails = wr.count { it.contains("CHECK FAIL") }
                    println(if (fails == 0) "CHECK PASS all (${wr.size})" else "CHECK FAIL $fails of ${wr.size}")
                    File(out, "checks.txt").writeText(wr.joinToString("\n") + "\n")
                    // tidy up, but never let shutdown hold the exit
                    val tidy = Thread {
                        try { engine.shutdown() } catch (_: Throwable) { }
                        try { jump.stop(true); target.stop(true); echo.close() } catch (_: Throwable) { }
                        dir.deleteRecursively()
                    }.apply { isDaemon = true }
                    tidy.start(); tidy.join(20_000)
                    System.out.flush()
                    Runtime.getRuntime().halt(if (fails > 0) 2 else 0)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private const val CI_PASSWORD = "ci-pass-1"

/** The sign-in / host key question: a dialog window of its own, once it's on screen and has the keyboard. */
private fun askDialog(ms: Long = 10_000): java.awt.Window? {
    var d: java.awt.Window? = null
    waitUntil(ms) { d = sw2 { java.awt.Window.getWindows().firstOrNull { it is java.awt.Dialog && it.isShowing && it.isActive } }; d != null }
    return d
}

/** 1.18.0: mouse buttons released in the app's windows (the robot's clicks as the app got them, not as sent). */
private val mouseUps = java.util.concurrent.atomic.AtomicInteger()
@Volatile private var lastMouseUpAt = 0L
private val mouseWatch: Unit = run {
    java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ e ->
        if (e.id == java.awt.event.MouseEvent.MOUSE_RELEASED) { lastMouseUpAt = System.currentTimeMillis(); mouseUps.incrementAndGet() }
    }, java.awt.AWTEvent.MOUSE_EVENT_MASK)
}

/** Until a click now can't join the last one into a double-click (the desktop's double-click time after the last release). */
private fun pastDoubleClick() {
    val gap = (java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval") as? Int ?: 500).toLong() + 150
    waitUntil(gap + 5_000) { System.currentTimeMillis() - lastMouseUpAt > gap }
}

private fun sw(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun waitUntil(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}
/** A result that is reported but doesn't fail the run (a new check settling in on the runner). */
private fun note(name: String, ok: Boolean) = synchronized(wr) { wr.add("NOTE ${if (ok) "PASS" else "MISS"} $name"); println(wr.last()) }
private fun clip(): String? { var s: String? = null; sw { s = try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String } catch (_: Throwable) { null } }; return s }
private class FileListSelection(val files: List<File>) : java.awt.datatransfer.Transferable {
    override fun getTransferDataFlavors() = arrayOf(java.awt.datatransfer.DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(f: java.awt.datatransfer.DataFlavor) = f == java.awt.datatransfer.DataFlavor.javaFileListFlavor
    override fun getTransferData(f: java.awt.datatransfer.DataFlavor): Any = files
}
private fun ck(name: String, ok: Boolean) = synchronized(wr) {
    wr.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(wr.last())
    if (!ok) println("::error title=winAppCheck::$name")
}
private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun grab(w: java.awt.Window): BufferedImage =
    Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
private fun shot(w: java.awt.Window, f: File, settle: Long = 800) {
    Thread.sleep(settle)
    val img = grab(w); ImageIO.write(img, "png", f); println("shot ${f.name} ${img.width}x${img.height}")
}
private val robot by lazy { Robot().apply { autoDelay = 30 } }
/**
 * The window the probes are laid out in: over a live session a dialog is its own undecorated window laid over the whole
 * main window, title bar included (so its origin is not the main window's content origin on a decorated Windows frame).
 */
private fun probeWin(w: java.awt.Window): java.awt.Window {
    var d: java.awt.Window? = null
    sw { d = java.awt.Window.getWindows().lastOrNull { it is java.awt.Dialog && it.isShowing && it.isUndecorated } }
    return d ?: w
}
private fun at(w0: java.awt.Window, name: String): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val w = probeWin(w0)
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width / 2.0) / s).toInt(), c.y + ((r.y + r.height / 2.0) / s).toInt())
}
/** The probe sits fully inside the window's content (window pixels). */
private fun inside(w0: java.awt.Window, name: String): Boolean {
    val r = UiProbe.rects[name] ?: return false
    val w = probeWin(w0)
    val c = content(w); val s = scale(w)
    return r.x >= 0 && r.y >= 0 && r.x + r.width <= c.width * s + 1 && r.y + r.height <= c.height * s + 1
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250) }
private fun press(btn: Int) { robot.mousePress(btn); Thread.sleep(80); robot.mouseRelease(btn); Thread.sleep(450) }
private fun click(w: java.awt.Window, name: String, btn: Int = InputEvent.BUTTON1_DOWN_MASK): Boolean {
    val p = at(w, name) ?: run { ck("probe $name on screen", false); return false }
    move(p); press(btn); return true
}
/**
 * Clicks probe [name] until [done] holds (up to 3 tries, the mouse leaving and coming back in between). A desktop runner
 * now and then loses a click; the retry only happens while nothing happened, so it never clicks twice into an effect.
 */
private fun clickUntil(w: java.awt.Window, name: String, ms: Long = 2_000, done: () -> Boolean): Boolean {
    for (i in 1..3) {
        val p = at(w, name) ?: run { waitUntil(1_000) { UiProbe.rects[name] != null }; at(w, name) } ?: break
        move(java.awt.Point(p.x + 40, p.y + 40)); move(p); press(InputEvent.BUTTON1_DOWN_MASK)
        if (waitUntil(ms, done)) { if (i > 1) println("note: $name took $i clicks"); return true }
    }
    return done()
}
private fun chord(vararg keys: Int) { for (k in keys) robot.keyPress(k); for (k in keys.reversed()) robot.keyRelease(k); Thread.sleep(250) }
private fun typeKeys(text: String) {
    for (ch in text) {
        fun tap(k: Int, shift: Boolean) { if (shift) robot.keyPress(KeyEvent.VK_SHIFT); robot.keyPress(k); robot.keyRelease(k); if (shift) robot.keyRelease(KeyEvent.VK_SHIFT) }
        when (ch) {
            '\n' -> tap(KeyEvent.VK_ENTER, false); ' ' -> tap(KeyEvent.VK_SPACE, false); '-' -> tap(KeyEvent.VK_MINUS, false)
            else -> tap(KeyEvent.getExtendedKeyCodeForChar(ch.lowercaseChar().code), ch.isUpperCase())
        }
    }
    Thread.sleep(300)
}
private fun setClip(s: String) { sw { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(s), null) }; Thread.sleep(200) }
private fun screenOf(tab: Tab?): String { var s = ""; tab?.terminal?.let { v -> sw { s = v.screenText() } }; return s }
/** 1.6.0: true once [tab]'s screen hasn't changed for [quietMs] (within [ms]). */
private fun settled(tab: Tab?, quietMs: Long, ms: Long): Boolean {
    val end = System.currentTimeMillis() + ms
    var last = screenOf(tab); var since = System.currentTimeMillis()
    while (System.currentTimeMillis() < end) {
        Thread.sleep(100)
        val now = screenOf(tab)
        if (now != last) { last = now; since = System.currentTimeMillis() } else if (System.currentTimeMillis() - since >= quietMs) return true
    }
    return false
}
/** 1.6.0: the top line shown in [tab]'s pane (scrolled into the scrollback or not), and how far up it is scrolled. */
private fun topLine(tab: Tab?): Pair<String, Int> {
    var r = "" to 0
    tab?.terminal?.let { v -> sw {
        val m = (v.widget.terminalPanel as com.jediterm.terminal.ui.TerminalPanel).verticalScrollModel
        val b = v.widget.terminalTextBuffer
        b.lock(); try { r = b.getLine(m.value).text.trimEnd() to m.value } finally { b.unlock() }
    } }
    return r
}
private fun lines(tab: Tab?, exact: String) = screenOf(tab).lines().count { it.trimEnd() == exact }
private fun live(t: Tab?) = t != null && t.state == TabState.CONNECTED && t.terminal != null && t.shellAttached
private fun focusedTerminal(engine: SessionEngine): Tab? {
    var r: Tab? = null
    sw {
        val f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        r = engine.tabObjects.firstOrNull { t -> t.terminal?.let { v -> f != null && SwingUtilities.isDescendingFrom(f, v.widget) } == true }
    }
    return r
}
/**
 * 1.17.0: gives [tab]'s terminal the keyboard and waits until it has it, asking again while it waits (on a busy machine a
 * closing menu or card can hand the focus back after the first request).
 */
private fun focusPane(engine: SessionEngine, tab: Tab?, ms: Long = 8_000): Boolean {
    if (tab == null) return false
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) {
        sw { tab.terminal?.focus() }
        if (waitUntil(800) { focusedTerminal(engine) === tab }) return true
    }
    return focusedTerminal(engine) === tab
}

/** 1.17.0: probe [name]'s place once it has stayed the same for [quietMs] (at most [ms]); null when it never showed. */
private fun steadyRect(name: String, quietMs: Long = 600, ms: Long = 8_000): Rectangle? {
    val end = System.currentTimeMillis() + ms
    var last = UiProbe.rects[name]; var since = System.currentTimeMillis()
    while (System.currentTimeMillis() < end) {
        Thread.sleep(100)
        val now = UiProbe.rects[name]
        if (now != last) { last = now; since = System.currentTimeMillis() } else if (now != null && System.currentTimeMillis() - since >= quietMs) return now
    }
    return UiProbe.rects[name]
}

/** Wheel-scrolls under the mouse at [anchor] until [name] is fully inside the window. */
private fun reveal(w: java.awt.Window, name: String, anchor: java.awt.Point) {
    for (i in 0 until 20) {
        if (inside(w, name)) return
        val r = UiProbe.rects[name]
        move(anchor); robot.mouseWheel(if (r != null && r.y < 0) -2 else 2); Thread.sleep(350)
    }
}
private fun lum(rgb: Int): Double {
    fun ch(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
    return 0.2126 * ch(rgb shr 16 and 255) + 0.7152 * ch(rgb shr 8 and 255) + 0.0722 * ch(rgb and 255)
}
/**
 * How well probe [name] stands out from the panel behind it: the background is the median of a strip just above and
 * just below the box, and the result is the contrast that at least 4 % of the box's pixels reach (the thumb and the
 * track's outline, not one anti-aliased edge pixel).
 */
private fun contrastOf(w: java.awt.Window, name: String): Double {
    val r = UiProbe.rects[name] ?: return 0.0
    val img = grab(w)
    val k = img.width.toDouble() / content(w).width / scale(w) // capture pixels per window pixel
    fun px(x: Int, y: Int) = img.getRGB(((x * k).toInt()).coerceIn(0, img.width - 1), ((y * k).toInt()).coerceIn(0, img.height - 1))
    val around = ArrayList<Double>()
    for (x in r.x until r.x + r.width step 2) { around.add(lum(px(x, r.y - 4))); around.add(lum(px(x, r.y + r.height + 3))) }
    around.sort()
    val bg = around[around.size / 2]
    val cs = ArrayList<Double>()
    for (y in r.y until r.y + r.height) for (x in r.x until r.x + r.width) {
        val l = lum(px(x, y)); cs.add((maxOf(l, bg) + 0.05) / (minOf(l, bg) + 0.05))
    }
    cs.sortDescending()
    return cs[(cs.size * 0.04).toInt().coerceAtMost(cs.size - 1)]
}

/**
 * 1.23.0: with the watch chip showing, the tab strip and the buttons on the right are all whole: the tab at its full
 * width left of the chip (not under it), Files, Forwards and Disconnect inside the window.
 */
private fun narrowChrome(tag: String, w: java.awt.Window, t: Tab) {
    steadyRect("watch-chip")
    val tab = UiProbe.rects["tab:" + t.id]; val chip = UiProbe.rects["watch-chip"]
    ck("$tag: the tab is whole, left of the chip ($tab / $chip)", tab != null && chip != null && tab.x >= 0 && tab.x + tab.width <= chip.x && inside(w, "tab:" + t.id))
    ck("$tag: + is there too (${UiProbe.rects["tab-new"]})", UiProbe.rects["tab-new"]?.let { n -> chip != null && n.x + n.width <= chip.x } == true)
    for (b in listOf("files-button", "fwd-button", "session-disconnect")) ck("$tag: $b is inside the window (${UiProbe.rects[b]})", inside(w, b))
    if ("server-glance" in UiProbe.shown) ck("$tag: the glance sits between the chip and Files", UiProbe.rects["server-glance"]?.let { g ->
        chip != null && g.x >= chip.x + chip.width - 1 && g.x + g.width <= (UiProbe.rects["files-button"]?.x ?: -1) + 1 } == true)
}

/**
 * 1.23.0: the typed text in a field of a dialog window (titled [title]) is really drawn: the field's height in dp (a field
 * squeezed below its own height clips its text away), and how much of it, in dp², stands out at 3:1 or more from the
 * field's own background (the text; the caret alone is ~40 dp²). null when the dialog or the field isn't there.
 */
private fun fieldInk(title: String, name: String): Pair<Double, Double>? {
    var d: java.awt.Window? = null
    sw { d = java.awt.Window.getWindows().lastOrNull { it is java.awt.Dialog && it.isShowing && it.title == title } }
    val dw = d ?: return null
    val r = UiProbe.rects[name] ?: return null
    val s = scale(dw)
    val img = grab(dw)
    val k = img.width.toDouble() / content(dw).width / s // capture pixels per probe pixel
    fun px(x: Int, y: Int) = img.getRGB(((x * k).toInt()).coerceIn(0, img.width - 1), ((y * k).toInt()).coerceIn(0, img.height - 1))
    val m = (6 * s).toInt() // inside the outline
    val ls = ArrayList<Double>()
    for (y in r.y + m until r.y + r.height - m) for (x in r.x + m until r.x + r.width - m) ls.add(lum(px(x, y)))
    if (ls.isEmpty()) return r.height / s to 0.0
    val bg = ls.sorted()[ls.size / 2]
    val ink = ls.count { l -> (maxOf(l, bg) + 0.05) / (minOf(l, bg) + 0.05) >= 3.0 }
    return r.height / s to ink / (s * s)
}

/** Right-clicks the tab and returns the screen point of its "Split right" menu item, or null. */
/** Tab menu → Split right, retrying the menu when the click was lost; true once [done]. */
private fun menuSplit(w: java.awt.Window, tab: Tab, done: () -> Boolean): Boolean {
    for (i in 1..3) {
        val p = splitRightItem(w, tab) ?: continue
        move(p); press(InputEvent.BUTTON1_DOWN_MASK)
        if (waitUntil(2_000, done)) { if (i > 1) println("note: Split right took $i tries"); return true }
        robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); Thread.sleep(300)
    }
    return done()
}
private fun splitRightItem(w: java.awt.Window, tab: Tab): java.awt.Point? {
    click(w, "tab:" + tab.id, InputEvent.BUTTON3_DOWN_MASK)
    var item: java.awt.Point? = null
    waitUntil(3_000) {
        sw {
            item = null
            fun walk(c: java.awt.Component) {
                if (c is javax.swing.JMenuItem && c.isShowing && c.text == "Split right") item = c.locationOnScreen.let { p -> java.awt.Point(p.x + c.width / 2, p.y + c.height / 2) }
                if (c is java.awt.Container) c.components.forEach { walk(it) }
            }
            for (wnd in java.awt.Window.getWindows()) if (wnd.isShowing) walk(wnd)
        }
        item != null
    }
    return item
}

private fun drive(app: AppState, engine: SessionEngine, lab: Host, inner: Host, jumpPort: Int, echoPort: Int, out: File, dir: File) {
    waitUntil(20_000) { wWin?.isShowing == true }
    Thread.sleep(2500)
    val w = wWin!!
    // fit the window on the runner's screen (the scale makes the screen smaller in window units)
    sw {
        val b = w.graphicsConfiguration.bounds; val ins = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(w.graphicsConfiguration)
        w.setBounds(b.x + ins.left, b.y + ins.top, minOf(1280, b.width - ins.left - ins.right), minOf(800, b.height - ins.top - ins.bottom))
        w.toFront()
    }
    Thread.sleep(1200)
    println("scale ${scale(w)} window ${w.bounds} screen ${w.graphicsConfiguration.bounds}")
    val want = System.getProperty("sun.java2d.uiScale")?.toDoubleOrNull()
    if (want != null && System.getProperty("os.name").lowercase().contains("win")) ck("window runs at ${(want * 100).toInt()} % (got ${(scale(w) * 100).toInt()} %)", Math.abs(scale(w) - want) < 0.01)
    sw { app.setTheme(Theme.DARK); app.setLanguage("en") }

    // ================================================================ 1. connect, type
    sw { app.connect(lab) }
    val t1 = engine.tabObjects.first { it.host.id == lab.id }
    ck("lab connects to the in-process server", waitUntil(40_000) { live(t1) })
    // a real click on the terminal, so Windows treats this window as the one in front and Robot keys reach it
    content(w).let { c -> move(java.awt.Point(c.x + c.width * 2 / 3, c.y + c.height / 2)) }
    press(InputEvent.BUTTON1_DOWN_MASK)
    sw { t1.terminal!!.focus() }; Thread.sleep(500)
    typeKeys("echo first\n")
    ck("typed command runs", waitUntil(4_000) { lines(t1, "first") == 1 })

    // ================================================================ 2. Split right from the tab menu: the new pane gets the keyboard
    val item = splitRightItem(w, t1)
    ck("tab menu shows Split right", item != null)
    shot(w, File(out, "01-tab-menu.png"), 300)
    item?.let { move(it); press(InputEvent.BUTTON1_DOWN_MASK) }
    ck("menu split: a second pane", waitUntil(3_000) { engine.tabObjects.size == 2 } || menuSplit(w, t1) { engine.tabObjects.size == 2 })
    val t2 = engine.tabObjects.firstOrNull { it !== t1 }
    ck("menu split: the new pane connects", waitUntil(40_000) { live(t2) })
    ck("menu split: the new pane has the keyboard (owner: ${focusedTerminal(engine)?.id}, want ${t2?.id})", waitUntil(4_000) { focusedTerminal(engine) === t2 && engine.activeId == t2?.id })
    typeKeys("echo menusplit\n")
    ck("menu split: typing lands in the new pane, not the old one", waitUntil(4_000) { lines(t2, "menusplit") == 1 } && lines(t1, "menusplit") == 0)
    shot(w, File(out, "02-split-menu-typed.png"), 300)

    // ================================================================ 3. Alt+Shift+= from the keyboard, then Alt+Left
    chord(KeyEvent.VK_ALT, KeyEvent.VK_SHIFT, KeyEvent.VK_EQUALS)
    ck("Alt+Shift+=: a third pane", waitUntil(5_000) { engine.tabObjects.size == 3 })
    val t3 = engine.tabObjects.firstOrNull { it !== t1 && it !== t2 }
    ck("Alt+Shift+=: the new pane connects and takes the keyboard", waitUntil(40_000) { live(t3) } && waitUntil(4_000) { focusedTerminal(engine) === t3 })
    typeKeys("echo keysplit\n")
    ck("Alt+Shift+=: typing lands in the new pane", waitUntil(4_000) { lines(t3, "keysplit") == 1 } && lines(t2, "keysplit") == 0 && lines(t1, "keysplit") == 0)
    chord(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
    ck("Alt+Left moves the keyboard back a pane", waitUntil(3_000) { focusedTerminal(engine) === t2 })
    typeKeys("echo back\n")
    ck("Alt+Left: no dropped key", waitUntil(4_000) { lines(t2, "back") == 1 })
    shot(w, File(out, "03-three-panes.png"), 300)

    // ================================================================ 4. Type into all tabs, Esc ×3
    sw { Broadcast.start(engine); t2!!.terminal!!.focus() }
    ck("Type into all tabs is on", waitUntil(3_000) { Broadcast.isOn(engine) })
    Thread.sleep(500)
    typeKeys("echo everyone\n")
    ck("Type into all tabs: every pane runs it", waitUntil(5_000) { listOf(t1, t2, t3).all { lines(it, "everyone") == 1 } })
    shot(w, File(out, "04-type-into-all.png"), 300)
    fun esc() { robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); Thread.sleep(120) }
    esc(); esc()
    Thread.sleep(1500)
    ck("Esc twice: still typing into all tabs", Broadcast.isOn(engine))
    esc(); esc(); esc()
    ck("Esc three times stops it", waitUntil(2_000) { !Broadcast.isOn(engine) })
    typeKeys("echo onlyone\n")
    ck("after stopping: only the focused pane runs it", waitUntil(4_000) { lines(t2, "onlyone") == 1 } && lines(t1, "onlyone") == 0 && lines(t3, "onlyone") == 0)

    // ================================================================ 5. paste card, dark and light; inside the window at this scale
    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = th.name.lowercase()
        sw { app.setTheme(th); t2!!.terminal!!.focus() }
        Thread.sleep(700)
        setClip("echo pa$tag\r\necho pb$tag\r\necho pc$tag\r\n")
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
        ck("[$tag] Ctrl+V of 3 lines shows the paste card", waitUntil(3_000) { app.modals.size == 1 && UiProbe.rects["paste-ok"] != null })
        Thread.sleep(500)
        ck("[$tag] paste card buttons inside the window", inside(w, "paste-ok") && inside(w, "paste-cancel"))
        shot(w, File(out, "05-paste-card-$tag.png"), 300)
        chord(KeyEvent.VK_ESCAPE)
        ck("[$tag] Esc: nothing pasted", waitUntil(2_000) { app.modals.isEmpty() } && lines(t2, "pa$tag") == 0)
        sw { t2!!.terminal!!.focus() }; Thread.sleep(300)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
        waitUntil(3_000) { UiProbe.rects["paste-ok"] != null && app.modals.size == 1 }
        Thread.sleep(400)
        clickUntil(w, "paste-ok") { app.modals.isEmpty() }
        ck("[$tag] Paste runs each line once", waitUntil(5_000) { listOf("pa", "pb", "pc").all { lines(t2, it + tag) == 1 } })
    }
    sw { app.setTheme(Theme.DARK) }

    // ================================================================ 6. Log to file
    val log = File(dir, "pane.log")
    sw { engine.startLogTo(t2!!.id, log); t2.terminal!!.focus() }
    ck("logging starts", waitUntil(3_000) { t2?.terminal?.logFile != null })
    typeKeys("echo logged\n")
    Thread.sleep(1200)
    sw { engine.stopLog(t2!!.id) }
    ck("logging stops", waitUntil(3_000) { t2?.terminal?.logFile == null })
    sw { t2!!.terminal!!.focus() }
    typeKeys("echo notlogged\n")
    Thread.sleep(800)
    val text = if (log.isFile) log.readText() else ""
    ck("log file has the output (${text.length} chars)", text.lines().any { it.trimEnd() == "logged" })
    ck("nothing after Stop logging", !text.contains("notlogged"))
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 6b. a click while the new pane is still connecting wins
    sw { app.connect(lab) }
    val c1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("click-away: first pane connects", waitUntil(40_000) { live(c1) })
    Thread.sleep(500)
    slowAuth = true
    c1?.let { menuSplit(w, it) { engine.tabObjects.size == 2 } }
    ck("click-away: a second pane, still connecting", engine.tabObjects.size == 2 && engine.tabObjects.none { it !== c1 && it.shellAttached })
    // click into the first pane's text area (left half of the split)
    content(w).let { c -> move(java.awt.Point(c.x + c.width / 3, c.y + c.height / 2)) }
    press(InputEvent.BUTTON1_DOWN_MASK)
    val c2 = engine.tabObjects.firstOrNull { it !== c1 }
    ck("click-away: the clicked pane is the active one", waitUntil(2_000) { engine.activeId == c1?.id })
    ck("click-away: the new pane connects", waitUntil(40_000) { live(c2) })
    slowAuth = false
    // 1.6.0: the new pane types its cd (same folder) right after it connects; wait until that is done and its screen
    // has stopped changing, so the keys below can't race it
    ck("click-away: the new pane has settled", waitUntil(15_000) { c2?.typing == null } && settled(c2, 600, 10_000))
    Thread.sleep(400)
    ck("click-away: the keyboard stays in the clicked pane after the new one is up (owner: ${focusedTerminal(engine)?.id})", focusedTerminal(engine) === c1 && engine.activeId == c1?.id)
    typeKeys("echo stayed\n")
    val typedHere = waitUntil(4_000) { lines(c1, "stayed") == 1 } && lines(c2, "stayed") == 0
    if (!typedHere) println("click-away screens:\n--- clicked pane\n${screenOf(c1)}\n--- new pane\n${screenOf(c2)}")
    ck("click-away: typing lands in the clicked pane", typedHere)
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 7. Settings → Keyboard: rebind, use, reset
    sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.KEYBOARD }
    Thread.sleep(1800)
    val mid = content(w).let { java.awt.Point(it.x + it.width * 2 / 3, it.y + it.height / 2) }
    reveal(w, "keys-add:DUPLICATE", mid)
    ck("Settings → Keyboard: Duplicate tab row with an add button", inside(w, "keys-add:DUPLICATE"))
    ck("the key capture card opens", clickUntil(w, "keys-add:DUPLICATE") { app.modals.any { it.tag == "keycapture" } })
    Thread.sleep(600)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_Y)
    Thread.sleep(400)
    shot(w, File(out, "06-key-capture.png"), 300)
    ck("capture card's Save inside the window", inside(w, "keys-cap-save"))
    clickUntil(w, "keys-cap-save") { app.modals.none { it.tag == "keycapture" } }
    val csy = KeyChord(KeyEvent.VK_Y, ctrl = true, shift = true)
    ck("Duplicate tab = Ctrl+Shift+Y", waitUntil(3_000) { app.modals.none { it.tag == "keycapture" } && Keymap.bindings(AppShortcut.DUPLICATE) == listOf(csy) })
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val d = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("tab for the new key connects", waitUntil(40_000) { live(d) })
    sw { d!!.terminal!!.focus() }; Thread.sleep(600)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_Y)
    ck("Ctrl+Shift+Y duplicates the tab", waitUntil(4_000) { engine.groupIds().size == 2 })
    sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.KEYBOARD }
    Thread.sleep(1500)
    reveal(w, "keys-reset:DUPLICATE", mid)
    clickUntil(w, "keys-reset:DUPLICATE") { Keymap.bindings(AppShortcut.DUPLICATE).isEmpty() }
    ck("Reset takes the key away", waitUntil(3_000) { Keymap.bindings(AppShortcut.DUPLICATE).isEmpty() })
    sw { app.nav = Nav.SESSIONS; engine.tabById(engine.activeId)?.terminal?.focus() }
    Thread.sleep(800)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_Y)
    Thread.sleep(1200)
    ck("negative control: after Reset, Ctrl+Shift+Y opens nothing", engine.groupIds().size == 2)
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 8. SSH config import (CRLF, ProxyJump)
    sw { app.nav = Nav.HOSTS; DotSshUi.openConfigImport(app) }
    ck("SSH config import card opens", waitUntil(10_000) { UiProbe.rects["ssh-config-import"] != null && app.modals.any { it.tag == "ssh-config-import" } })
    // ci-gate is the same server as the saved "gate", so the chain reuses that host
    ck("preview shows ci-db through the jump host ('${UiProbe.texts["cfg-via-ci-db"]}')", waitUntil(3_000) { UiProbe.texts["cfg-via-ci-db"] in setOf("gate", "ci-gate") })
    Thread.sleep(500)
    ck("Import button inside the window", inside(w, "ssh-config-import-go"))
    shot(w, File(out, "07-ssh-config-import.png"), 300)
    click(w, "ssh-config-import-go")
    ck("import saved ci-db with its jump host", waitUntil(4_000) {
        val all = app.stores.hosts.all()
        val db = all.firstOrNull { it.name == "ci-db" }
        val hop = (db?.route as? Route.Jump)?.via?.firstOrNull()?.let { id -> all.firstOrNull { it.id == id } }
        db != null && db.hostname == "db.internal.example" && hop?.hostname == "127.0.0.1" && hop.port == jumpPort
    })

    // ================================================================ 9. jump chain connects through the jump host
    val s0 = sessionsOpened.get()
    sw { app.connect(inner); app.nav = Nav.SESSIONS }
    val ti = engine.tabObjects.firstOrNull { it.host.id == inner.id }
    ck("jump chain connects", waitUntil(40_000) { live(ti) })
    ck("… through the jump host (2 SSH sessions: jump + target, saw ${sessionsOpened.get() - s0})", sessionsOpened.get() - s0 >= 2)
    sw { ti!!.terminal!!.focus() }; Thread.sleep(400)
    typeKeys("echo viajump\n")
    ck("jump chain: command runs on the target", waitUntil(10_000) { lines(ti, "viajump") == 1 })

    // ================================================================ 10. local forward on / off, switch visible in dark and light
    val bind = ServerSocket(0).use { it.localPort }
    val spec = ForwardSpec(id = newId(), kind = ForwardKind.LOCAL, bindPort = bind, destHost = "127.0.0.1", destPort = echoPort, label = "ci echo")
    // a saved forward, so it stays in the panel (switched off) after it stops
    app.stores.hosts.get(inner.id)?.let { h -> app.stores.hosts.save(h.copy(forwards = listOf(spec))) }
    val sid = ti!!.sessionId!!
    sw { engine.forwards.start(sid, spec) { } }
    ck("forward listens", waitUntil(5_000) { engine.forwards.list(sid).any { it.spec.id == spec.id && it.state == ForwardState.LISTENING } })
    val reply = try { Socket("127.0.0.1", bind).use { s -> s.soTimeout = 5000; s.getOutputStream().write("ping\n".toByteArray()); s.getOutputStream().flush(); s.getInputStream().bufferedReader().readLine() } } catch (e: Exception) { "error ${e.message}" }
    ck("forward carries bytes (reply '$reply')", reply == "ping")
    sw { engine.toggleForwards() }
    ck("Forwards panel shows the switch", waitUntil(4_000) { UiProbe.rects["fwd-switch:" + spec.id] != null })
    Thread.sleep(600)
    ck("forward switch inside the window", inside(w, "fwd-switch:" + spec.id))
    click(w, "fwd-switch:" + spec.id)
    ck("switch off stops the forward", waitUntil(4_000) { engine.forwards.list(sid).none { it.spec.id == spec.id && it.state == ForwardState.LISTENING } })
    // 1.21: polled, not read once (on a busy box the listener can take a moment to close after the switch)
    val closed = waitUntil(5_000) { try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", bind), 1500); false } } catch (_: Exception) { true } }
    ck("… and the port is closed", closed)
    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = th.name.lowercase()
        sw { app.setTheme(th) }
        Thread.sleep(1200)
        val c = contrastOf(w, "fwd-switch:" + spec.id)
        ck("[$tag] off switch stands out from the panel (contrast %.2f, want ≥ 3)".format(c), c >= 3.0)
        shot(w, File(out, "08-forward-off-$tag.png"), 200)
    }
    sw { app.setTheme(Theme.DARK); engine.toggleForwards(); engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 11. host colour in the editor
    sw { app.nav = Nav.HOSTS; com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, lab.id, com.lulabs.consolu.desktop.session.HostFocus.PORT) }
    ck("host editor opens", waitUntil(5_000) { UiProbe.rects["editor-save"] != null })
    Thread.sleep(800)
    val anchor = at(w, "editor-save")?.let { java.awt.Point(it.x - 200, it.y - 150) } ?: mid
    // scroll the editor until the swatches sit above its footer (Save), fully visible
    for (i in 0 until 20) {
        val r = UiProbe.rects["host-color:teal"]; val sv = UiProbe.rects["editor-save"]
        if (r != null && sv != null && r.y >= 0 && r.y + r.height < sv.y - 8) break
        move(anchor); robot.mouseWheel(if (r != null && r.y < 0) -2 else 2); Thread.sleep(350)
    }
    val sw0 = UiProbe.rects["host-color:teal"]; val sv0 = UiProbe.rects["editor-save"]
    ck("colour swatches scroll into view above Save", sw0 != null && sv0 != null && sw0.y >= 0 && sw0.y + sw0.height < sv0.y)
    click(w, "host-color:teal")
    shot(w, File(out, "09-host-colour.png"), 300)
    click(w, "editor-save")
    ck("host colour saved (teal)", waitUntil(4_000) { app.stores.hosts.get(lab.id)?.color == HostColor.TEAL })
    sw { app.modals.clear() }

    // ================================================================ 12. What's new card, both themes: every line and Got it inside the window
    for (th in listOf(Theme.LIGHT, Theme.DARK)) {
        val tag = th.name.lowercase()
        sw { app.setTheme(th); com.lulabs.consolu.desktop.ui.WhatsNew.open(app) }
        ck("[$tag] What's new opens", waitUntil(4_000) { UiProbe.rects["whats-new-ok"] != null })
        Thread.sleep(700)
        val names = com.lulabs.consolu.desktop.ui.WhatsNew.HIGHLIGHTS.map { "whats-new-item:$it" } + "whats-new-ok"
        ck("[$tag] What's new: ${names.size - 1} lines and Got it inside the window", names.all { inside(w, it) })
        shot(w, File(out, "10-whats-new-$tag.png"), 200)
        click(w, "whats-new-ok")
        ck("[$tag] Got it closes the card", waitUntil(3_000) { app.modals.isEmpty() })
    }

    sw { app.modals.clear(); app.setTheme(Theme.DARK) }

    // ================================================================ 13. a keyboard without a - key (French AZERTY): Alt+Shift+) splits down
    val azerty = com.lulabs.consolu.desktop.term.LayoutKeys.of("0000040c", mapOf(0x29 to '\u00b2', 0x0C to ')', 0x0D to '=', 0x1B to '$',
        0x28 to '\u00f9', 0x2B to '*', 0x33 to ',', 0x34 to ';', 0x35 to ':', 0x56 to '<'))
    sw { com.lulabs.consolu.desktop.term.LayoutKeys.forceForTest(azerty); app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.KEYBOARD }
    ck("AZERTY: Settings → Keyboard says which key splits down", waitUntil(4_000) { UiProbe.rects["keys-layout-note"] != null })
    Thread.sleep(800)
    reveal(w, "keys-layout-note", mid)
    ck("AZERTY: the note sits inside the window", inside(w, "keys-layout-note"))
    ck("AZERTY: Split down lists Alt+Shift+) (${Keymap.labels(AppShortcut.SPLIT_DOWN)})", Keymap.labels(AppShortcut.SPLIT_DOWN) == listOf("Alt+Shift+-", "Alt+Shift+)"))
    shot(w, File(out, "11-azerty-keys.png"), 200)
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val z1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("AZERTY: tab connects", waitUntil(40_000) { live(z1) })
    sw { z1!!.terminal!!.focus() }
    ck("AZERTY: the terminal has the keyboard", waitUntil(3_000) { focusedTerminal(engine) === z1 })
    // the ) key with Alt+Shift as Java reports it on that layout (Robot types through the runner's US layout)
    fun postKey(code: Int, mods: Int) {
        sw {
            val owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: w
            val now = System.currentTimeMillis()
            val q = java.awt.Toolkit.getDefaultToolkit().systemEventQueue
            q.postEvent(KeyEvent(owner, KeyEvent.KEY_PRESSED, now, mods, code, KeyEvent.CHAR_UNDEFINED))
            q.postEvent(KeyEvent(owner, KeyEvent.KEY_RELEASED, now + 30, mods, code, KeyEvent.CHAR_UNDEFINED))
        }
        Thread.sleep(400)
    }
    postKey(KeyEvent.VK_RIGHT_PARENTHESIS, InputEvent.ALT_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
    ck("AZERTY: Alt+Shift+) splits the pane", waitUntil(4_000) { engine.tabObjects.size == 2 })
    val z2 = engine.tabObjects.firstOrNull { it !== z1 }
    ck("AZERTY: … down (stacked), and the new pane connects", z2 != null && engine.layoutOf(z1!!.group)?.let { it is com.lulabs.consolu.desktop.session.PaneNode.Split && it.dir == com.lulabs.consolu.desktop.session.SplitDir.DOWN } == true && waitUntil(40_000) { live(z2) })
    sw { com.lulabs.consolu.desktop.term.LayoutKeys.forceForTest(com.lulabs.consolu.desktop.term.LayoutKeys.US); z2?.terminal?.focus() }
    waitUntil(3_000) { focusedTerminal(engine) === z2 }
    postKey(KeyEvent.VK_RIGHT_PARENTHESIS, InputEvent.ALT_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
    Thread.sleep(800)
    ck("negative control: on US English Alt+Shift+) splits nothing", engine.tabObjects.size == 2)
    sw { com.lulabs.consolu.desktop.term.LayoutKeys.forceForTest(null); engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 14. Reconnect all dropped tabs (tab menu)
    sw { app.connect(lab) }
    val r1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("reconnect all: first tab connects", waitUntil(40_000) { live(r1) })
    var r2: Tab? = null
    sw { r2 = engine.duplicate(r1!!.id) }
    ck("reconnect all: second tab connects", waitUntil(40_000) { live(r2) })
    val opened = shellsStarted.get()
    sw { engine.disconnect(r1!!.id); engine.disconnect(r2!!.id) }
    ck("reconnect all: both tabs dropped", waitUntil(5_000) { engine.droppedTabs().size == 2 })
    val reco = tabMenuItem(w, r2!!, com.lulabs.consolu.desktop.i18n.tr("reco.all"))
    ck("reconnect all: the tab menu offers it", reco != null)
    shot(w, File(out, "12-reconnect-all-menu.png"), 300)
    reco?.let { move(it); press(InputEvent.BUTTON1_DOWN_MASK) }
    val back = waitUntil(40_000) { live(r1) && live(r2) && shellsStarted.get() - opened >= 2 }
    ck("reconnect all: both tabs connect again (${shellsStarted.get() - opened} new shells)", back)
    ck("reconnect all: gone from the menu once nothing is dropped", sw2 { engine.droppedTabs().isEmpty() && com.lulabs.consolu.desktop.session.TabMenu.entries(engine, r2!!).none { it.first == "reco.all" } })

    // ================================================================ 15. Save output: the pane's text as a file (tab menu entry + the write)
    sw { r1!!.terminal!!.focus(); engine.activate(r1!!.id) }; Thread.sleep(500)
    typeKeys("echo saved line\n")
    ck("save output: command ran", waitUntil(4_000) { lines(r1, "saved line") == 1 })
    // wide (CJK) characters and a line longer than the pane (the terminal wraps it)
    val longLine = "L" + "0123456789".repeat(40)
    sw { r1!!.terminal!!.type("echo 中文寬字元 ok\r"); r1!!.terminal!!.type("echo $longLine\r") }
    waitUntil(4_000) { screenOf(r1).lines().count { it.startsWith("0123456789") } >= 2 && screenOf(r1).contains("中") }
    Thread.sleep(300)
    val outItem = tabMenuItem(w, r1!!, com.lulabs.consolu.desktop.i18n.tr("out.save"))
    ck("save output: the tab menu offers it", outItem != null)
    robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); Thread.sleep(300)
    val outFile = File(dir, "pane-output.txt")
    var wrote = false
    sw { wrote = engine.saveOutputTo(r1!!.id, outFile) }
    val saved = if (outFile.isFile) outFile.readText() else ""
    ck("save output: the file has the pane's lines (${saved.length} chars)", wrote && saved.lines().any { it.trimEnd() == "saved line" } && saved.contains("ready"))
    ck("save output: CJK text has no filler cells", saved.lines().any { it.trimEnd() == "中文寬字元 ok" } && !saved.contains('\uE000'))
    ck("save output: a wrapped line is saved as one line", saved.lines().any { it.trimEnd() == longLine })
    ck("save output: no empty rows at the end", saved.isNotEmpty() && !saved.trimEnd('\r', '\n').endsWith("\n") && !saved.endsWith("\n\n") && !saved.endsWith("\r\n\r\n"))
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 16. Reopen closed tab (palette) brings a split tab back
    sw { app.connect(lab) }
    val o1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("reopen: tab connects", waitUntil(40_000) { live(o1) })
    sw { engine.split(o1!!.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT) }
    ck("reopen: split into two panes", waitUntil(40_000) { engine.tabObjects.size == 2 && engine.tabObjects.all { live(it) } })
    // 1.7.0: on a slow runner the new pane may still be typing its same-folder cd: let both settle before closing
    ck("reopen: both panes settled", waitUntil(15_000) { engine.tabObjects.all { it.typing == null } } && engine.tabObjects.all { settled(it, 600, 10_000) })
    sw { engine.requestCloseTab(o1!!.id) }
    // connected: the Close card asks first; click its Close tab button
    // 1.18.0: the card can take a few seconds on a loaded machine; wait for it and for its button to stop moving
    if (waitUntil(10_000) { engine.closeAsk != null }) {
        waitUntil(5_000) { UiProbe.rects["close-confirm"] != null }; steadyRect("close-confirm")
        clickUntil(w, "close-confirm", 4_000) { engine.closeAsk == null }
    }
    ck("reopen: the tab closed", waitUntil(15_000) { engine.tabObjects.isEmpty() })
    ck("reopen: remembered (${engine.closedTabs.size})", engine.closedTabs.size == 1 && engine.closedTabs[0].tabs.size == 2)
    sw { com.lulabs.consolu.desktop.ui.openPalette(app) }
    ck("reopen: palette opens", waitUntil(3_000) { app.modals.any { it.tag == "palette" } })
    Thread.sleep(700)
    // after a tab closes the keyboard may sit on the window: click into the search field first
    click(w, "palette-field")
    UiProbe.texts.remove("palette-sel")
    typeKeys("reopen closed")
    ck("reopen: the palette lists Reopen closed tab", waitUntil(3_000) { UiProbe.rects["palette-field"] != null } && sw2 {
        com.lulabs.consolu.desktop.ui.PaletteModel.filter(com.lulabs.consolu.desktop.ui.paletteEntries(app, true) { }, "reopen closed").firstOrNull()?.id == "act:reopen_closed" })
    // 1.7.0: Enter only once the palette itself has the typed query and selects that entry (keys arrive late under load)
    // 1.19.0: the keys can land before the field has the keyboard on a busy machine: if nothing is selected after a
    // while, click the field again, select what's there and type the query once more (at most twice)
    var sel = waitUntil(8_000) { UiProbe.texts["palette-sel"] == "act:reopen_closed" }
    for (i in 1..2) {
        if (sel) break
        click(w, "palette-field"); Thread.sleep(300)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); typeKeys("reopen closed")
        sel = waitUntil(8_000) { UiProbe.texts["palette-sel"] == "act:reopen_closed" }
    }
    ck("reopen: Reopen closed tab is selected (${UiProbe.texts["palette-sel"]})", sel)
    shot(w, File(out, "13-palette-reopen.png"), 300)
    chord(KeyEvent.VK_ENTER)
    ck("reopen: the tab is back with both panes, split", waitUntil(15_000) { engine.tabObjects.size == 2 && engine.tabObjects.map { it.group }.distinct().size == 1 && engine.layoutOf(engine.tabObjects[0].group) != null })
    ck("reopen: both panes connect", waitUntil(40_000) { engine.tabObjects.size == 2 && engine.tabObjects.all { live(it) } })
    ck("reopen: nothing left to reopen", engine.closedTabs.isEmpty())
    shot(w, File(out, "14-reopened.png"), 300)
    // a pane whose shell exits isn't a tab the user closed: not remembered
    ck("reopen: reopened panes settled", waitUntil(15_000) { engine.tabObjects.all { it.typing == null } } && engine.tabObjects.all { settled(it, 600, 10_000) })
    sw { engine.tabObjects.lastOrNull()?.let { l -> l.terminal?.focus(); engine.activate(l.id) } }; Thread.sleep(400)
    typeKeys("exit\n")
    ck("reopen: a pane whose shell exited closes", waitUntil(15_000) { engine.tabObjects.size == 1 })
    ck("negative control: … and isn't offered for reopening", engine.closedTabs.isEmpty())
    sw { engine.closeTabs(engine.tabObjects.map { it.id }); app.modals.clear() }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 17. What's new: once after an upgrade, not again on the next start
    sw { app.updatePrefs { it.copy(lastSeenVersion = "1.1.0") } }
    var shown = false
    sw { shown = com.lulabs.consolu.desktop.ui.WhatsNew.atStart(app, hadData = true) }
    ck("upgrade from 1.1.0: What's new shows", shown && waitUntil(3_000) { UiProbe.rects["whats-new-ok"] != null })
    Thread.sleep(500)
    clickUntil(w, "whats-new-ok") { app.modals.isEmpty() }
    // the next start reads desktop_prefs.json again: a fresh store on the same folder
    val stored = com.lulabs.consolu.desktop.platform.DesktopPrefsStore(dir).get().lastSeenVersion
    ck("the shown version is on disk ($stored)", stored == com.lulabs.consolu.desktop.app.APP_VERSION)
    ck("next start: decided not to show it", com.lulabs.consolu.desktop.ui.WhatsNew.decide(stored, com.lulabs.consolu.desktop.app.APP_VERSION, hadData = true) == com.lulabs.consolu.desktop.ui.WhatsNew.Decision.NOTHING)
    var again = true
    sw { again = com.lulabs.consolu.desktop.ui.WhatsNew.atStart(app, hadData = true) }
    Thread.sleep(800)
    ck("next start: no card", !again && app.modals.none { it.tag == com.lulabs.consolu.desktop.ui.WhatsNew.TAG })

    // ================================================================ 18. Traditional Chinese: What's new and the paste card fit
    sw { app.setLanguage("zh_TW") }
    Thread.sleep(800)
    for (th in listOf(Theme.LIGHT, Theme.DARK)) {
        val tag = th.name.lowercase()
        sw { app.setTheme(th); com.lulabs.consolu.desktop.ui.WhatsNew.open(app) }
        ck("[zh $tag] What's new opens", waitUntil(4_000) { UiProbe.rects["whats-new-ok"] != null })
        Thread.sleep(700)
        val names = com.lulabs.consolu.desktop.ui.WhatsNew.HIGHLIGHTS.map { "whats-new-item:$it" } + "whats-new-ok"
        ck("[zh $tag] What's new: every line and 知道了 inside the window", names.all { inside(w, it) })
        val missing = com.lulabs.consolu.desktop.ui.WhatsNew.HIGHLIGHTS.flatMap { listOf("wn.$it", "wn.$it.d") }.filter { k -> com.lulabs.consolu.desktop.i18n.tr(k) == k || com.lulabs.consolu.desktop.i18n.tr(k).none { it.code > 0x2E80 } }
        ck("[zh $tag] What's new text is Chinese (missing: $missing)", missing.isEmpty())
        shot(w, File(out, "15-whats-new-zh-$tag.png"), 200)
        click(w, "whats-new-ok")
        ck("[zh $tag] 知道了 closes the card", waitUntil(3_000) { app.modals.isEmpty() })
    }
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val zt = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("[zh] tab connects", waitUntil(40_000) { live(zt) })
    sw { zt!!.terminal!!.focus() }; Thread.sleep(500)
    setClip("echo z1\r\necho z2\r\n")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("[zh] paste card shows", waitUntil(3_000) { app.modals.size == 1 && UiProbe.rects["paste-ok"] != null })
    Thread.sleep(500)
    ck("[zh] paste card buttons inside the window", inside(w, "paste-ok") && inside(w, "paste-cancel"))
    shot(w, File(out, "16-paste-card-zh.png"), 300)
    chord(KeyEvent.VK_ESCAPE)
    ck("[zh] Esc: nothing pasted", waitUntil(2_000) { app.modals.isEmpty() } && lines(zt, "z1") == 0)
    sw { app.setLanguage("en"); engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 19. OSC 52: a remote copy lands on this PC's clipboard (and can be turned off)
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val oc = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("osc52: tab connects", waitUntil(40_000) { live(oc) })
    content(w).let { c -> move(java.awt.Point(c.x + c.width * 2 / 3, c.y + c.height / 2)) }
    press(InputEvent.BUTTON1_DOWN_MASK)
    sw { oc!!.terminal!!.focus() }; Thread.sleep(500)
    setClip("before")
    typeKeys("osc52 remote-copy-one\n")
    ck("osc52: the remote copy is on the clipboard (got ${clip()})", waitUntil(5_000) { clip() == "remote-copy-one" })
    val b64one = java.util.Base64.getEncoder().encodeToString("remote-copy-one".toByteArray())
    ck("osc52: the terminal took the sequence out (${(oc?.connector as? com.lulabs.consolu.desktop.term.SshTtyConnector)?.remoteCopies})",
        (oc?.connector as? com.lulabs.consolu.desktop.term.SshTtyConnector)?.remoteCopies == 1)
    ck("osc52: the sequence never shows in the terminal", waitUntil(3_000) { lines(oc, "copied") == 1 } && !screenOf(oc).contains("]52") && !screenOf(oc).contains(b64one.drop(5)))
    shot(w, File(out, "17-osc52.png"), 300)
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(remoteClipboard = false) } }
    setClip("kept")
    sw { oc!!.terminal!!.focus() }; Thread.sleep(300)
    typeKeys("osc52 remote-copy-two\n")
    ck("osc52 off: the clipboard is left alone (got ${clip()})", waitUntil(4_000) { lines(oc, "copied") == 2 } && clip() == "kept")
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(remoteClipboard = true) } }

    // ================================================================ 20. Ctrl+V of files copied in Explorer uploads them
    val up = File(dir, "paste-up.txt").apply { writeText("pasted upload\n") }
    // on Windows the file goes on the clipboard from another process, the way Explorer puts it there (CF_HDROP)
    var native = false
    if (System.getProperty("os.name").lowercase().contains("win")) {
        try {
            val pr = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", "Set-Clipboard -Path '" + up.absolutePath.replace("'", "''") + "'")
                .redirectErrorStream(true).start()
            pr.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
            native = waitUntil(4_000) { var ok = false; sw { ok = try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.javaFileListFlavor) } catch (_: Throwable) { false } }; ok }
        } catch (_: Throwable) { }
        note("paste files: the file was put on the clipboard by another process (Explorer's format)", native)
    }
    if (!native) sw { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(FileListSelection(listOf(up)), null) }
    Thread.sleep(300)
    sw { oc!!.terminal!!.focus() }; Thread.sleep(300)
    val barsBefore = com.lulabs.consolu.desktop.platform.TaskbarProgress.barsShown
    val drawnBefore = com.lulabs.consolu.desktop.platform.TaskbarProgress.barsDrawn
    val holdsBefore = com.lulabs.consolu.desktop.platform.KeepAwake.holds
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("paste files: the Files panel opens for the upload", waitUntil(5_000) { oc?.panel?.name == "FILES" })
    val landed = File(File(dir, "sftp-root"), "paste-up.txt")
    ck("paste files: the file is uploaded", waitUntil(20_000) { landed.isFile && landed.readText() == "pasted upload\n" })
    // 1.5.0: the transfer showed on the taskbar button, and the bar went away once it was done
    // (the bar is counted on the UI thread just before Windows is asked to draw it, and a busy runner can run that a
    // moment after the small file has landed: wait for each count rather than reading it once)
    val tbp = com.lulabs.consolu.desktop.platform.TaskbarProgress
    val barUp = waitUntil(5_000) { tbp.barsShown > barsBefore }
    ck("taskbar: the upload put a progress bar up (${tbp.barsShown} vs $barsBefore)", barUp)
    if (System.getProperty("os.name").lowercase().contains("win")) {
        val drawn = waitUntil(5_000) { tbp.barsDrawn > drawnBefore }
        ck("taskbar: … and Windows was asked to draw it (${tbp.barsDrawn} vs $drawnBefore)", drawn)
    }
    ck("taskbar: … and took it down when done (${com.lulabs.consolu.desktop.platform.TaskbarProgress.last})",
        waitUntil(4_000) { com.lulabs.consolu.desktop.platform.TaskbarProgress.last.mode == com.lulabs.consolu.desktop.platform.TaskbarProgress.Mode.OFF })
    // 1.10.0: while it moved the PC was kept awake, and let go after
    val ka = com.lulabs.consolu.desktop.platform.KeepAwake
    ck("keep awake: the upload held the PC awake (${ka.holds} vs $holdsBefore)", ka.holds > holdsBefore)
    ck("keep awake: … and let go when done", waitUntil(4_000) { !ka.held })
    if (System.getProperty("os.name").lowercase().contains("win"))
        // the release call answers with the state it replaced: the system-required bit proves the hold was in place
        ck("keep awake: Windows had the hold in place (answer ${Integer.toHexString(ka.lastAnswer)})", ka.lastAnswer != 0 && ka.lastAnswer != -1 && (ka.lastAnswer and 1) != 0)
    ck("paste files: nothing typed into the shell", !screenOf(oc).contains("paste-up"))
    // 1.11.0: a finished download offers Show in folder, which opens File Explorer with that file selected
    val dl = File(dir, "dl/paste-up.txt")
    val shownRef = java.util.concurrent.atomic.AtomicReference<File?>(null)
    com.lulabs.consolu.desktop.platform.Platform.showInFolderHook = { f -> shownRef.set(f); true }
    val ses = oc!!.sftp
    var entry: com.lulabs.consolu.core.sftp.RemoteEntry? = null
    ck("show in folder: the uploaded file is listed", waitUntil(8_000) {
        sw { ses?.refreshQuiet() }; Thread.sleep(300)
        sw { entry = ses?.entries?.firstOrNull { it.name == "paste-up.txt" } }; entry != null
    })
    entry?.let { e -> sw { ses!!.download(e, dl) } }
    ck("show in folder: the download finished", waitUntil(15_000) { dl.isFile && dl.readText() == "pasted upload\n" })
    var xid = -1
    ck("show in folder: the finished download has the button", waitUntil(4_000) {
        sw { xid = ses!!.transfers.firstOrNull { it.local == dl && it.status == com.lulabs.consolu.desktop.sftp.SftpSession.Status.DONE }?.id ?: -1 }
        xid >= 0 && UiProbe.rects["xfer-show:$xid"] != null
    })
    Thread.sleep(300)
    ck("show in folder: the button is inside the window", inside(w, "xfer-show:$xid"))
    shot(w, File(out, "18b-show-in-folder.png"), 200)
    if (xid >= 0) click(w, "xfer-show:$xid")
    ck("show in folder: it opens the downloaded file (${shownRef.get()})", waitUntil(3_000) { shownRef.get()?.canonicalPath == dl.canonicalPath })
    com.lulabs.consolu.desktop.platform.Platform.showInFolderHook = null
    shot(w, File(out, "18-paste-files.png"), 500)
    // a folder asks first; Cancel uploads nothing
    val folder = File(dir, "paste-folder").apply { mkdirs(); File(this, "inner.txt").writeText("x") }
    sw { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(FileListSelection(listOf(folder)), null) }; Thread.sleep(300)
    sw { oc!!.terminal!!.focus() }; Thread.sleep(300)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("paste files: a folder asks first", waitUntil(4_000) { UiProbe.rects["upask-ok"] != null })
    Thread.sleep(500)
    ck("paste files: the ask card's buttons are inside the window", inside(w, "upask-ok") && inside(w, "upask-cancel"))
    shot(w, File(out, "19-paste-folder-ask.png"), 200)
    click(w, "upask-cancel")
    ck("paste files: Cancel closes it", waitUntil(3_000) { app.modals.isEmpty() })
    Thread.sleep(1_500)
    ck("negative control: … and nothing was uploaded", !File(File(dir, "sftp-root"), "paste-folder").exists())
    sw { engine.closeFiles(oc!!) }
    // 1.4.0: a copied file deleted since: a clear message, Files stays shut, nothing typed
    val gone = File(dir, "gone-file.txt").apply { writeText("x") }
    sw { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(FileListSelection(listOf(gone)), null) }
    gone.delete(); Thread.sleep(300)
    ck("paste gone file: Files is closed before", waitUntil(3_000) { oc?.panel?.name != "FILES" })
    sw { app.toast("") }
    sw { oc!!.terminal!!.focus() }; Thread.sleep(300)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("paste gone file: says the file isn't there (${app.snack})", waitUntil(4_000) { app.snack?.contains("gone-file.txt") == true })
    Thread.sleep(800)
    ck("paste gone file: no ask card", app.modals.isEmpty())
    ck("negative control: … and Files didn't open", oc?.panel?.name != "FILES")
    ck("paste gone file: nothing typed into the shell", !screenOf(oc).contains("gone-file"))
    shot(w, File(out, "22-paste-gone-file.png"), 200)
    setClip("")

    // 1.4.0: the show/hide choice row stays put when another choice is picked (the bold label used to widen it)
    run {
        val gk = com.lulabs.consolu.desktop.platform.GlobalHotkey
        sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.KEYBOARD }
        ck("settings: the show/hide choices show", waitUntil(5_000) { UiProbe.rects["keys-summon"] != null })
        // 1.17.0: each position is read once the row shows that choice and has stopped moving (the jump to Keyboard
        // scrolls, and a busy machine draws the new choice late); fixed pauses read it mid-way now and then
        val r0 = steadyRect("keys-summon")
        sw { app.updatePrefs { it.copy(summonKey = gk.CTRL_ALT) } }
        ck("settings: the row shows Ctrl+Alt", waitUntil(5_000) { UiProbe.texts["keys-summon-sel"] == gk.CTRL_ALT })
        val r1 = steadyRect("keys-summon")
        sw { app.updatePrefs { it.copy(summonKey = gk.OFF) } }
        ck("settings: the row shows Off", waitUntil(5_000) { UiProbe.texts["keys-summon-sel"] == gk.OFF })
        val r2 = steadyRect("keys-summon")
        ck("settings: picking Ctrl+Alt keeps the choices in place ($r0 / $r1 / $r2)", r0 != null && r0 == r1 && r1 == r2)
    }

    // ================================================================ 21. the show / hide key (Windows; checks since 1.5.0, green 4 runs in a row as NOTE lines)
    if (System.getProperty("os.name").lowercase().contains("win")) {
        val gk = com.lulabs.consolu.desktop.platform.GlobalHotkey
        val f = w as java.awt.Frame
        sw { app.updatePrefs { it.copy(summonKey = gk.CTRL_ALT) } }
        val on = waitUntil(4_000) { gk.status == com.lulabs.consolu.desktop.platform.GlobalHotkey.Status.ON }
        ck("show/hide key registers (${gk.status})", on)
        if (on) {
            sw { f.extendedState = java.awt.Frame.ICONIFIED }
            waitUntil(3_000) { f.extendedState and java.awt.Frame.ICONIFIED != 0 }
            Thread.sleep(800)
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_BACK_QUOTE)
            ck("Ctrl+Alt+` brings the minimised window back to the front", waitUntil(4_000) { f.extendedState and java.awt.Frame.ICONIFIED == 0 && f.isActive })
            Thread.sleep(800)
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_BACK_QUOTE)
            ck("pressed again, it minimises", waitUntil(4_000) { f.extendedState and java.awt.Frame.ICONIFIED != 0 })
            ck("key presses seen: ${gk.presses}", gk.presses >= 2)
        }
        sw { app.updatePrefs { it.copy(summonKey = gk.OFF) } }
        ck("show/hide key released", waitUntil(4_000) { gk.status == com.lulabs.consolu.desktop.platform.GlobalHotkey.Status.OFF })
        sw { f.extendedState = java.awt.Frame.NORMAL }; Thread.sleep(600)
        sw { com.lulabs.consolu.desktop.platform.Foreground.bring(f) }
    }
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ 22. Run on connect + same folder (1.4.0)
    val boot = app.stores.hosts.save(lab.copy(id = newId(), name = "boot", startupCommand = "echo started-by-host"))
    sw { app.connect(boot); app.nav = Nav.SESSIONS }
    val b1 = engine.tabObjects.firstOrNull { it.host.id == boot.id }
    ck("run on connect: tab connects", waitUntil(40_000) { live(b1) })
    ck("run on connect: the line ran in the new shell", waitUntil(10_000) { lines(b1, "started-by-host") == 1 })
    content(w).let { c -> move(java.awt.Point(c.x + c.width * 2 / 3, c.y + c.height / 2)) }
    press(InputEvent.BUTTON1_DOWN_MASK)
    // 1.17.0: type only once the pane really has the keyboard (under load the click's focus could land after the keys)
    ck("same folder: the pane has the keyboard", focusPane(engine, b1))
    typeKeys("cd /srv/app-1\n")
    val cwdKnown = waitUntil(10_000) { b1?.shellCwd == "/srv/app-1" }
    ck("same folder: the shell's folder is known (${b1?.shellCwd})", cwdKnown)
    // 1.5.0: the tab menu copies that folder
    setClip("")
    val dirItem = tabMenuItem(w, b1!!, com.lulabs.consolu.desktop.i18n.tr("dir.copy"))
    ck("copy folder path: the tab menu offers it", dirItem != null)
    if (dirItem != null) { move(dirItem); press(InputEvent.BUTTON1_DOWN_MASK) }
    ck("copy folder path: the folder is on the clipboard (${clip()})", waitUntil(3_000) { clip() == "/srv/app-1" })
    focusPane(engine, b1)
    // 1.6.0: the cd is silent (as in a real shell) and the new pane shows one clean prompt: the shell's own lines, then
    // straight away the prompt that ran the host's line, in /srv/app-1
    fun cwdThenStart(t: Tab?): Boolean {
        val s = screenOf(t).lines().map { it.trimEnd() }
        val r = s.indexOf("ready")
        return t?.shellCwd == "/srv/app-1" && r >= 0 && s.getOrNull(r + 1) == "$ echo started-by-host" && s.getOrNull(r + 2) == "started-by-host"
    }
    var dup: Tab? = null
    sw { dup = engine.duplicate(b1!!.id) }
    ck("same folder: the duplicate connects", waitUntil(40_000) { live(dup) })
    ck("same folder: the duplicate went to /srv/app-1, then ran the host's line", waitUntil(20_000) { cwdThenStart(dup) })
    // 1.17.0: count once the pane has stopped drawing (the prompt after the host's line can still be on its way)
    settled(dup, 600, 10_000)
    val prompts = screenOf(dup).lines().count { it.trimEnd().startsWith("$") }
    ck("same folder: one clean prompt, no empty one left from before the cd ($prompts)", prompts == 2)
    ck("same folder: the typed cd line was taken off the screen again", !screenOf(dup).contains("cd '/srv/app-1'"))
    ck("negative control: … and the shell's own lines above it are still there", screenOf(dup).contains("ready"))
    shot(w, File(out, "20-same-folder-duplicate.png"), 300)
    var sp: Tab? = null
    sw { sp = engine.split(b1!!.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT) }
    ck("same folder: the split pane connects", waitUntil(40_000) { live(sp) })
    ck("same folder: the split pane went to /srv/app-1 too", waitUntil(20_000) { cwdThenStart(sp) })
    ck("same folder: … with no cd line left in the narrower pane", !screenOf(sp).contains("cd '/srv/app-1'"))
    ck("negative control: … and the split pane's lines above it are still there", screenOf(sp).contains("ready"))
    // a reopened tab: what Reopen tabs on start saves carries the folder
    val st = com.lulabs.consolu.desktop.session.TabRestore.capture(engine, true, onlyGroup = dup!!.group)
    ck("same folder: the saved tab remembers the folder (${st.tabs.firstOrNull()?.dir})", st.tabs.firstOrNull()?.dir == "/srv/app-1")
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
    var reopened = 0
    var st2: com.lulabs.consolu.desktop.session.TabRestore.State? = null
    sw { reopened = engine.restore(st); st2 = com.lulabs.consolu.desktop.session.TabRestore.capture(engine, true) }
    ck("same folder: a reopened tab not connected yet still remembers its folder", st2?.tabs?.firstOrNull()?.dir == "/srv/app-1")
    val rt = engine.tabObjects.firstOrNull()
    ck("same folder: the reopened tab connects", reopened == 1 && waitUntil(40_000) { live(rt) })
    ck("same folder: the reopened tab went back to /srv/app-1", waitUntil(20_000) { cwdThenStart(rt) })
    ck("same folder: … and no cd line shows there either", !screenOf(rt).contains("cd '/srv/app-1'"))
    ck("negative control: … with the reopened tab's lines above it kept", screenOf(rt).contains("ready"))
    // Settings off: Duplicate opens in the home folder (negative control); Run on connect still runs
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(sameFolder = false) } }
    var d2: Tab? = null
    sw { d2 = engine.duplicate(rt!!.id) }
    ck("same folder off: the duplicate connects", waitUntil(40_000) { live(d2) })
    ck("same folder off: the host's line still runs", waitUntil(5_000) { lines(d2, "started-by-host") == 1 })
    Thread.sleep(800)
    ck("negative control: … and no folder change was typed (${d2?.shellCwd})", d2?.shellCwd == "/home/ci" && !screenOf(d2).contains("cd '/srv"))
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(sameFolder = true) } }
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
    // the editor field, English and Traditional Chinese
    for (lang in listOf("en", "zh_TW")) {
        sw { app.setLanguage(lang); app.nav = Nav.HOSTS; com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, boot.id, com.lulabs.consolu.desktop.session.HostFocus.PORT) }
        ck("[$lang] host editor opens for Run on connect", waitUntil(5_000) { UiProbe.rects["editor-save"] != null })
        Thread.sleep(700)
        val anchor = at(w, "editor-save")?.let { java.awt.Point(it.x - 200, it.y - 150) }
        for (i in 0 until 25) {
            val r = UiProbe.rects["editor-startup"]; val sv = UiProbe.rects["editor-save"]
            if (r != null && sv != null && r.y >= 0 && r.y + r.height < sv.y - 8) break
            anchor?.let { move(it); robot.mouseWheel(if (r != null && r.y < 0) -2 else 2); Thread.sleep(350) }
        }
        val r = UiProbe.rects["editor-startup"]; val sv = UiProbe.rects["editor-save"]
        ck("[$lang] Run on connect field is inside the window, above Save", r != null && sv != null && inside(w, "editor-startup") && r.y + r.height < sv.y)
        shot(w, File(out, "21-run-on-connect-$lang.png"), 300)
        click(w, "editor-save")
        Thread.sleep(800)
        sw { app.modals.clear() }
        Thread.sleep(400)
    }
    sw { app.setLanguage("en") }
    ck("run on connect: saved on the host", app.stores.hosts.get(boot.id)?.startupCommand == "echo started-by-host")

    // ================================================================ 23. Settings → Terminal → shell setup (1.5.0)
    for (lang in listOf("en", "zh_TW")) {
        // 1.23.0: places from the last visit are stale until Settings has been laid out again
        for (n in listOf("set-shell-zsh", "set-shell-bash", "set-paste-run")) UiProbe.rects.remove(n)
        sw { app.toast(""); app.setLanguage(lang); app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.TERMINAL }
        ck("[$lang] shell setup: the copy buttons show", waitUntil(5_000) { UiProbe.rects["set-shell-zsh"] != null })
        Thread.sleep(1_500)
        steadyRect("set-shell-zsh")
        val mid = content(w).let { java.awt.Point(it.x + it.width * 2 / 3, it.y + it.height / 2) }
        reveal(w, "set-shell-zsh", mid); reveal(w, "set-shell-bash", mid)
        ck("[$lang] shell setup: both buttons are inside the window", inside(w, "set-shell-bash") && inside(w, "set-shell-zsh"))
        shot(w, File(out, "23-shell-setup-$lang.png"), 300)
        for (sh in listOf("bash", "zsh")) {
            setClip(""); sw { app.toast("") }
            click(w, "set-shell-$sh")
            ck("[$lang] shell setup: Copy for $sh puts its lines on the clipboard", waitUntil(3_000) { clip() == com.lulabs.consolu.desktop.term.ShellSetup.snippet(sh) })
            ck("[$lang] shell setup: … and says where to paste them (${app.snack})", waitUntil(3_000) { app.snack?.contains(com.lulabs.consolu.desktop.term.ShellSetup.rcFile(sh)) == true })
        }
        // 1.8.0: the switch that brings back running a pasted line at once
        reveal(w, "set-paste-run", mid)
        ck("[$lang] paste setting: Run a pasted line right away is inside the window", waitUntil(3_000) { UiProbe.rects["set-paste-run"] != null } && inside(w, "set-paste-run"))
        shot(w, File(out, "23-paste-run-$lang.png"), 300)
    }
    sw { app.setLanguage("en"); app.toast("") }
    setClip("")

    // ================================================================ 24. prompts the shell marks (1.6.0)
    sw { app.connect(boot); app.nav = Nav.SESSIONS }
    val m1 = engine.tabObjects.firstOrNull { it.host.id == boot.id }
    ck("marks: tab connects", waitUntil(40_000) { live(m1) } && waitUntil(10_000) { lines(m1, "started-by-host") == 1 })
    content(w).let { c -> move(java.awt.Point(c.x + c.width * 2 / 3, c.y + c.height / 2)) }
    press(InputEvent.BUTTON1_DOWN_MASK)
    sw { m1!!.terminal!!.focus() }; Thread.sleep(400)
    typeKeys("cd /srv/app-1\n")
    ck("marks: the shell's folder is known", waitUntil(4_000) { m1?.shellCwd == "/srv/app-1" })
    // a new pane in the same folder, for a two-line prompt and for one that redraws itself shorter after Enter
    for (mode in listOf(PromptMode.TWO, PromptMode.TRANSIENT)) {
        promptMode = mode
        var d: Tab? = null
        sw { d = engine.duplicate(m1!!.id) }
        val tag = mode.name.lowercase()
        ck("quiet cd [$tag]: the duplicate connects and runs the host's line", waitUntil(40_000) { live(d) } && waitUntil(10_000) { lines(d, "started-by-host") == 1 })
        settled(d, 600, 8_000)
        val s = screenOf(d).lines().map { it.trimEnd() }
        val r = s.indexOf("ready")
        ck("quiet cd [$tag]: in /srv/app-1 (${d?.shellCwd})", d?.shellCwd == "/srv/app-1")
        ck("quiet cd [$tag]: no cd line and no prompt of the old folder left: $s", s.none { "cd '" in it || "[/home/ci]" in it })
        ck("quiet cd [$tag]: the shell's own lines above are kept", r >= 0)
        if (mode == PromptMode.TWO) {
            ck("quiet cd [two]: the first prompt follows right after, drawn once: $s", s.getOrNull(r + 1) == "" && s.getOrNull(r + 2) == "[/srv/app-1]" && s.getOrNull(r + 3) == "$ echo started-by-host" && s.count { it == "[/srv/app-1]" } == 2)
            // 1.18.0: a width change afterwards keeps the blank line the prompt starts with (it used to drop it)
            val cols0 = d?.terminal?.let { v -> sw2 { v.widget.terminalTextBuffer.width } } ?: 0
            sw { w.setSize(w.width - 240, w.height) }
            val narrowed = waitUntil(10_000) { (d?.terminal?.let { v -> sw2 { v.widget.terminalTextBuffer.width } } ?: cols0) < cols0 } && settled(d, 600, 8_000)
            val s2 = screenOf(d).lines().map { it.trimEnd() }
            val r2 = s2.indexOf("ready")
            sw { w.setSize(w.width + 240, w.height) }
            ck("quiet cd [two]: the pane got narrower ($cols0 columns before)", narrowed)
            ck("quiet cd [two]: … and the blank line before the prompt is still there: $s2", r2 >= 0 && s2.getOrNull(r2 + 1) == "" && s2.getOrNull(r2 + 2) == "[/srv/app-1]")
            waitUntil(10_000) { (d?.terminal?.let { v -> sw2 { v.widget.terminalTextBuffer.width } } ?: 0) >= cols0 }
        } else {
            ck("quiet cd [transient]: the prompt that ran the line is the short one, right after: $s", s.getOrNull(r + 1) == "> echo started-by-host" && s.getOrNull(r + 2) == "started-by-host")
        }
        shot(w, File(out, "24-quiet-cd-$tag.png"), 300)
        sw { engine.closeTabs(listOf(d!!.id)) }
        waitUntil(5_000) { engine.tabObjects.size == 1 }
    }
    promptMode = PromptMode.ONE
    markOutput = true
    sw { engine.activate(m1!!.id); m1.terminal!!.focus() }; Thread.sleep(500)
    typeKeys("\n")                                       // a fresh prompt with the marks on
    typeKeys("echo first-cmd\n"); typeKeys("rows 80\n"); typeKeys("rows 70\n")
    ck("jump: the output scrolled past the screen", waitUntil(5_000) { screenOf(m1).lines().map { it.trimEnd() }.let { l -> l.lastIndexOf("row 70").let { i -> i >= 0 && l.drop(i + 1).contains("$") } } } && settled(m1, 400, 5_000))
    fun jump(next: Boolean) { chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, if (next) KeyEvent.VK_PAGE_DOWN else KeyEvent.VK_PAGE_UP); Thread.sleep(400) }
    jump(false)
    ck("jump: Ctrl+Shift+Page Up shows the last command's prompt at the top (${topLine(m1)})", topLine(m1).first == "$ rows 70")
    jump(false)
    ck("jump: again, the one before (${topLine(m1)})", topLine(m1).first == "$ rows 80" && topLine(m1).second < 0)
    shot(w, File(out, "24-jump.png"), 300)
    jump(false)
    ck("jump: again, the first command (${topLine(m1)})", topLine(m1).first == "$ echo first-cmd")
    jump(true)
    ck("jump: Ctrl+Shift+Page Down goes forward again (${topLine(m1)})", topLine(m1).first == "$ rows 80")
    jump(true)
    ck("jump: … and on (${topLine(m1)})", topLine(m1).first == "$ rows 70")
    jump(true)
    ck("jump: past the newest prompt it is back at the bottom (${topLine(m1)})", topLine(m1).second == 0)
    // 1.7.0: the scrollbar shows a tick per command, red for the one that failed (nothing forces a repaint here)
    sw { m1!!.terminal!!.focus() }; Thread.sleep(300)
    val beforeFalse = sw2 { m1!!.terminal!!.tickRepaintsForTest }
    typeKeys("false\n"); typeKeys("rows 40\n")
    ck("scroll marks: commands ran", waitUntil(5_000) { lines(m1, "row 40") >= 1 } && settled(m1, 400, 5_000))
    var ticks: List<Pair<java.awt.Point, Boolean>> = emptyList()
    var wantTicks = -1
    fun readTicks(t: Tab?) = sw { ticks = t!!.terminal!!.scrollTicksForTest(); wantTicks = t.terminal!!.promptRowsForTest() }
    val gotTicks = waitUntil(3_000) { readTicks(m1); wantTicks >= 5 && ticks.size == wantTicks }
    ck("scroll marks: one tick per prompt in the buffer (${ticks.size} ticks, $wantTicks prompts)", gotTicks)
    ck("scroll marks: exactly one red tick, for false (${ticks.count { it.second }})", ticks.count { it.second } == 1)
    val red = ticks.firstOrNull { it.second }?.first
    val px = red?.let { robot.getPixelColor(it.x, it.y) }
    ck("scroll marks: the red tick is on the screen ($px)", px != null && px.red > 170 && px.red - px.green > 60 && px.red - px.blue > 60)
    val grey = ticks.firstOrNull { !it.second }?.first
    val gpx = grey?.let { robot.getPixelColor(it.x, it.y) }
    ck("negative control: a passing command's tick isn't red ($gpx)", gpx != null && gpx.red - gpx.green < 40)
    shot(w, File(out, "25-scroll-marks.png"), 300)
    // 1.8.0: an idle pane asks for no scrollbar repaints (and the counter does move when there is something new)
    fun repaints(t: Tab?): Int = sw2 { t!!.terminal!!.tickRepaintsForTest }
    // 1.10.0: the timer repaints only when the marks are out of date; on a busy machine the scrollbar's own repaint (the
    // output moved it) can paint the new marks first, and the timer then rightly has nothing to do. The marks being on
    // the scrollbar is checked above; the timer's own repaint is checked on the way back from full screen below.
    note("repaints: the timer repainted the scrollbar for the new commands (${repaints(m1) - beforeFalse}; the marks are painted either way, checked above)", repaints(m1) > beforeFalse)
    Thread.sleep(600)
    val idle0 = repaints(m1); Thread.sleep(1_500); val idle1 = repaints(m1)
    ck("idle: no scrollbar repaints while nothing happens (${idle1 - idle0} in 1.5 s)", idle1 - idle0 == 0)
    // 1.8.0: hovering the red tick names the command and its exit code
    val tip = red?.let { p -> sw2 { m1!!.terminal!!.tickTipForTest(p) } }
    ck("tick hover: names the failed command and its exit code ($tip)", tip == com.lulabs.consolu.desktop.i18n.tr("mark.tip.failed", "$ false", 1))
    // 1.8.0: a click on the red tick scrolls to that command (from the top of the scrollback, so the thumb is far away)
    jump(false); jump(false); jump(false); jump(false)
    if (red != null) { move(red); press(InputEvent.BUTTON1_DOWN_MASK) }
    // (when its prompt is on the last screen the pane goes to the bottom instead; either way it is the top line or below)
    ck("tick click: the failed command's prompt is in view (${topLine(m1)})", waitUntil(2_000) { topLine(m1).first == "$ false" || (topLine(m1).second == 0 && lines(m1, "$ false") == 1) })
    // a tick deep in the scrollback: the click scrolls up to it, and Ctrl+Shift+Page Down carries on from there
    val deep = ticks.map { it.first }.firstOrNull { p -> sw2 { m1!!.terminal!!.tickTipForTest(p) } == "$ echo first-cmd" }
    ck("tick hover: a passing command's mark names it without an exit code ($deep)", deep != null)
    if (deep != null) { move(deep); press(InputEvent.BUTTON1_DOWN_MASK) }
    ck("tick click: a command far up the scrollback scrolls to the top line (${topLine(m1)})", waitUntil(2_000) { topLine(m1).first == "$ echo first-cmd" && topLine(m1).second < 0 })
    jump(true)
    ck("tick click: Ctrl+Shift+Page Down carries on from there (${topLine(m1)})", waitUntil(2_000) { topLine(m1).first == "$ rows 80" })
    for (i in 1..6) if (topLine(m1).second != 0) jump(true)
    ck("tick click: back at the bottom", topLine(m1).second == 0)
    // 1.11.0: a command that ran a second or more: hovering its mark says how long it took
    sw { m1!!.terminal!!.focus() }; Thread.sleep(300)
    typeKeys("sleep 2500\n")
    ck("took: the slow command ran", waitUntil(8_000) { lines(m1, "slept") >= 1 } && settled(m1, 400, 5_000))
    // (timed where the terminal reads the marks, so a busy runner can stretch it: any 1–15 s reading passes)
    val tookWant = (1L..15L).map { s -> com.lulabs.consolu.desktop.i18n.tr("mark.tip.took", "$ sleep 2500", com.lulabs.consolu.desktop.i18n.tr("took.s", s)) }
    var slowTip: String? = null
    val gotSlow = waitUntil(3_000) {
        readTicks(m1)
        slowTip = ticks.map { it.first }.firstNotNullOfOrNull { p -> sw2 { m1!!.terminal!!.tickTipForTest(p) }?.takeIf { it.startsWith("$ sleep 2500") } }
        slowTip in tookWant
    }
    ck("took: hovering the slow command's mark says how long it ran ($slowTip)", gotSlow)
    val quickTip = ticks.map { it.first }.firstNotNullOfOrNull { p -> sw2 { m1!!.terminal!!.tickTipForTest(p) }?.takeIf { it.startsWith("$ rows 40") } }
    ck("negative control: a quick command's mark has no time on it ($quickTip)", quickTip == "$ rows 40")
    // 1.8.0: a full-screen program: one repaint on the switch, then none; the ticks come back after it
    sw { m1!!.terminal!!.focus() }; Thread.sleep(300)
    val beforeFs = repaints(m1)
    typeKeys("fullscreen\n")
    ck("full screen: the program has the screen", waitUntil(4_000) { sw2 { m1!!.terminal!!.fullScreenForTest() } } && waitUntil(3_000) { screenOf(m1).contains("full screen app") })
    Thread.sleep(800)
    val fs0 = repaints(m1); Thread.sleep(1_500); val fs1 = repaints(m1)
    ck("full screen: the switch repainted the scrollbar (${fs0 - beforeFs})", fs0 > beforeFs)
    ck("full screen: no scrollbar repaints while it shows (${fs1 - fs0} in 1.5 s)", fs1 - fs0 == 0)
    typeKeys("leave\n")
    ck("full screen: back at the shell, every tick is back", waitUntil(4_000) { !sw2 { m1!!.terminal!!.fullScreenForTest() } } && waitUntil(4_000) { readTicks(m1); ticks.size == wantTicks && ticks.count { it.second } == 1 })
    ck("full screen: … repainted on the way back (${repaints(m1) - fs1})", repaints(m1) > fs1)
    // … also with a full scrollback, where the scroll range stops changing and old lines drop off the top
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(scrollback = 500) } }
    var fb: Tab? = null
    sw { fb = engine.duplicate(m1!!.id) }
    ck("full scrollback: a new tab connects", waitUntil(40_000) { live(fb) } && settled(fb, 600, 10_000))
    sw { fb!!.terminal!!.focus() }; Thread.sleep(300)
    typeKeys("rows 700\n")
    ck("full scrollback: the scrollback is full", waitUntil(8_000) { lines(fb, "row 700") >= 1 } && settled(fb, 400, 5_000))
    ck("full scrollback: … capped at 500 lines (${sw2 { fb!!.terminal!!.historyLinesForTest() }})", sw2 { fb!!.terminal!!.historyLinesForTest() } == 500)
    // 1.8.0: after all that output was painted, the pane goes quiet again (a busy paint used to leave it repainting)
    Thread.sleep(600)
    val busy0 = sw2 { fb!!.terminal!!.tickRepaintsForTest }; Thread.sleep(1_500); val busy1 = sw2 { fb!!.terminal!!.tickRepaintsForTest }
    ck("idle after a busy paint: no scrollbar repaints (${busy1 - busy0} in 1.5 s)", busy1 - busy0 == 0)
    typeKeys("echo filler\n"); waitUntil(3_000) { lines(fb, "filler") >= 1 }; settled(fb, 400, 3_000)
    typeKeys("false\n")
    ck("full scrollback: the failed command gets a red tick without anything else moving", waitUntil(3_000) { readTicks(fb); ticks.count { it.second } == 1 && ticks.size == wantTicks })
    val y0 = ticks.firstOrNull { it.second }?.first?.y ?: -1
    typeKeys("rows 60\n")
    val moved = waitUntil(4_000) { lines(fb, "row 60") >= 1 } && waitUntil(3_000) { readTicks(fb); (ticks.firstOrNull { it.second }?.first?.y ?: Int.MAX_VALUE) < y0 - 3 && ticks.size == wantTicks }
    ck("full scrollback: … and it moves up as lines drop off the top ($y0 → ${ticks.firstOrNull { it.second }?.first?.y})", moved)
    ck("full scrollback: still capped at 500 lines (${sw2 { fb!!.terminal!!.historyLinesForTest() }})", sw2 { fb!!.terminal!!.historyLinesForTest() } == 500)
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(scrollback = 10_000) }; engine.closeTabs(listOf(fb!!.id)) }
    waitUntil(5_000) { engine.tabObjects.none { it.id == fb!!.id } }
    sw { engine.activate(m1!!.id) }; Thread.sleep(400)
    sw { m1!!.terminal!!.focus() }
    ck("full scrollback: back on the first tab, with the keyboard", waitUntil(4_000) { focusedTerminal(engine) === m1 } && settled(m1, 600, 5_000))
    // 1.7.0: one line copied with its line break waits for Enter
    setClip("echo pasted-once\n")
    sw { m1!!.terminal!!.focus() }; Thread.sleep(300)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("one-line paste: no paste card", !waitUntil(1_500) { app.modals.isNotEmpty() })
    ck("one-line paste: typed, not run yet", waitUntil(3_000) { screenOf(m1).lines().any { it.trimEnd() == "$ echo pasted-once" } } && lines(m1, "pasted-once") == 0)
    typeKeys("\n")
    ck("one-line paste: Enter runs it once", waitUntil(3_000) { lines(m1, "pasted-once") == 1 })
    setClip("echo two-a\necho two-b\n")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("negative control: two lines still ask first", waitUntil(3_000) { app.modals.size == 1 && UiProbe.rects["paste-ok"] != null })
    chord(KeyEvent.VK_ESCAPE); waitUntil(2_000) { app.modals.isEmpty() }
    // 1.8.0: Settings → Terminal → Run a pasted line right away brings back the old way
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(pasteRunsLine = true) } }
    setClip("echo pasted-runs\n")
    // 1.18.0: waits for the setting and the keyboard instead of a fixed pause (a busy machine outran the 300 ms)
    waitUntil(5_000) { com.lulabs.consolu.desktop.term.TerminalPrefs.get().values.pasteRunsLine }
    sw { m1!!.terminal!!.focus() }
    ck("paste setting on: the terminal has the keyboard", waitUntil(8_000) { focusedTerminal(engine) === m1 })
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("paste setting on: the line runs at once, no Enter", waitUntil(10_000) { lines(m1, "pasted-runs") == 1 } && app.modals.isEmpty())
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(pasteRunsLine = false) } }
    // Copy last output: a multi-line output, from the tab menu
    sw { m1!!.terminal!!.focus() }
    ck("copy last output: the terminal has the keyboard", waitUntil(8_000) { focusedTerminal(engine) === m1 })
    typeKeys("rows 3\n")
    // the output is done once the next prompt is back and the screen has stopped changing
    ck("copy last output: the command ran", waitUntil(10_000) { lines(m1, "row 3") >= 1 } && settled(m1, 600, 10_000))
    setClip(""); sw { app.toast("") }
    val cpy = tabMenuItem(w, m1!!, com.lulabs.consolu.desktop.i18n.tr("out.copy_last"))
    ck("copy last output: the tab menu offers it", cpy != null)
    if (cpy != null) { move(cpy); press(InputEvent.BUTTON1_DOWN_MASK) }
    ck("copy last output: the output is on the clipboard (${clip()})", waitUntil(10_000) { clip() == "row 1\nrow 2\nrow 3" })
    ck("copy last output: … and it says so (${app.snack})", waitUntil(5_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("out.copied") })
    sw { app.setLanguage("zh_TW") }; Thread.sleep(600)
    val zh = com.lulabs.consolu.desktop.i18n.tr("out.copy_last")
    ck("[zh_TW] copy last output: the tab menu item is in Chinese ($zh)", zh.any { it.code > 0x2E80 } && tabMenuItem(w, m1, zh) != null)
    robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); Thread.sleep(300)
    ck("[zh_TW] jump keys are named in Chinese", listOf("mark.keys.prev", "mark.keys.next").all { k -> com.lulabs.consolu.desktop.i18n.tr(k).any { it.code > 0x2E80 } })
    sw { app.setLanguage("en"); app.toast("") }
    markOutput = false
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
    enterReconnectCheck(app, engine, lab, w, out)
    goToFolderCheck(app, engine, lab, w, out, dir)
    pathLinksCheck(app, engine, lab, w, out, dir)
    closedTabsFreedCheck(app, engine, lab)
    panesAndForwardsCheck(app, engine, lab, w, out, echoPort)
    batch113Check(app, engine, lab, w, out, echoPort)
    batch114Check(app, engine, lab, w, out, echoPort, dir)
    batch116Check(app, engine, lab, w, out, dir)
    batch117Check(app, engine, lab, w, out)
    batch118Check(app, engine, lab, w, out)
    batch119Check(app, engine, lab, w, out, echoPort)
    batch120Check(app, engine, lab, w, out)
    batch121Check(app, engine, lab, w, out, echoPort)
    batch122Check(app, engine, lab, w, out)
    setClip("")
}

/**
 * 1.12.0: split panes as you use them every day (Alt+Arrow on a zoomed tab, the zoom shown on the tab, a double-click on a
 * divider, Move pane to new tab from the tab menu) and the Port forwards button's badge and hint.
 */
private fun panesAndForwardsCheck(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, echoPort: Int) {
    val tr = { k: String -> com.lulabs.consolu.desktop.i18n.tr(k) }
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val p1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("panes: tab connects", waitUntil(40_000) { live(p1) })
    var p2: Tab? = null; var p3: Tab? = null
    sw { p2 = engine.split(p1!!.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT) }
    ck("panes: split right connects", waitUntil(40_000) { live(p2) })
    sw { p3 = engine.split(p2!!.id, com.lulabs.consolu.desktop.session.SplitDir.DOWN) }
    ck("panes: split down connects", waitUntil(40_000) { live(p3) })
    ck("panes: all three settled", waitUntil(15_000) { engine.tabObjects.all { it.typing == null } } && engine.tabObjects.all { settled(it, 600, 10_000) })
    val g = p1!!.group
    // zoom, then Alt+Right: the zoom moves to the pane on the right (it used to do nothing)
    sw { engine.activate(p1.id); engine.toggleZoom() }
    ck("zoom: pane 1 fills the tab", waitUntil(3_000) { engine.zoomedPane(g) == p1.id })
    ck("zoom: the tab shows it's zoomed", waitUntil(3_000) { UiProbe.rects["tab-zoomed:$g"] != null } && inside(w, "tab-zoomed:$g"))
    shot(w, File(out, "50-zoomed-tab.png"), 300)
    sw { p1.terminal!!.focus() }
    ck("zoom: the zoomed pane has the keyboard", waitUntil(4_000) { focusedTerminal(engine) === p1 })
    Thread.sleep(700)
    val t0 = System.currentTimeMillis()
    chord(KeyEvent.VK_ALT, KeyEvent.VK_RIGHT)
    val moved = waitUntil(6_000) { engine.zoomedPane(g) == p2!!.id && engine.activeId == p2!!.id }
    ck("zoom: Alt+Right moves the zoom to the right pane (zoomed ${engine.zoomedPane(g)}, focused ${engine.activeId}, ${System.currentTimeMillis() - t0} ms)",
        moved && waitUntil(1) { engine.zoomedPane(g) == p2!!.id && engine.activeId == p2!!.id })
    ck("zoom: … and that pane has the keyboard", waitUntil(4_000) { focusedTerminal(engine) === p2 })
    chord(KeyEvent.VK_ALT, KeyEvent.VK_DOWN)
    ck("zoom: Alt+Down moves it to the pane below", waitUntil(3_000) { engine.zoomedPane(g) == p3!!.id && engine.activeId == p3!!.id })
    // back the way it came, then forward again: Alt+Right returns to the lower pane it left, not the top one
    chord(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
    ck("zoom: Alt+Left goes back to the left pane", waitUntil(3_000) { engine.zoomedPane(g) == p1.id })
    chord(KeyEvent.VK_ALT, KeyEvent.VK_RIGHT)
    ck("zoom: Alt+Right returns to the pane it came from (the lower one)", waitUntil(3_000) { engine.zoomedPane(g) == p3!!.id && engine.activeId == p3!!.id })
    chord(KeyEvent.VK_ALT, KeyEvent.VK_DOWN)
    ck("negative control: Alt+Down at the bottom edge leaves it where it is", !waitUntil(800) { engine.zoomedPane(g) != p3!!.id } && engine.activeId == p3!!.id)
    sw { engine.toggleZoom() }
    ck("zoom: restored, the tab's mark is the plain split mark again", waitUntil(3_000) { engine.zoomedPane(g) == null && UiProbe.rects["tab-unzoomed:$g"] != null })
    // a double-click on a divider evens out its split; a single click doesn't
    // 1.18.0: every step waits for what it needs (the divider drawn where the ratio puts it, the window having received
    // the clicks, the double-click time having passed) instead of fixed pauses, which a loaded machine outran now and then
    fun rootRatio(): Float = sw2 { engine.layoutOf(g)?.let { com.lulabs.consolu.desktop.session.Panes.at(it, emptyList())?.ratio } ?: -1f }
    sw { engine.setPaneRatio(g, emptyList(), 0.3f) }
    val divName = "pane-div:$g:"
    ck("divider: the split is at 0.3", waitUntil(5_000) { kotlin.math.abs(rootRatio() - 0.3f) < 0.01f })
    ck("divider: the root divider is on screen", waitUntil(5_000) { UiProbe.rects[divName] != null } && steadyRect(divName) != null && inside(w, divName))
    val r0 = mouseUps.get()
    val dp = at(w, divName)!!
    move(dp); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    ck("divider: the window got the click", waitUntil(5_000) { mouseUps.get() > r0 })
    pastDoubleClick()
    ck("negative control: one click on the divider leaves the split at 0.3 (${rootRatio()})", kotlin.math.abs(rootRatio() - 0.3f) < 0.01f)
    val dp2 = at(w, divName)!!
    move(dp2)
    val r1 = mouseUps.get()
    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(60)
    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    ck("divider: a double-click evens it out (${rootRatio()})", waitUntil(6_000) { kotlin.math.abs(rootRatio() - 0.5f) < 0.01f })
    ck("divider: … and a terminal has the keyboard again", waitUntil(6_000) { focusedTerminal(engine) != null })
    // a click, then straight away a drag (within the double-click time): the drag wins, no snap back to even
    waitUntil(5_000) { mouseUps.get() >= r1 + 2 }
    pastDoubleClick()
    ck("divider: drawn at the middle before the drag", steadyRect(divName) != null)
    val dp3 = at(w, divName)!!
    val r2 = mouseUps.get()
    move(dp3); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(60)
    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
    for (k in 1..12) { robot.mouseMove(dp3.x - k * 12, dp3.y); Thread.sleep(15) }
    robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    ck("divider: the window got the click and the drag", waitUntil(5_000) { mouseUps.get() >= r2 + 2 })
    ck("negative control: click-then-drag moves the divider (${rootRatio()})", waitUntil(5_000) { rootRatio() < 0.47f })
    pastDoubleClick()
    ck("negative control: … and it doesn't snap back to even (${rootRatio()})", rootRatio() < 0.47f)
    // Move pane to new tab, from the tab menu: same session, its own tab right after
    sw { engine.activate(p3!!.id) }
    ck("move pane: the lower pane is the active one", waitUntil(5_000) { engine.activeId == p3!!.id && UiProbe.rects["tab:" + p3!!.id] != null } && steadyRect("tab:" + p3!!.id) != null)
    val sid3 = p3!!.sessionId; val shells = shellsStarted.get()
    val item = tabMenuItem(w, p3!!, tr("pane.to_tab"))
    ck("move pane: the tab menu offers Move pane to new tab", item != null)
    if (item != null) { move(item); press(InputEvent.BUTTON1_DOWN_MASK) }
    ck("move pane: the pane is a tab of its own", waitUntil(8_000) { engine.groupIds().size == 2 && p3!!.group != g })
    ck("move pane: … right after the tab it came from", engine.groupIds() == listOf(g, p3!!.group))
    ck("move pane: the old tab keeps its two panes, still split", sw2 { engine.layoutOf(g)?.let { com.lulabs.consolu.desktop.session.Panes.leaves(it) } } == listOf(p1.id, p2!!.id))
    ck("move pane: same session, nothing reconnected", p3!!.sessionId == sid3 && live(p3) && shellsStarted.get() == shells)
    ck("move pane: the moved pane is focused and has the keyboard", waitUntil(5_000) { engine.activeId == p3!!.id } && waitUntil(8_000) { focusedTerminal(engine) === p3 })
    typeKeys("echo moved-ok\n")
    ck("move pane: it still runs commands", waitUntil(10_000) { lines(p3, "moved-ok") == 1 })
    ck("move pane: the new tab has its own title (${p3!!.title})", p3!!.title != p1.title)
    ck("move pane: its tab has no split mark", !sw2 { engine.isSplit(p3!!) } && waitUntil(5_000) { UiProbe.rects["tab-unzoomed:" + p3!!.group] == null && UiProbe.rects["tab-zoomed:" + p3!!.group] == null })
    ck("negative control: … while the old tab still has its mark", waitUntil(5_000) { UiProbe.rects["tab-unzoomed:$g"] != null })
    val st = com.lulabs.consolu.desktop.session.TabRestore.capture(engine, true)
    ck("move pane: Reopen tabs on start sees two tabs (${st.tabs.map { it.joinPrev }})", st.tabs.size == 3 && st.tabs.count { !it.joinPrev } == 2)
    sw { engine.activate(p2!!.id) }
    ck("negative control: a tab that isn't split has no Move pane entry", sw2 { com.lulabs.consolu.desktop.session.TabMenu.entries(engine, p3!!).none { it.first == "pane.to_tab" } } &&
        sw2 { com.lulabs.consolu.desktop.session.TabMenu.entries(engine, p2!!).any { it.first == "pane.to_tab" } })
    shot(w, File(out, "51-pane-moved.png"), 300)
    // Port forwards at a glance: no badge, then "1" while a forward listens, "!" once one fails, the ports in the hint
    sw { engine.activate(p1.id) }
    ck("forwards glance: the button has no badge with nothing on", waitUntil(3_000) { UiProbe.rects["fwd-button"] != null && UiProbe.texts["fwd-button-badge"] == "" })
    val sid1 = p1.sessionId!!
    val bind = ServerSocket(0).use { it.localPort }
    val ok = ForwardSpec(id = newId(), kind = ForwardKind.LOCAL, bindPort = bind, destHost = "127.0.0.1", destPort = echoPort, label = "glance")
    sw { engine.forwards.start(sid1, ok) { } }
    ck("forwards glance: the badge says 1 while it listens", waitUntil(5_000) { UiProbe.texts["fwd-button-badge"] == "1" } && inside(w, "fwd-button-badge"))
    ck("forwards glance: the hint names the port (${UiProbe.texts["fwd-button-hint"]})", UiProbe.texts["fwd-button-hint"]?.contains(":$bind listening") == true)
    // from the other pane of the split tab: the tab's forwards are the same
    UiProbe.texts.remove("fwd-button-badge")
    sw { engine.activate(p2!!.id) }
    ck("forwards glance: the other pane of the tab shows it too", waitUntil(3_000) { UiProbe.texts["fwd-button-badge"] == "1" })
    val busy = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
    val savedFwds = engine.stores.hosts.get(lab.id)?.forwards.orEmpty()
    try {
        // saved on the host, as one added in the panel is (the panel, like the button, lists a failed forward only then)
        val bad = ForwardSpec(id = newId(), kind = ForwardKind.LOCAL, bindPort = busy.localPort, destHost = "127.0.0.1", destPort = echoPort, label = "busy")
        sw { engine.saveHostChange(p2!!) { cur -> cur.copy(forwards = cur.forwards + bad) } }   // as the panel's Save does
        var badSt: ForwardStatus? = null
        sw { engine.forwards.start(p2!!.sessionId!!, bad) { badSt = it } }
        val bang = waitUntil(5_000) { UiProbe.texts["fwd-button-badge"] == "!" }
        if (!bang) note("diag fwd: done=$badSt list=${engine.forwards.list(p2!!.sessionId!!)} host=${engine.stores.hosts.get(lab.id)?.forwards?.size}", false)
        ck("forwards glance: a forward that can't open its port turns the badge to !", bang)
        ck("forwards glance: … and the hint names it (${UiProbe.texts["fwd-button-hint"]})", UiProbe.texts["fwd-button-hint"]?.contains(":${busy.localPort} failed") == true)
        shot(w, File(out, "52-forwards-badge.png"), 300)
        sw { app.setLanguage("zh_TW") }
        ck("[zh_TW] forwards glance: the hint names both ports in Chinese (${UiProbe.texts["fwd-button-hint"]})", waitUntil(3_000) {
            UiProbe.texts["fwd-button-hint"]?.let { h -> h.contains(":$bind 監聽中") && h.contains(":${busy.localPort} 失敗") } == true })
        ck("[zh_TW] the zoom mark, Move pane and the divider keys are named in Chinese", listOf("pane.to_tab", "pane.count_zoomed", "pane.zoomed_hint", "pane.keys.resize_left").all { k -> tr(k).any { it.code > 0x2E80 } })
        sw { engine.activate(p1.id); engine.toggleZoom() }
        ck("[zh_TW] the zoom mark fits inside the tab", waitUntil(3_000) { UiProbe.rects["tab-zoomed:$g"] != null } && inside(w, "tab-zoomed:$g") &&
            UiProbe.rects["tab-zoomed:$g"]!!.let { z -> UiProbe.rects["tab:" + p1.id]?.let { c -> z.x + z.width <= c.x + c.width } == true })
        shot(w, File(out, "53-zh-zoom-forwards.png"), 300)
        sw { engine.toggleZoom(); app.setLanguage("en") }
    } finally {
        busy.close()
        sw { engine.saveHostChange(p1) { cur -> cur.copy(forwards = savedFwds) } }
    }
    // removing the failed forward (the panel only saves the host; nothing stops) clears the ! at once
    ck("forwards glance: with the failed forward removed the badge is back to 1", waitUntil(3_000) { UiProbe.texts["fwd-button-badge"] == "1" })
    sw { engine.forwards.stop(sid1, ok.id) }
    ck("forwards glance: with the forward stopped the badge goes", waitUntil(5_000) { UiProbe.texts["fwd-button-badge"] == "" })
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
}

/**
 * 1.13.0: a split pane shares its host's start-on-connect forward (one listener, handed over when the first pane
 * closes), a second tab says the forward is on elsewhere, a one-off forward that failed is listed until dismissed,
 * word-by-word host search over 60 hosts, and Copy SSH command from a host's menu.
 */
private fun batch113Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, echoPort: Int) {
    val tr = { k: String -> com.lulabs.consolu.desktop.i18n.tr(k) }
    val saved = engine.stores.hosts.get(lab.id)!!
    val bind = ServerSocket(0).use { it.localPort }
    val auto = ForwardSpec(id = newId(), kind = ForwardKind.LOCAL, bindPort = bind, destHost = "127.0.0.1", destPort = echoPort, label = "shared", autoStart = true)
    sw { engine.stores.hosts.save(saved.copy(forwards = listOf(auto))) }
    fun echoes(): Boolean = try {
        Socket("127.0.0.1", bind).use { s -> s.soTimeout = 3_000; s.getOutputStream().write("ping\n".toByteArray()); s.getOutputStream().flush()
            val b = ByteArray(5); var n = 0; while (n < 5) { val r = s.getInputStream().read(b, n, 5 - n); if (r < 0) break; n += r }; String(b) == "ping\n" }
    } catch (_: Exception) { false }
    try {
        sw { app.connect(engine.stores.hosts.get(lab.id)!!); app.nav = Nav.SESSIONS }
        val p1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
        ck("fwd share: tab connects", waitUntil(40_000) { live(p1) })
        ck("fwd share: its start-on-connect forward listens", waitUntil(8_000) { engine.forwards.list(p1!!.sessionId!!).any { it.spec.id == auto.id && it.state == ForwardState.LISTENING } })
        var p2: Tab? = null
        sw { p2 = engine.split(p1!!.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT) }
        ck("fwd share: split pane connects", waitUntil(60_000) { live(p2) })
        Thread.sleep(1_500) // give a wrong second bind time to fail
        val st2 = engine.forwards.list(p2!!.sessionId!!).firstOrNull { it.spec.id == auto.id }
        ck("fwd share: the split pane didn't try to bind it again (${st2?.state} ${st2?.errorCode})", st2 != null && st2.state == ForwardState.STOPPED)
        ck("fwd share: the split pane knows the first pane holds it", engine.forwards.holder(p2!!.sessionId!!, auto.id) == p1!!.sessionId)
        // 1.20.0 (1.19 review N3, N2): a localhost link in the split pane opens through the forward the first pane holds,
        // not a second one, and says it opens here on another port than the server's
        run {
            val opened = java.util.concurrent.atomic.AtomicReference<String?>(null)
            com.lulabs.consolu.desktop.platform.Platform.openBrowserHook = { u -> opened.set(u); true }
            try {
                val before = engine.forwards.list(p2!!.sessionId!!).size
                sw { app.toast(""); engine.openWebLink(p2!!, "http://localhost:$echoPort/x?y=1") }
                ck("fwd share: a localhost link in the split pane opens through the first pane's forward (${opened.get()})",
                    waitUntil(10_000) { opened.get() == "http://127.0.0.1:$bind/x?y=1" })
                ck("fwd share: … without a second forward", engine.forwards.list(p2!!.sessionId!!).size == before)
                ck("fwd share: … and says it opens on port $bind here (${app.snack})",
                    waitUntil(3_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("weblink.reused", echoPort, bind) })
            } finally { com.lulabs.consolu.desktop.platform.Platform.openBrowserHook = null }
        }
        ck("fwd share: the badge says 1, no ! (${UiProbe.texts["fwd-button-badge"]})", waitUntil(4_000) { UiProbe.texts["fwd-button-badge"] == "1" })
        ck("fwd share: the port answers", echoes())
        UiProbe.texts.remove("fwd-rows")
        clickUntil(w, "fwd-button") { UiProbe.texts["fwd-rows"] != null }
        ck("fwd share: the panel lists the forward once (${UiProbe.texts["fwd-rows"]})", waitUntil(3_000) { UiProbe.texts["fwd-rows"] == "${auto.id}=LISTENING" })
        shot(w, File(out, "54-shared-forward.png"), 300)
        // a second tab of the same host (not a split): its row says the forward is on in the other tab
        var d: Tab? = null
        sw { d = engine.duplicate(p2!!.id) }
        ck("fwd share: a second tab of the host connects", waitUntil(40_000) { live(d) })
        Thread.sleep(800)
        UiProbe.texts.remove("fwd-extra:" + auto.id)
        sw { engine.activate(d!!.id) }
        if (!waitUntil(2_000) { UiProbe.texts["fwd-extra:" + auto.id] != null }) clickUntil(w, "fwd-button") { UiProbe.texts["fwd-extra:" + auto.id] != null }
        ck("fwd share: the second tab knows the first tab holds it", engine.forwards.holder(d!!.sessionId!!, auto.id) == p1!!.sessionId)
        ck("fwd share: the second tab says it's on in another tab (${UiProbe.texts["fwd-extra:" + auto.id]})",
            waitUntil(4_000) { UiProbe.texts["fwd-extra:" + auto.id]?.startsWith(tr("fwd.state.elsewhere")) == true })
        ck("fwd share: … and its switch is off and can't be flipped into a port clash", UiProbe.texts["fwd-switch-enabled:" + auto.id] == "false")
        sw { engine.closeTabs(listOf(d!!.id)) }
        waitUntil(5_000) { engine.tabObjects.none { it === d } }
        // close the first pane: the split pane picks the forward up by itself
        sw { engine.closeTabs(listOf(p1!!.id)) }
        ck("fwd share: closing the first pane hands the forward over", waitUntil(8_000) { engine.forwards.list(p2!!.sessionId!!).any { it.spec.id == auto.id && it.state == ForwardState.LISTENING } })
        ck("fwd share: … the port still answers", waitUntil(4_000) { echoes() })
        sw { engine.activate(p2!!.id) }
        ck("fwd share: … and the badge still says 1", waitUntil(4_000) { UiProbe.texts["fwd-button-badge"] == "1" })
        // a one-off forward (never saved) that can't open its port: listed with why, badge !, Dismiss clears both
        val busy = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        try {
            val once = ForwardSpec(id = newId(), kind = ForwardKind.LOCAL, bindPort = busy.localPort, destHost = "127.0.0.1", destPort = echoPort, label = "once")
            sw { engine.forwards.start(p2!!.sessionId!!, once) { } }
            ck("one-off failed: the badge turns to !", waitUntil(5_000) { UiProbe.texts["fwd-button-badge"] == "!" })
            ck("one-off failed: the panel lists it as failed (${UiProbe.texts["fwd-rows"]})", waitUntil(4_000) { UiProbe.texts["fwd-rows"]?.contains("${once.id}=FAILED") == true })
            ck("one-off failed: … with a Dismiss button on screen", waitUntil(3_000) { UiProbe.rects["fwd-dismiss:" + once.id] != null } && inside(w, "fwd-dismiss:" + once.id))
            shot(w, File(out, "55-oneoff-failed.png"), 300)
            clickUntil(w, "fwd-dismiss:" + once.id) { UiProbe.texts["fwd-rows"]?.contains(once.id) == false }
            ck("one-off failed: Dismiss takes it off the list (${UiProbe.texts["fwd-rows"]})", waitUntil(3_000) { UiProbe.texts["fwd-rows"] == "${auto.id}=LISTENING" })
            ck("one-off failed: … and the badge is back to 1", waitUntil(3_000) { UiProbe.texts["fwd-button-badge"] == "1" })
        } finally { busy.close() }
        sw { app.setLanguage("zh_TW") }
        ck("[zh_TW] forward strings read as written (${tr("fwd.state.elsewhere")} / ${tr("fwd.dismiss")})",
            tr("fwd.state.elsewhere") == "已在這台主機的另一個分頁開啟" && tr("fwd.dismiss") == "移除" && com.lulabs.consolu.desktop.i18n.tr("stage.dns", "a.example") == "正在查詢 a.example 的位址…")
        sw { app.setLanguage("en") }
        sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
        waitUntil(5_000) { engine.tabObjects.isEmpty() }
        ck("fwd share: with every tab closed the port is free", waitUntil(5_000) { try { ServerSocket(bind, 1, java.net.InetAddress.getByName("127.0.0.1")).close(); true } catch (_: Exception) { false } })
    } finally {
        sw { engine.stores.hosts.save(engine.stores.hosts.get(lab.id)!!.copy(forwards = saved.forwards)) }
    }

    // many hosts: 60 more, search by two words in any order, then Copy SSH command from the match's menu
    val many = (1..30).flatMap { i -> listOf(
        Host(id = newId(), name = "qa-db-$i", hostname = "10.9.0.$i", port = 2200 + i, username = "ops", group = if (i % 2 == 0) "qprod" else "qstage"),
        Host(id = newId(), name = "qa-web-$i", hostname = "10.9.1.$i", username = "deploy", group = if (i % 2 == 0) "qprod" else "qstage", tags = listOf("nginx"))) }
    sw { engine.stores.hosts.saveAll(many) }
    try {
        sw { app.nav = Nav.HOSTS }
        ck("host search: the search box is on screen", waitUntil(4_000) { UiProbe.rects["hosts-search"] != null } && inside(w, "hosts-search"))
        clickUntil(w, "hosts-search") { true }
        Thread.sleep(300)
        typeKeys("qprod db-8")
        val t0 = System.currentTimeMillis()
        ck("host search: \"qprod db-8\" finds just qa-db-8 (${UiProbe.texts["hosts-shown"]})", waitUntil(3_000) { UiProbe.texts["hosts-shown"] == "qa-db-8" })
        note("host search: list settled ${System.currentTimeMillis() - t0} ms after the last key", System.currentTimeMillis() - t0 < 1_000)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); typeKeys("db-8 qprod")
        ck("host search: the words in the other order find it too", waitUntil(3_000) { UiProbe.texts["hosts-shown"] == "qa-db-8" })
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); typeKeys("qstage db-8")
        ck("negative control: a word that doesn't fit shows nothing (${UiProbe.texts["hosts-shown"]})", waitUntil(3_000) { UiProbe.texts["hosts-shown"] == "" })
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); typeKeys("nginx qprod")
        ck("host search: a tag and a group find the 15 prod web hosts (${UiProbe.texts["hosts-shown"]?.split('|')?.size})",
            waitUntil(3_000) { UiProbe.texts["hosts-shown"]?.split('|')?.let { l -> l.size == 15 && l.all { it.startsWith("qa-web-") } } == true })
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); typeKeys("qprod db-8")
        waitUntil(3_000) { UiProbe.texts["hosts-shown"] == "qa-db-8" }
        val h = many.first { it.name == "qa-db-8" }
        at(w, "host:qa-db-8")?.let { move(it) }
        ck("copy ssh: the host's More button is on screen", waitUntil(3_000) { UiProbe.rects["host-more:" + h.id] != null } && inside(w, "host-more:" + h.id))
        setClip(""); sw { app.toast("") }
        clickUntil(w, "host-more:" + h.id) { UiProbe.rects["host-copy-ssh:" + h.id] != null }
        ck("copy ssh: the menu offers Copy SSH command", UiProbe.rects["host-copy-ssh:" + h.id] != null)
        clickUntil(w, "host-copy-ssh:" + h.id) { clip() == "ssh -p 2208 ops@10.9.0.8" }
        ck("copy ssh: the command is on the clipboard (${clip()})", clip() == "ssh -p 2208 ops@10.9.0.8")
        ck("copy ssh: … and it says so (${app.snack})", waitUntil(3_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("hosts.copied_ssh", "ssh -p 2208 ops@10.9.0.8") })
        shot(w, File(out, "56-host-search-copy-ssh.png"), 300)
        sw { app.setLanguage("zh_TW") }
        ck("[zh_TW] Copy SSH command reads as written (${tr("hosts.menu.copy_ssh")})", tr("hosts.menu.copy_ssh") == "複製 SSH 指令" &&
            com.lulabs.consolu.desktop.i18n.tr("hosts.copied_ssh", "ssh x") == "已複製：ssh x" && tr("palette.act.copy_ssh") == "複製這台主機的 SSH 指令" &&
            tr("wn.copyssh") == "把主機複製成 ssh 指令" && tr("wn.fwdshare") == "分割窗格共用主機的轉送" && tr("wn.hostsearch") == "用任何字詞找主機" &&
            tr("hosts.copy_ssh_none").startsWith("這台主機的路線無法寫成"))
        sw { app.setLanguage("en"); app.toast("") }
        chord(KeyEvent.VK_ESCAPE)
    } finally {
        sw { engine.stores.hosts.removeAll(many.map { it.id }) }
        setClip("")
    }
}

/**
 * 1.14.0: a shared start-on-connect forward whose start fails (the port is taken by another program while the first pane
 * starts it and a split pane + a second tab join) shows why in every pane and tab of the host, the badge turns red, and
 * the switch in the second tab takes it over once the port is free. Then Open in default app on a remote file: it opens,
 * a save uploads it back, a change on the server in between asks first (Upload anyway), and a script is never opened.
 */
private fun batch114Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, echoPort: Int, dir: File) {
    val tr = { k: String -> com.lulabs.consolu.desktop.i18n.tr(k) }
    val saved = engine.stores.hosts.get(lab.id)!!
    val busy = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
    val bind = busy.localPort
    val auto = ForwardSpec(id = newId(), kind = ForwardKind.LOCAL, bindPort = bind, destHost = "127.0.0.1", destPort = echoPort, label = "retry", autoStart = true)
    sw { engine.stores.hosts.save(saved.copy(forwards = listOf(auto))) }
    fun echoes(): Boolean = try {
        Socket("127.0.0.1", bind).use { s -> s.soTimeout = 3_000; s.getOutputStream().write("ping\n".toByteArray()); s.getOutputStream().flush()
            val b = ByteArray(5); var n = 0; while (n < 5) { val r = s.getInputStream().read(b, n, 5 - n); if (r < 0) break; n += r }; String(b) == "ping\n" }
    } catch (_: Exception) { false }
    val gate = java.util.concurrent.CountDownLatch(1); val entered = java.util.concurrent.CountDownLatch(1)
    // the first pane's start waits here until the split pane and the second tab have joined (as when tabs reopen at start)
    engine.forwards.beforeBindForTests = { spec -> if (spec.id == auto.id) { entered.countDown(); gate.await(60, java.util.concurrent.TimeUnit.SECONDS) } }
    try {
        sw { app.connect(engine.stores.hosts.get(lab.id)!!); app.nav = Nav.SESSIONS }
        val p1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
        ck("fwd retry: tab connects", waitUntil(40_000) { live(p1) })
        ck("fwd retry: its start-on-connect forward is starting", waitUntil(8_000) { entered.count == 0L })
        var p2: Tab? = null
        sw { p2 = engine.split(p1!!.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT) }
        ck("fwd retry: split pane connects", waitUntil(40_000) { live(p2) })
        var d: Tab? = null
        sw { d = engine.duplicate(p2!!.id) }
        ck("fwd retry: a second tab of the host connects", waitUntil(40_000) { live(d) })
        ck("fwd retry: both leave the start to the first pane", waitUntil(5_000) {
            engine.forwards.holder(p2!!.sessionId!!, auto.id) == p1!!.sessionId && engine.forwards.holder(d!!.sessionId!!, auto.id) == p1.sessionId })
        engine.forwards.beforeBindForTests = null
        gate.countDown()
        ck("fwd retry: the first pane's start fails (port taken)", waitUntil(8_000) {
            engine.forwards.list(p1!!.sessionId!!).any { it.spec.id == auto.id && it.state == ForwardState.FAILED && it.errorCode == com.lulabs.consolu.core.fwd.ForwardErrors.PORT_IN_USE } })
        // the first pane's forward reads FAILED a moment before its entry is cleared and the host repainted: wait for that
        fun v2() = engine.forwards.list(p2!!.sessionId!!).firstOrNull { it.spec.id == auto.id }
        val v2ok = waitUntil(4_000) { v2().let { it?.state == ForwardState.FAILED && it.errorCode == com.lulabs.consolu.core.fwd.ForwardErrors.PORT_IN_USE } }
        ck("fwd retry: the split pane shows the failure, not Stopped (${v2()?.state} ${v2()?.errorCode})", v2ok)
        // the split tab: one row (the pane that tried), badge !
        sw { engine.activate(p1!!.id) }
        ck("fwd retry: the split tab's badge is ! (${UiProbe.texts["fwd-button-badge"]})", waitUntil(4_000) { UiProbe.texts["fwd-button-badge"] == "!" })
        UiProbe.texts.remove("fwd-rows")
        clickUntil(w, "fwd-button") { UiProbe.texts["fwd-rows"] != null }
        ck("fwd retry: the split tab lists it once, as failed (${UiProbe.texts["fwd-rows"]})", waitUntil(3_000) { UiProbe.texts["fwd-rows"] == "${auto.id}=FAILED" })
        ck("fwd retry: … with the port in use as the reason (${UiProbe.texts["fwd-extra:" + auto.id]})",
            waitUntil(3_000) { UiProbe.texts["fwd-extra:" + auto.id]?.startsWith(com.lulabs.consolu.desktop.i18n.tr("fwd.err.portInUse", bind)) == true })
        // the second tab: says why too, badge !, its switch is free to try again
        UiProbe.texts.remove("fwd-extra:" + auto.id); UiProbe.texts.remove("fwd-button-badge")
        sw { engine.activate(d!!.id) }
        ck("fwd retry: the second tab's badge is ! too (${UiProbe.texts["fwd-button-badge"]})", waitUntil(4_000) { UiProbe.texts["fwd-button-badge"] == "!" })
        if (!waitUntil(2_000) { UiProbe.texts["fwd-extra:" + auto.id] != null }) clickUntil(w, "fwd-button") { UiProbe.texts["fwd-extra:" + auto.id] != null }
        val want = com.lulabs.consolu.desktop.i18n.tr("fwd.state.failedElsewhere", com.lulabs.consolu.desktop.i18n.tr("fwd.err.portInUse", bind))
        ck("fwd retry: the second tab says the other tab couldn't start it, and why (${UiProbe.texts["fwd-extra:" + auto.id]})",
            waitUntil(4_000) { UiProbe.texts["fwd-extra:" + auto.id]?.startsWith(want) == true })
        ck("negative control: … not plain Stopped", UiProbe.texts["fwd-extra:" + auto.id]?.startsWith(tr("fwd.state.stopped")) == false)
        ck("fwd retry: … its switch is off and can be flipped", UiProbe.texts["fwd-switch-enabled:" + auto.id] == "true" && UiProbe.texts["fwd-switch-on:" + auto.id] == "false")
        ck("fwd retry: … and the switch is inside the window", inside(w, "fwd-switch:" + auto.id))
        ck("fwd retry: … with a Dismiss button for the borrowed failure", UiProbe.rects["fwd-dismiss:" + auto.id] != null && inside(w, "fwd-dismiss:" + auto.id))
        shot(w, File(out, "57-forward-failed-elsewhere.png"), 300)
        // the other program lets go of the port: the switch in the second tab takes the forward over
        busy.close()
        clickUntil(w, "fwd-switch:" + auto.id, 4_000) { engine.forwards.list(d!!.sessionId!!).any { it.spec.id == auto.id && it.state == ForwardState.LISTENING } }
        ck("fwd retry: switched on in the second tab, it listens there", waitUntil(8_000) {
            engine.forwards.list(d!!.sessionId!!).any { it.spec.id == auto.id && it.state == ForwardState.LISTENING } })
        ck("fwd retry: … the port answers", waitUntil(4_000) { echoes() })
        ck("fwd retry: … and the second tab's badge says 1", waitUntil(4_000) { UiProbe.texts["fwd-button-badge"] == "1" })
        UiProbe.texts.remove("fwd-button-badge"); UiProbe.texts.remove("fwd-rows")
        sw { engine.activate(p1!!.id) }
        ck("fwd retry: the split tab drops the ! once it's on elsewhere (${UiProbe.texts["fwd-button-badge"]})", waitUntil(4_000) { UiProbe.texts["fwd-button-badge"] == "" })
        if (!waitUntil(2_000) { UiProbe.texts["fwd-rows"] != null }) clickUntil(w, "fwd-button") { UiProbe.texts["fwd-rows"] != null }
        ck("fwd retry: … no failed row left (${UiProbe.texts["fwd-rows"]})", waitUntil(3_000) { UiProbe.texts["fwd-rows"]?.contains("FAILED") == false })
        ck("fwd retry: … and the first pane says it's on in another tab (${UiProbe.texts["fwd-extra:" + auto.id]})",
            waitUntil(3_000) { UiProbe.texts["fwd-extra:" + auto.id]?.startsWith(tr("fwd.state.elsewhere")) == true })
        sw { app.setLanguage("zh_TW") }
        ck("[zh_TW] failed-elsewhere reads as written (${com.lulabs.consolu.desktop.i18n.tr("fwd.state.failedElsewhere", "X")})",
            com.lulabs.consolu.desktop.i18n.tr("fwd.state.failedElsewhere", "X") == "這台主機的另一個分頁無法啟動這個轉送：X打開開關就能在這裡重試。" &&
                tr("wn.fwdretry") == "共用的轉送失敗時會說明原因" && tr("wn.openapp") == "用自己的程式開啟遠端檔案")
        sw { app.setLanguage("en") }
        sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
        waitUntil(5_000) { engine.tabObjects.isEmpty() }
        ck("fwd retry: with every tab closed the port is free", waitUntil(5_000) { try { ServerSocket(bind, 1, java.net.InetAddress.getByName("127.0.0.1")).close(); true } catch (_: Exception) { false } })
    } finally {
        engine.forwards.beforeBindForTests = null
        gate.countDown()
        try { busy.close() } catch (_: Exception) { }
        sw { engine.stores.hosts.save(engine.stores.hosts.get(lab.id)!!.copy(forwards = saved.forwards)) }
    }

    // ---- Open in default app
    val root = File(dir, "sftp-root")
    val remote = File(root, "oa/notes.txt").apply { parentFile.mkdirs(); writeText("v1\n") }
    File(root, "oa/run.bat").writeText("echo hi\r\n")
    File(root, "oa/report.xlsm").writeText("macro")
    // sparse: big on paper, nothing on disk (it's never fetched: the check stops at the question)
    java.io.RandomAccessFile(File(root, "oa/big.log"), "rw").use { it.setLength(210L * 1024 * 1024) }
    val opened = java.util.concurrent.atomic.AtomicReference<File?>(null)
    com.lulabs.consolu.desktop.platform.Platform.openFileHook = { f -> opened.set(f); true }
    try {
        sw { app.connect(lab); app.nav = Nav.SESSIONS }
        val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
        ck("open in app: tab connects", waitUntil(40_000) { live(t) })
        sw { engine.activate(t!!.id); if (t.panel.name != "FILES") engine.toggleFiles() }
        ck("open in app: Files opens", waitUntil(10_000) { UiProbe.texts["files-cwd"].orEmpty().isNotEmpty() })
        Thread.sleep(500)
        sw { t!!.sftp!!.cd("/oa") }
        ck("open in app: the folder lists the file", waitUntil(6_000) { UiProbe.texts["files-cwd"] == "/oa" && UiProbe.rects["file-menu:notes.txt"] != null })
        Thread.sleep(400)
        sw { app.toast("") }
        clickUntil(w, "file-menu:notes.txt") { UiProbe.rects["file-open-app:notes.txt"] != null }
        ck("open in app: the file's menu offers Open in default app", UiProbe.rects["file-open-app:notes.txt"] != null && inside(w, "file-open-app:notes.txt"))
        shot(w, File(out, "58-open-in-app-menu.png"), 200)
        // one click: the menu item's probe outlives the closed menu, so clickUntil would click again on what's under it
        click(w, "file-open-app:notes.txt")
        ck("open in app: Windows is asked to open the fetched copy (${opened.get()})", waitUntil(10_000) { opened.get()?.name == "notes.txt" })
        val local = opened.get()
        ck("open in app: … holding the server's text", local != null && local.readText() == "v1\n")
        ck("open in app: … and it says a save goes back (${app.snack})", waitUntil(3_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.opened", "notes.txt") })
        if (local != null) {
            // saved in the other program: it goes back to the server by itself
            local.writeText("v2 edited\n"); local.setLastModified(System.currentTimeMillis() + 2_000)
            ck("open in app: a save there uploads it (${remote.readText().trim()})", waitUntil(12_000) { remote.readText() == "v2 edited\n" })
            ck("open in app: … and it says so (${app.snack})", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.sent", "notes.txt") })
            shot(w, File(out, "59-open-in-app-sent.png"), 200)
            // the server's copy changes meanwhile: the next save asks first
            Thread.sleep(1_500)
            remote.writeText("changed on the server\n"); remote.setLastModified(System.currentTimeMillis() + 5_000)
            local.writeText("v3\n"); local.setLastModified(System.currentTimeMillis() + 8_000)
            ck("open in app: a server-side change stops the upload and asks (${app.snack})", waitUntil(12_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.changed", "notes.txt") })
            ck("open in app: … offering Upload anyway (${app.snackActionLabel})", app.snackActionLabel == tr("sftp.open_app.upload_anyway"))
            Thread.sleep(1_500)
            ck("negative control: … the server's copy is untouched", remote.readText() == "changed on the server\n")
            shot(w, File(out, "60-open-in-app-changed.png"), 200)
            sw { app.snackClicked() }
            ck("open in app: Upload anyway sends it (${remote.readText().trim()})", waitUntil(12_000) { remote.readText() == "v3\n" })
            ck("open in app: … and it says so (${app.snack})", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.sent", "notes.txt") })
            // opened again after the server's copy moved on (no edits here): the newer copy is fetched before it's shown
            Thread.sleep(1_500)
            remote.writeText("newer on the server\n"); remote.setLastModified(System.currentTimeMillis() + 20_000)
            opened.set(null)
            clickUntil(w, "file-menu:notes.txt") { UiProbe.rects["file-open-app:notes.txt"] != null }
            click(w, "file-open-app:notes.txt")
            ck("open in app: opening it again shows the same copy (${opened.get()})", waitUntil(10_000) { opened.get() == local })
            ck("open in app: … refreshed from the server first (${local.readText().trim()})", local.readText() == "newer on the server\n")
            Thread.sleep(2_500)
            ck("negative control: … and the refresh isn't sent back as a save", remote.readText() == "newer on the server\n" &&
                t!!.sftp!!.transfers.count { it.dir == com.lulabs.consolu.desktop.sftp.SftpSession.Dir.UP } == 2)
        }
        // a script from the server is never opened on the PC
        opened.set(null); sw { app.toast("") }
        clickUntil(w, "file-menu:run.bat") { UiProbe.rects["file-open-app:run.bat"] != null }
        click(w, "file-open-app:run.bat")
        ck("open in app: a .bat says it isn't opened (${app.snack})", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.runs", "run.bat") })
        Thread.sleep(800)
        ck("negative control: … and nothing was opened", opened.get() == null)
        // nor an Office file with macros
        sw { app.toast("") }
        clickUntil(w, "file-menu:report.xlsm") { UiProbe.rects["file-open-app:report.xlsm"] != null }
        click(w, "file-open-app:report.xlsm")
        ck("open in app: an .xlsm isn't opened either (${app.snack})", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.runs", "report.xlsm") })
        Thread.sleep(500)
        ck("negative control: … nothing opened", opened.get() == null)
        // a big file asks first and fetches nothing until told
        sw { app.toast("") }
        clickUntil(w, "file-menu:big.log") { UiProbe.rects["file-open-app:big.log"] != null }
        click(w, "file-open-app:big.log")
        ck("open in app: a 210 MB file asks first (${app.snack})", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.large", "big.log", com.lulabs.consolu.desktop.sftp.TransferMeter.size(210L * 1024 * 1024)) &&
            app.snackActionLabel == tr("sftp.open_app.open_anyway") })
        Thread.sleep(800)
        ck("negative control: … nothing fetched or opened", opened.get() == null &&
            t!!.sftp!!.transfers.none { it.name == "big.log" })
        shot(w, File(out, "61-open-in-app-large.png"), 200)
        sw { app.setLanguage("zh_TW") }
        ck("[zh_TW] Open in default app reads as written (${tr("sftp.open_app")})", tr("sftp.open_app") == "用預設程式開啟" &&
            tr("sftp.open_app.upload_anyway") == "仍要上傳" && com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.sent", "a.txt") == "已上傳 a.txt" &&
            com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.changed", "a.txt") == "伺服器上的 a.txt 在你開啟後已被修改，這次存檔沒有上傳。" &&
            listOf("sftp.open_app.large", "sftp.open_app.open_anyway", "sftp.open_app.no_space", "sftp.open_app.unsent_one", "sftp.open_app.unsent_many").all { k -> tr(k).any { it.code > 0x2E80 } })
        sw { app.setLanguage("en"); app.toast("") }
        // a save that hasn't gone yet when the tab closes is named, with Show in folder; the copy stays on the PC
        if (local != null) local.writeText("not sent yet\n")
        sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
        waitUntil(5_000) { engine.tabObjects.isEmpty() }
        ck("open in app: closing the tab names the save that didn't go (${app.snack})", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.unsent_one", "notes.txt") })
        ck("open in app: … with Show in folder (${app.snackActionLabel})", app.snackActionLabel == tr("sftp.show_in_folder"))
        ck("open in app: … and the copy stays on the PC", local?.readText() == "not sent yet\n")
        ck("negative control: … not uploaded", remote.readText() == "newer on the server\n")
        shot(w, File(out, "62-open-in-app-unsent.png"), 200)
        sw { app.toast("") }
        local?.parentFile?.deleteRecursively()
    } finally {
        com.lulabs.consolu.desktop.platform.Platform.openFileHook = null
    }
}

/** 1.9.0: Enter on a pane whose session ended reconnects it; the Enter that ended the shell doesn't. */
private fun enterReconnectCheck(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val e1 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("enter reconnect: tab connects", waitUntil(40_000) { live(e1) })
    focusPane(engine, e1)
    Thread.sleep(1_200)
    var shells = shellsStarted.get()
    sw { engine.disconnect(e1!!.id) }
    ck("enter reconnect: Disconnect leaves the pane ended", waitUntil(5_000) { e1!!.state == TabState.DISCONNECTED })
    ck("enter reconnect: the strip's Reconnect shows the Enter key", waitUntil(3_000) { UiProbe.rects["strip-primary:" + e1!!.id] != null } &&
        sw2 { com.lulabs.consolu.desktop.session.DeadEnter.shows(com.lulabs.consolu.desktop.session.cardFor(engine, e1!!)?.primary, false) })
    shot(w, File(out, "40-enter-reconnect.png"), 400)
    sw { e1!!.terminal!!.focus() }
    ck("enter reconnect: the ended pane keeps the keyboard", waitUntil(4_000) { focusedTerminal(engine) === e1 })
    chord(KeyEvent.VK_ENTER)
    ck("enter reconnect: Enter connects it again (${shellsStarted.get() - shells} new shell)", waitUntil(40_000) { live(e1) && shellsStarted.get() > shells })
    // a dropped session waiting for its next try (as after a sleep): Enter = Reconnect now
    Thread.sleep(1_200)
    shells = shellsStarted.get()
    sw { engine.disconnect(e1!!.id) }
    waitUntil(5_000) { e1!!.state == TabState.DISCONNECTED }
    val ended = e1!!.info
    sw { e1.info = ended?.copy(state = com.lulabs.consolu.service.SessionState.RECONNECTING, attempt = 2, nextRetryAtMs = System.currentTimeMillis() + 60_000) }
    ck("enter reconnect: a pane waiting to reconnect shows Reconnect now", waitUntil(3_000) { UiProbe.rects["reconnect-now:" + e1.id] != null })
    focusPane(engine, e1)
    chord(KeyEvent.VK_ENTER)
    ck("enter reconnect: Enter there reconnects right away", waitUntil(40_000) { live(e1) && shellsStarted.get() > shells })
    // `exit` in Chinese: the Enter that ran it and a quick second tap don't dial back; a later Enter does
    sw { app.setLanguage("zh_TW") }; Thread.sleep(600)
    focusPane(engine, e1)
    Thread.sleep(1_200)
    shells = shellsStarted.get()
    typeKeys("exit\n")
    chord(KeyEvent.VK_ENTER)   // straight after: within the guard
    ck("[zh_TW] enter reconnect: exit ends the shell", waitUntil(5_000) { e1!!.state == TabState.DISCONNECTED })
    Thread.sleep(1_500)
    ck("negative control: the Enter right after exit didn't reconnect", e1!!.state == TabState.DISCONNECTED && shellsStarted.get() == shells)
    // the grace itself, on the ended pane: an Enter within a second of one the shell got is dropped
    focusPane(engine, e1)
    sw { e1.lastEnterAt = System.nanoTime() / 1_000_000 }
    chord(KeyEvent.VK_ENTER)
    Thread.sleep(1_200)
    ck("negative control: an Enter within the grace on the ended pane doesn't reconnect", e1.state == TabState.DISCONNECTED && shellsStarted.get() == shells)
    val title = sw2 { com.lulabs.consolu.desktop.session.cardFor(engine, e1)?.title.orEmpty() }
    ck("[zh_TW] enter reconnect: the strip says the shell ended, in Chinese ($title)", title.any { it.code > 0x2E80 })
    shot(w, File(out, "41-enter-reconnect-zh.png"), 300)
    focusPane(engine, e1)
    chord(KeyEvent.VK_ENTER)
    ck("[zh_TW] enter reconnect: a later Enter connects it again", waitUntil(40_000) { live(e1) && shellsStarted.get() > shells })
    sw { app.setLanguage("en") }
    // 1.10.0: the grace also follows an exit sent without the plain Enter key: Shift+Enter, and a pasted line that runs.
    // 1.17.0: the app measures the grace from the line end it wrote to the moment the next Enter reaches the pane. On a
    // busy machine a Robot key can get there more than a second late, and then a redial is the right answer: that try is
    // noted and made again (3 tries at most). An Enter that got there inside the grace and still redialed fails at once.
    // 1.18.0: up to 5 tries, and a run where no try could test the grace is a failure, not a quiet pass.
    fun endedWithoutRedial(label: String, prep: () -> Unit, send: () -> Unit) {
        for (attempt in 1..5) {
            ck("enter reconnect: the pane has the keyboard before exit by $label", focusPane(engine, e1))
            Thread.sleep(1_200)
            prep(); Thread.sleep(300)
            val before = shellsStarted.get()
            val conn0 = e1.connector
            val t0 = System.nanoTime()
            send()
            val ended = waitUntil(10_000) { e1.state == TabState.DISCONNECTED }
            val ms = (System.nanoTime() - t0) / 1_000_000
            ck("enter reconnect: exit by $label ends the shell", ended)
            if (!ended) return
            var tested = false
            if (ms < 850) {
                chord(KeyEvent.VK_ENTER)   // a nervous Enter inside the second
                waitUntil(1_500) { e1.state != TabState.DISCONNECTED || shellsStarted.get() != before }
                val redialed = e1.state != TabState.DISCONNECTED || shellsStarted.get() != before
                val late = sw2 { e1.lastEnterAt } - (conn0?.lastLineEndAt ?: (Long.MIN_VALUE / 2))
                if (!redialed || late < com.lulabs.consolu.desktop.session.DeadEnter.GRACE_MS) {
                    ck("negative control: the Enter right after exit by $label didn't reconnect ($ms ms" +
                        (if (redialed) ", it reached the pane $late ms after the line end)" else ")"), !redialed)
                    tested = true
                } else note("enter reconnect: the Enter after exit by $label reached the pane $late ms after the line end, past the grace (try $attempt)", false)
                if (redialed) {
                    ck("enter reconnect: after $label the pane is back", waitUntil(40_000) { live(e1) })
                    if (tested) return else continue
                }
            } else note("enter reconnect: exit by $label took $ms ms to end, too slow to test the grace (try $attempt)", false)
            Thread.sleep(1_100)
            focusPane(engine, e1)
            chord(KeyEvent.VK_ENTER)
            ck("enter reconnect: after $label a later Enter connects it again", waitUntil(40_000) { live(e1) && shellsStarted.get() > before })
            if (tested) return
        }
        ck("enter reconnect: the grace after $label was tested at least once", false)
    }
    endedWithoutRedial("Shift+Enter", { typeKeys("exit") }) { chord(KeyEvent.VK_SHIFT, KeyEvent.VK_ENTER) }
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(pasteRunsLine = true) } }
    setClip("exit\n")
    endedWithoutRedial("a pasted line", { }) { chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V) }
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(pasteRunsLine = false) } }
    setClip("")
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
}

/** 1.9.0: Files → Go to folder (path click, Ctrl+L, palette) and the Files list from the keyboard. */
private fun goToFolderCheck(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, dir: File) {
    val root = File(dir, "sftp-root")
    File(root, "gt/var/log/nginx").mkdirs()
    for (n in listOf("auth.log", "syslog", "syslog.1")) File(root, "gt/var/log/$n").writeText("x\n")
    File(root, "gt/etc").mkdirs(); File(root, "gt/etc/app.conf").writeText("conf\n")
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val g = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("go to folder: tab connects", waitUntil(40_000) { live(g) })
    sw { engine.activate(g!!.id); if (g.panel.name != "FILES") engine.toggleFiles() }
    ck("go to folder: Files opens", waitUntil(10_000) { UiProbe.texts["files-cwd"].orEmpty().isNotEmpty() && UiProbe.rects["files-path"] != null })
    Thread.sleep(800)
    val start = UiProbe.texts["files-cwd"].orEmpty()
    fun cwd() = UiProbe.texts["files-cwd"].orEmpty()
    fun open() = UiProbe.texts["files-goto-open"] == "true"
    // a click on the path turns it into a field with the folder in it
    click(w, "files-path")
    ck("go to folder: a click on the path makes it a field ($start)", waitUntil(3_000) { open() && UiProbe.texts["files-goto"] == start })
    typeKeys("/gt/var/log/")
    shot(w, File(out, "42-goto-field.png"), 200)
    chord(KeyEvent.VK_ENTER)
    ck("go to folder: Enter goes there (${cwd()})", waitUntil(5_000) { cwd() == "/gt/var/log" && !open() })
    ck("files keys: the list has the keyboard", waitUntil(3_000) { UiProbe.texts["files-list-focus"] == "true" })
    fun sel() = UiProbe.texts["files-selected"].orEmpty()
    chord(KeyEvent.VK_DOWN)
    ck("files keys: Down picks the first row (${sel()})", waitUntil(2_000) { sel() == "/gt/var/log/nginx" })
    chord(KeyEvent.VK_DOWN)
    ck("files keys: Down again, the next (${sel()})", waitUntil(2_000) { sel() == "/gt/var/log/auth.log" })
    Thread.sleep(1_100)
    typeKeys("sy")
    ck("files keys: typing a name's start jumps to it (${sel()})", waitUntil(2_000) { sel() == "/gt/var/log/syslog" })
    chord(KeyEvent.VK_HOME)
    ck("files keys: Home goes to the top (${sel()})", waitUntil(2_000) { sel() == "/gt/var/log/nginx" })
    chord(KeyEvent.VK_ENTER)
    ck("files keys: Enter opens the folder (${cwd()})", waitUntil(5_000) { cwd() == "/gt/var/log/nginx" })
    chord(KeyEvent.VK_BACK_SPACE)
    ck("files keys: Backspace goes back up (${cwd()})", waitUntil(5_000) { cwd() == "/gt/var/log" })
    ck("files keys: … with the folder it came from picked (${sel()})", waitUntil(3_000) { sel() == "/gt/var/log/nginx" })
    shot(w, File(out, "43-files-keys.png"), 200)
    // Ctrl+L in the panel; a relative path to a file opens its folder with the file picked
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_L)
    ck("go to folder: Ctrl+L in the panel makes the path a field", waitUntil(3_000) { open() && UiProbe.texts["files-goto"] == "/gt/var/log" })
    typeKeys("../../etc/app.conf\n")
    ck("go to folder: a file path opens its folder (${cwd()})", waitUntil(5_000) { cwd() == "/gt/etc" && !open() })
    ck("go to folder: … with the file picked (${sel()})", waitUntil(3_000) { sel() == "/gt/etc/app.conf" })
    // a path that isn't there: says so, stays put
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_L)
    waitUntil(3_000) { open() }
    typeKeys("/gt/nope\n")
    ck("go to folder: a missing path says which (${UiProbe.texts["files-error"]})", waitUntil(5_000) { UiProbe.texts["files-error"].orEmpty().contains("/gt/nope") })
    ck("negative control: … and the folder stays (${cwd()})", cwd() == "/gt/etc")
    ck("go to folder: … and the typed path stays in the field to fix", open() && UiProbe.texts["files-goto"] == "/gt/nope")
    shot(w, File(out, "44-goto-missing.png"), 200)
    // Esc puts the path back without going anywhere
    chord(KeyEvent.VK_END)
    typeKeys("/var")
    chord(KeyEvent.VK_ESCAPE)
    ck("go to folder: Esc puts the path back", waitUntil(3_000) { !open() })
    Thread.sleep(600)
    ck("negative control: … and goes nowhere (${cwd()})", cwd() == "/gt/etc")
    // Ctrl+L in the terminal is still the shell's (clear screen): no path field
    sw { g!!.terminal!!.focus() }; waitUntil(4_000) { focusedTerminal(engine) === g }
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_L)
    Thread.sleep(700)
    ck("negative control: Ctrl+L in the terminal doesn't open the path field", !open())
    // the palette, in Chinese: Go to folder opens the field (the palette closing doesn't take the keyboard back)
    sw { app.setLanguage("zh_TW") }; Thread.sleep(600)
    val zh = com.lulabs.consolu.desktop.i18n.tr("palette.act.goto_folder")
    sw { com.lulabs.consolu.desktop.ui.openPalette(app) }
    ck("[zh_TW] go to folder: palette opens", waitUntil(3_000) { app.modals.any { it.tag == "palette" } })
    Thread.sleep(700)
    val entry = sw2 { com.lulabs.consolu.desktop.ui.paletteEntries(app, true) { }.firstOrNull { it.id == "act:goto_folder" } }
    ck("[zh_TW] go to folder: the palette lists it in Chinese ($zh)", entry != null && entry.title == zh && zh.any { it.code > 0x2E80 })
    click(w, "palette-field")
    UiProbe.texts.remove("palette-sel")
    typeKeys("path")
    ck("[zh_TW] go to folder: it's the palette's first hit for \"path\"", sw2 {
        com.lulabs.consolu.desktop.ui.PaletteModel.filter(com.lulabs.consolu.desktop.ui.paletteEntries(app, true) { }, "path").firstOrNull()?.id == "act:goto_folder" })
    ck("[zh_TW] go to folder: … and selected (${UiProbe.texts["palette-sel"]})", waitUntil(15_000) { UiProbe.texts["palette-sel"] == "act:goto_folder" })
    chord(KeyEvent.VK_ENTER)
    ck("[zh_TW] go to folder: the palette action makes the path a field", waitUntil(4_000) { open() && UiProbe.texts["files-goto"] == "/gt/etc" })
    Thread.sleep(500)
    typeKeys("/gt/var/log\n")
    ck("[zh_TW] go to folder: typing after the palette lands in the field (${cwd()})", waitUntil(5_000) { cwd() == "/gt/var/log" })
    shot(w, File(out, "45-goto-palette-zh.png"), 300)
    sw { app.setLanguage("en") }
    // 1.10.0: alt-tab away while typing a path keeps the field and the text; back in the window, typing carries on
    Thread.sleep(500)
    click(w, "files-path")
    ck("go to folder: the path is a field again", waitUntil(3_000) { open() })
    typeKeys("/gt/et")
    val win = System.getProperty("os.name").lowercase().contains("win")
    val other = sw2 { javax.swing.JFrame("Another app").apply { setBounds(w.x + 60, w.y + 60, 320, 200); isVisible = true; toFront(); requestFocus() } }
    val away = waitUntil(5_000) { !w.isActive }
    if (win) ck("go to folder: another window takes the focus", away) else note("go to folder: another window took the focus (Xvfb may not switch)", away)
    if (away) {
        Thread.sleep(800)
        ck("go to folder: the field and its text stay while away (${UiProbe.texts["files-goto"]})", open() && UiProbe.texts["files-goto"] == "/gt/et")
    }
    sw { other.dispose() }
    sw { (w as? java.awt.Frame)?.toFront(); w.toFront(); w.requestFocus() }
    ck("go to folder: back in the window", waitUntil(5_000) { w.isActive })
    Thread.sleep(600)
    typeKeys("c\n")
    ck("go to folder: typing goes on where it was (${cwd()})", waitUntil(5_000) { cwd() == "/gt/etc" && !open() })
    // negative control: a click elsewhere in the window still puts the path back
    click(w, "files-path")
    waitUntil(3_000) { open() }
    typeKeys("/gt/var")
    sw { g!!.terminal!!.focus() }
    ck("negative control: focus moving inside the window puts the path back", waitUntil(3_000) { !open() })
    Thread.sleep(500)
    ck("negative control: … and goes nowhere (${cwd()})", cwd() == "/gt/etc")
    // coming back with a click on the terminal (not alt-tab): that click wins, the path goes back and keeps no focus
    click(w, "files-path")
    waitUntil(3_000) { open() }
    typeKeys("/gt/var")
    val other2 = sw2 { javax.swing.JFrame("Another app").apply { setBounds(w.x + 60, w.y + 60, 320, 200); isVisible = true; toFront(); requestFocus() } }
    val away2 = waitUntil(5_000) { !w.isActive }
    sw { other2.dispose() }
    val termAt = sw2 { g!!.terminal!!.widget.let { c -> c.locationOnScreen.let { p -> java.awt.Point(p.x + c.width / 2, p.y + c.height / 2) } } }
    move(termAt); press(InputEvent.BUTTON1_DOWN_MASK)
    if (away2) {
        ck("go to folder: back by a click on the terminal puts the path back", waitUntil(3_000) { !open() })
        Thread.sleep(400)
        ck("negative control: … and doesn't pull the focus back into Files", focusedTerminal(engine) === g)
    } else note("go to folder: back by a click (Xvfb didn't switch windows)", !open())
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
}

/**
 * 1.15.0: Ctrl+click on paths printed in the terminal. A folder opens in Files, a file in the editor, a missing path
 * only says so; a plain click is a terminal click (negative control).
 */
private fun pathLinksCheck(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, dir: File) {
    val root = File(dir, "sftp-root")
    File(root, "pl/var/log/nginx").mkdirs(); File(root, "pl/var/log/nginx/error.log").writeText("upstream timed out\n")
    File(root, "pl/src").mkdirs(); File(root, "pl/src/main.c").writeText("int main(void) { return 0; }\n")
    UiProbe.texts.remove("files-cwd")
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val g = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("path links: tab connects", waitUntil(40_000) { live(g) })
    sw { engine.activate(g!!.id) }
    waitUntil(4_000) { focusedTerminal(engine) === g }
    fun cwd() = UiProbe.texts["files-cwd"].orEmpty()
    fun filesOpen() = g!!.panel.name == "FILES"
    fun editorFor(p: String) = sw2 { engine.editors.open.any { it.tab === g && it.doc.path == p } }
    /** Prints [text] with echo, waits until it's on screen as a link, returns where it is. */
    fun printed(text: String): java.awt.Point? {
        typeKeys("echo $text\n")
        var at: Pair<java.awt.Point, Boolean>? = null
        // 1.21: 12 s, not 6 (a load spike on the test box once left the echo unprinted at 6 s)
        waitUntil(12_000) { at = sw2 { g!!.terminal!!.rowPointForTest(text) }; at?.second == true }
        ck("path links: '$text' is printed as a link", at?.second == true)
        return at?.first
    }
    /** Closes the editor windows and gives the keyboard back to the main window's terminal (closing them leaves no window active). */
    fun closeEditors() {
        // 1.18.0: waits for the editors to be gone and asks for the keyboard again while the window manager is busy
        // (a closing editor can take the activation back a moment later on a loaded machine)
        sw { engine.editors.closeAll() }
        waitUntil(10_000) { sw2 { engine.editors.open.isEmpty() } && java.awt.Window.getWindows().none { it !== w && it.isShowing && it is java.awt.Frame } }
        var back = false
        for (i in 1..3) {
            sw { (w as? java.awt.Frame)?.toFront(); w.toFront(); w.requestFocus() }
            waitUntil(5_000) { w.isActive }
            sw { g!!.terminal!!.focus() }
            if (waitUntil(5_000) { focusedTerminal(engine) === g }) { back = true; break }
        }
        ck("path links: the terminal has the keyboard again", back)
    }
    fun ctrlClick(p: java.awt.Point) {
        move(p); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL); Thread.sleep(450)
    }
    // negative control: a plain click on a printed folder is a terminal click
    val folder = printed("/pl/var/log/nginx/")
    if (folder != null) {
        move(folder); press(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(1_500)
        ck("negative control: a plain click on a path opens nothing", !filesOpen() && sw2 { engine.editors.open.isEmpty() })
        ctrlClick(folder)
        ck("path links: Ctrl+click on a folder opens Files there (${cwd()})", waitUntil(10_000) { filesOpen() && cwd() == "/pl/var/log/nginx" })
        shot(w, File(out, "46-path-folder.png"), 300)
    }
    // a file: opens in the editor, as a double-click in Files does
    val file = printed("/pl/var/log/nginx/error.log")
    if (file != null) {
        ctrlClick(file)
        ck("path links: Ctrl+click on a file opens it in the editor", waitUntil(10_000) { editorFor("/pl/var/log/nginx/error.log") })
        closeEditors()
    }
    // file:line read from the folder the shell reported (the line part isn't part of the path)
    typeKeys("cd /pl\n")
    ck("path links: the shell reports its folder (${g!!.shellCwd})", waitUntil(4_000) { g.shellCwd == "/pl" })
    setClip("echo src/main.c:12: error")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_V); chord(KeyEvent.VK_ENTER)
    var rel: Pair<java.awt.Point, Boolean>? = null
    waitUntil(6_000) { rel = sw2 { g.terminal!!.rowPointForTest("src/main.c:12: error") }; rel?.second == true }
    ck("path links: 'src/main.c:12' is a link", rel?.second == true)
    rel?.let { r ->
        ctrlClick(r.first)
        ck("path links: Ctrl+click on file:line opens the file from the shell's folder", waitUntil(10_000) { editorFor("/pl/src/main.c") })
        closeEditors()
    }
    // a path that isn't on the server: a notice and nothing else
    val before = cwd()
    val gone = printed("/pl/nope/gone.log")
    if (gone != null) {
        ctrlClick(gone)
        ck("path links: a missing path says so (${app.snack})", waitUntil(6_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("termx.path.missing", "/pl/nope/gone.log") })
        Thread.sleep(500)
        ck("negative control: … and Files stays where it was (${cwd()})", cwd() == before && sw2 { engine.editors.open.isEmpty() })
    }
    // in Traditional Chinese: the notice and the link menu, word for word
    sw { app.setLanguage("zh_TW") }; Thread.sleep(600)
    fun zh(k: String) = com.lulabs.consolu.desktop.i18n.tr(k)
    ck("[zh_TW] path links: the menu reads ${zh("termx.path.open")} / ${zh("termx.path.reveal")} / ${zh("termx.path.copy")}",
        zh("termx.path.open") == "開啟" && zh("termx.path.reveal") == "在「檔案」中顯示" && zh("termx.path.copy") == "複製路徑" &&
            zh("wn.pathlinks") == "在終端機按住 Ctrl 點路徑")
    val gone2 = printed("/pl/nope/again.log")
    if (gone2 != null) {
        ctrlClick(gone2)
        ck("[zh_TW] path links: the missing-path notice (${app.snack})", waitUntil(6_000) { app.snack == "伺服器上找不到 /pl/nope/again.log。" })
        shot(w, File(out, "47-path-missing-zh.png"), 200)
    }
    sw { app.setLanguage("en") }
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
}

/**
 * 1.10.0: a day of opening and closing tabs doesn't pile up memory. Eight tabs with a page of output each are opened
 * and closed (the way the tab's close button does it, so they're remembered for Reopen); afterwards nothing may still
 * hold a closed tab, its terminal view or its connection.
 */
private fun closedTabsFreedCheck(app: AppState, engine: SessionEngine, lab: Host) {
    val refs = ArrayList<java.lang.ref.WeakReference<Any>>()
    // each tab lives only inside openFillClose, so no local of this frame still points at the last one
    var filled = 0
    val sids = ArrayList<String>()
    val tabIds = ArrayList<String>()
    for (i in 0 until 8) refs += openFillClose(app, engine, lab, i == 0) { ok, id, sid -> if (ok) filled++; tabIds += id; sid?.let { sids += it } }
    ck("closed tabs: each of the 8 tabs connected and showed its 400 lines ($filled)", filled == 8)
    sw { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().clearGlobalFocusOwner() }
    // 1.18.0: wait for the closing itself (no tabs, no sessions left, the UI thread idle) instead of a fixed pause, then
    // give the collector longer: on a loaded machine the last sessions' threads take a while to end
    ck("closed tabs: every tab and session is gone", waitUntil(15_000) { engine.tabObjects.none { it.id in tabIds } && engine.registry.sessions().none { it.id in sids } })
    sw { }
    var left = refs.count { it.get() != null }
    val freed = waitUntil(40_000) {
        System.gc(); Thread.sleep(300)
        left = refs.count { it.get() != null }; left == 0
    }
    ck("closed tabs: 8 closed tabs, their views and connections are freed (${refs.size - left}/${refs.size})", refs.size >= 8 && freed)
    ck("closed tabs: … and still listed for Reopen (${engine.closedTabs.size})", engine.closedTabs.isNotEmpty())
    if (!freed) println("closed tabs still held: " + refs.mapNotNull { it.get()?.javaClass?.simpleName })
    sw { engine.closedTabs.clear() }
}

private fun openFillClose(app: AppState, engine: SessionEngine, lab: Host, first: Boolean, done: (filled: Boolean, tabId: String, sessionId: String?) -> Unit): List<java.lang.ref.WeakReference<Any>> {
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val t = engine.tabObjects.lastOrNull { it.host.id == lab.id }
    val up = waitUntil(40_000) { live(t) }
    if (first) ck("closed tabs: a tab connects", up)
    if (t == null) return emptyList()
    var filled = false
    if (up) {
        // (the check's shell has no seq: `rows 400` prints "row 1" … "row 400"; before 1.18 this waited on nothing)
        sw { t.connector?.write("rows 400\r".toByteArray()) }
        filled = waitUntil(15_000) { screenOf(t).lines().any { it.trim() == "row 400" } }
    }
    done(filled, t.id, t.sessionId)
    val out = listOfNotNull<Any>(t, t.terminal, t.connector).map { java.lang.ref.WeakReference(it) }
    sw { engine.close(t.id) }
    if (!waitUntil(10_000) { engine.tabObjects.none { it === t } }) ck("closed tabs: tab closes", false)
    return out
}

private fun <T> sw2(block: () -> T): T { var r: T? = null; SwingUtilities.invokeAndWait { r = block() }; @Suppress("UNCHECKED_CAST") return r as T }

/** Right-clicks the tab and returns the screen point of the menu item labelled [label], or null. */
private fun tabMenuItem(w: java.awt.Window, tab: Tab, label: String): java.awt.Point? {
    for (i in 1..3) {
        click(w, "tab:" + tab.id, InputEvent.BUTTON3_DOWN_MASK)
        var item: java.awt.Point? = null
        waitUntil(3_000) {
            sw {
                item = null
                fun walk(c: java.awt.Component) {
                    if (c is javax.swing.JMenuItem && c.isShowing && c.text == label) item = c.locationOnScreen.let { p -> java.awt.Point(p.x + c.width / 2, p.y + c.height / 2) }
                    if (c is java.awt.Container) c.components.forEach { walk(it) }
                }
                for (wnd in java.awt.Window.getWindows()) if (wnd.isShowing) walk(wnd)
            }
            item != null
        }
        if (item != null) return item
        robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); Thread.sleep(300)
    }
    return null
}

/** Clicks the showing Swing menu item labelled [label] (the terminal's own popups), true when it was there. */
private fun swingMenuItem(label: String): java.awt.Point? {
    var item: java.awt.Point? = null
    waitUntil(3_000) {
        sw {
            item = null
            fun walk(c: java.awt.Component) {
                if (c is javax.swing.JMenuItem && c.isShowing && c.text == label) item = c.locationOnScreen.let { p -> java.awt.Point(p.x + c.width / 2, p.y + c.height / 2) }
                if (c is java.awt.Container) c.components.forEach { walk(it) }
            }
            for (wnd in java.awt.Window.getWindows()) if (wnd.isShowing) walk(wnd)
        }
        item != null
    }
    return item
}

/** 1.16.0: path links that keep what they were printed with, nested ssh, Open in default app leftovers, pinned folders. */
private fun batch116Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, dir: File) {
    val tr = { k: String -> com.lulabs.consolu.desktop.i18n.tr(k) }
    val root = File(dir, "sftp-root")
    File(root, "pl/var/log/nginx").mkdirs(); File(root, "pl/var/log/nginx/error.log").writeText("upstream timed out\n")
    File(root, "pl/src").mkdirs(); File(root, "pl/src/main.c").writeText("int main(void) { return 0; }\n")
    val prefs = com.lulabs.consolu.desktop.sftp.FilesPrefs.get()
    val followWas = prefs.followTerminal
    sw { prefs.setFollow(true) } // the case N7 was about: Follow on, and a Ctrl+click
    UiProbe.texts.remove("files-cwd"); UiProbe.texts.remove("files-cwd-trail")
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val g = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("1.16: tab connects", waitUntil(40_000) { live(g) })
    if (g == null) return
    sw { engine.activate(g.id) }
    waitUntil(4_000) { focusedTerminal(engine) === g }
    val here = g.host.name.ifBlank { g.host.hostname }
    fun cwd() = UiProbe.texts["files-cwd"].orEmpty()
    fun editorFor(p: String) = sw2 { engine.editors.open.any { it.tab === g && it.doc.path == p } }
    fun printed(text: String, tag: String = "1.16"): java.awt.Point? {
        // pasted, not typed: the robot can't type every character (':' needs a layout-dependent Shift)
        setClip("echo $text")
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_V); chord(KeyEvent.VK_ENTER)
        var at: Pair<java.awt.Point, Boolean>? = null
        waitUntil(6_000) { at = sw2 { g.terminal!!.rowPointForTest(text) }; at?.second == true }
        ck("$tag: '$text' is printed as a link", at?.second == true)
        return at?.first
    }
    fun ctrlClick(p: java.awt.Point) {
        move(p); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL)
    }
    fun closeEditors() {
        waitUntil(3_000) { sw2 { engine.editors.open.isNotEmpty() } }
        sw { engine.editors.closeAll() }
        waitUntil(3_000) { sw2 { engine.editors.open.isEmpty() } }
        // (a closing editor window can take the activation back a moment later under load: ask again while waiting)
        var asked = 0L
        ck("1.16: the terminal has the keyboard again", waitUntil(8_000) {
            if (focusedTerminal(engine) === g) true else {
                val now = System.currentTimeMillis()
                if (now - asked > 1_000) { asked = now; sw { (w as? java.awt.Frame)?.toFront(); w.toFront(); w.requestFocus(); g.terminal!!.focus() } }
                false
            }
        })
    }
    typeKeys("cd /pl\n")
    ck("1.16: the shell reports its folder (${g.shellCwd})", waitUntil(4_000) { g.shellCwd == "/pl" })

    // ---- N7: the first reveal lists only the clicked folder
    val folder = printed("/pl/var/log/nginx/")
    if (folder != null) {
        ctrlClick(folder)
        ck("N7: Ctrl+click opens Files at the folder (${cwd()})", waitUntil(10_000) { g.panel.name == "FILES" && cwd() == "/pl/var/log/nginx" })
        // a second listing (Follow going to the shell's folder, or back) would show up here within a moment
        val extra = waitUntil(1_500) { UiProbe.texts["files-cwd-trail"] != "|/pl/var/log/nginx" }
        ck("N7: … and that's the only folder it listed (${UiProbe.texts["files-cwd-trail"]})", !extra && UiProbe.texts["files-cwd-trail"] == "|/pl/var/log/nginx")
    }
    sw { prefs.setFollow(followWas) }

    // ---- MIME types, domains and switches stay plain beside a real relative path
    val mixed = "conf.d/x.conf text/html application/json example.com/foo ipconfig /all"
    typeKeys("echo $mixed\n")
    var mixedAt: Pair<java.awt.Point, Boolean>? = null
    waitUntil(6_000) { mixedAt = sw2 { g.terminal!!.rowPointForTest(mixed, 2) }; mixedAt?.second == true }
    ck("plain text: 'conf.d/x.conf' links (positive control)", mixedAt?.second == true)
    for (word in listOf("text/html", "application/json", "example.com/foo", "/all")) {
        val col = mixed.indexOf(word) + 1
        ck("plain text: '$word' stays plain", sw2 { g.terminal!!.rowPointForTest(mixed, col) }?.second == false)
    }

    // ---- right-click (Paste mode) → Copy path: the folder from when the line was printed
    sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(rightClick = com.lulabs.consolu.desktop.term.TerminalPrefs.RIGHT_PASTE) } }
    try {
        val rel = printed("src/main.c:7")
        typeKeys("cd /pl/var\n")
        ck("right-click: the shell moved on (${g.shellCwd})", waitUntil(4_000) { g.shellCwd == "/pl/var" })
        if (rel != null) {
            setClip("")
            move(rel); press(InputEvent.BUTTON3_DOWN_MASK)
            val copy = swingMenuItem(tr("termx.path.copy"))
            ck("right-click: the path menu shows Copy path", copy != null)
            if (copy != null) { move(copy); press(InputEvent.BUTTON1_DOWN_MASK) }
            ck("right-click: Copy path gives the folder it was printed in (${clip()})", waitUntil(4_000) { clip() == "/pl/src/main.c" })
            ck("negative control: … not the shell's folder now", clip() != "/pl/var/src/main.c")
        }
    } finally {
        sw { com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(rightClick = com.lulabs.consolu.desktop.term.TerminalPrefs.RIGHT_MENU) } }
    }
    typeKeys("cd /pl\n")
    waitUntil(4_000) { g.shellCwd == "/pl" }

    // ---- a path wrapped onto two rows is one link on both
    val cols = sw2 { g.terminal!!.bufferSize().width }
    val sb = StringBuilder("/pl/nope")
    while (sb.length < cols + 12) sb.append("/folder-").append(sb.length)
    val long = sb.append("/wrapped.log").toString()
    setClip("echo $long")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_V); chord(KeyEvent.VK_ENTER)
    var rows: List<Pair<java.awt.Point, Any?>> = emptyList()
    waitUntil(6_000) { rows = sw2 { g.terminal!!.wrappedRowsForTest(long) }; rows.size >= 2 && rows.all { it.second != null } }
    ck("wrapped path: printed on ${rows.size} rows, each one a link (cols=$cols)", rows.size >= 2 && rows.all { it.second != null })
    ck("wrapped path: … the same link on every row", rows.map { it.second }.distinct().size == 1)
    ck("wrapped path: … standing for the whole path", sw2 { g.terminal!!.pathOfForTest(rows.firstOrNull()?.second) } == long)
    if (rows.size >= 2) {
        sw { app.toast("") }
        ctrlClick(rows[1].first)
        ck("wrapped path: Ctrl+click on the second row asks for the whole path (${app.snack})",
            waitUntil(6_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("termx.path.missing", long) })
        shot(w, File(out, "67-wrapped-path.png"), 200)
    }

    // ---- nested ssh: paths printed on another machine say so
    val nginxLog = "/pl/var/log/nginx/error.log"
    typeKeys("ssh quiet.example.com\n")
    ck("nested: the inner shell is up", waitUntil(5_000) { screenOf(g).lines().any { it.trimEnd() == "quiet.example.com$" } })
    ck("nested: the tab knows it's on another machine (${g.terminal!!.nested.away()})", waitUntil(3_000) { g.terminal!!.nested.away() == "quiet.example.com" })
    val away = printed(nginxLog, "nested")
    if (away != null) {
        sw { app.toast("") }
        ctrlClick(away)
        val want = com.lulabs.consolu.desktop.i18n.tr("termx.path.elsewhere", "quiet.example.com", here)
        ck("nested: Ctrl+click says the path is on the other machine (${app.snack})", waitUntil(6_000) { app.snack == want })
        ck("nested: … with Open anyway (${app.snackActionLabel})", app.snackActionLabel == com.lulabs.consolu.desktop.i18n.tr("termx.path.open_here", here))
        ck("negative control: … nothing opened", sw2 { engine.editors.open.isEmpty() })
        shot(w, File(out, "68-nested-path.png"), 200)
        sw { app.snackClicked() }
        ck("nested: Open anyway opens this server's file", waitUntil(10_000) { editorFor(nginxLog) })
        closeEditors()
    }
    typeKeys("exit\n")
    ck("nested: back home after exit", waitUntil(5_000) { g.terminal!!.nested.away() == null })
    val back = printed(nginxLog, "nested")
    if (back != null) {
        ctrlClick(back)
        ck("nested: after exit Ctrl+click opens the file again", waitUntil(10_000) { editorFor(nginxLog) })
        closeEditors()
    }
    typeKeys("nest box.example.com\n")
    ck("nested: a folder report from another machine is enough (${g.terminal!!.nested.away()})", waitUntil(5_000) { g.terminal!!.nested.away() == "box.example.com" })
    ck("nested: … and doesn't move the tab's folder (${g.shellCwd})", g.shellCwd == "/pl")
    val boxed = printed(nginxLog, "nested")
    if (boxed != null) {
        sw { app.toast("") }
        ctrlClick(boxed)
        ck("nested: Ctrl+click there says so too (${app.snack})", waitUntil(6_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("termx.path.elsewhere", "box.example.com", here) })
        ck("negative control: … nothing opened", sw2 { engine.editors.open.isEmpty() })
    }
    typeKeys("exit\n")
    ck("nested: home again", waitUntil(5_000) { g.terminal!!.nested.away() == null && screenOf(g).contains("Connection to box.example.com closed.") })

    // ---- 1.16.0 review: the tab's own shell never reported a folder, then `ssh x`, and x reports: x isn't home
    homeReports = false
    try {
        sw { g.cwdHost = null } // as on a tab whose shell has no setup lines
        typeKeys("ssh box2.example.com\n")
        ck("nested, home without reports: the inner shell is up", waitUntil(5_000) { screenOf(g).lines().any { it.trimEnd() == "box2.example.com$" } })
        val boxed2 = printed(nginxLog, "nested")
        if (boxed2 != null) {
            sw { app.toast("") }
            ctrlClick(boxed2)
            ck("nested, home without reports: Ctrl+click says the path is on box2 (${app.snack})",
                waitUntil(6_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("termx.path.elsewhere", "box2.example.com", here) })
            ck("negative control: … nothing opened", sw2 { engine.editors.open.isEmpty() })
        }
        ck("nested, home without reports: box2's report wasn't taken for home (${g.cwdHost}, ${g.terminal!!.nested.away()})",
            g.cwdHost == null && g.terminal!!.nested.away() == "box2.example.com")
        typeKeys("exit\n")
        ck("nested, home without reports: home again", waitUntil(5_000) { g.terminal!!.nested.away() == null })
    } finally { homeReports = true }
    typeKeys("cd /pl\n")
    ck("nested: the home shell reports again (${g.cwdHost})", waitUntil(5_000) { g.cwdHost != null && g.shellCwd == "/pl" })

    // ---- 1.16.0 review: an ssh that ended without a word leaves the guess stuck: "I'm back on …" clears it
    typeKeys("ssh -q gone.example.com\n")
    ck("nested: a quiet ssh still counts as away (${g.terminal!!.nested.away()})", waitUntil(3_000) { g.terminal!!.nested.away() == "gone.example.com" })
    val stuck = printed(nginxLog, "nested")
    if (stuck != null) {
        sw { app.toast("") }
        UiProbe.rects.remove("snack-action"); UiProbe.rects.remove("snack-action2")
        ctrlClick(stuck)
        ck("nested: the notice offers I'm back (${app.snackActionLabel2})", waitUntil(6_000) {
            app.snack == com.lulabs.consolu.desktop.i18n.tr("termx.path.elsewhere", "gone.example.com", here) &&
                app.snackActionLabel2 == com.lulabs.consolu.desktop.i18n.tr("termx.path.back_on", here) })
        ck("nested: … both buttons inside the window", waitUntil(3_000) { UiProbe.rects["snack-action"] != null && UiProbe.rects["snack-action2"] != null } &&
            inside(w, "snack-action") && inside(w, "snack-action2"))
        shot(w, File(out, "68b-nested-back.png"), 200)
        // 1.18.0: the notice slides in; click once its button has stopped moving, again if the click landed mid-slide
        steadyRect("snack-action2")
        clickUntil(w, "snack-action2", 8_000) { g.terminal!!.nested.away() == null }
        ck("nested: I'm back clears it (${g.terminal!!.nested.away()})", waitUntil(4_000) { g.terminal!!.nested.away() == null })
        ck("nested: … and opens this server's file", waitUntil(10_000) { editorFor(nginxLog) })
        closeEditors()
    }

    // ---- Open in default app: the server already holds this save; a save keeping size and time
    val remote = File(root, "oa16/b.txt").apply { parentFile.mkdirs(); writeText("v1\n") }
    val opened = java.util.concurrent.atomic.AtomicReference<File?>(null)
    com.lulabs.consolu.desktop.platform.Platform.openFileHook = { f -> opened.set(f); true }
    try {
        sw { if (g.panel.name != "FILES") engine.toggleFiles() }
        waitUntil(6_000) { cwd().isNotEmpty() }
        sw { g.sftp!!.cd("/oa16") }
        ck("open in app: the folder lists the file", waitUntil(6_000) { cwd() == "/oa16" && UiProbe.rects["file-menu:b.txt"] != null })
        UiProbe.rects.remove("file-open-app:b.txt")
        clickUntil(w, "file-menu:b.txt") { UiProbe.rects["file-open-app:b.txt"] != null }
        click(w, "file-open-app:b.txt")
        ck("open in app: the copy is opened (${opened.get()})", waitUntil(10_000) { opened.get()?.name == "b.txt" })
        val local = opened.get()
        if (local != null) {
            fun ups() = g.sftp!!.transfers.count { it.dir == com.lulabs.consolu.desktop.sftp.SftpSession.Dir.UP }
            // the server got exactly this save already (as when our upload landed just as the connection dropped)
            remote.writeText("same on both\n"); remote.setLastModified(System.currentTimeMillis() + 3_000)
            val remoteTime = remote.lastModified()
            local.writeText("same on both\n"); local.setLastModified(System.currentTimeMillis() + 4_000)
            ck("open in app: a save the server already holds isn't a conflict (${app.snack})",
                waitUntil(12_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.already", "b.txt") })
            ck("negative control: … nothing uploaded, the server's copy untouched", ups() == 0 && remote.lastModified() == remoteTime)
            // a save that keeps both size and time (a same-length edit inside the file system's time step)
            local.writeText("v2 aaaa\n"); local.setLastModified(System.currentTimeMillis() + 6_000)
            ck("open in app: a save uploads (${remote.readText().trim()})", waitUntil(12_000) { remote.readText() == "v2 aaaa\n" })
            ck("open in app: … and it says so", waitUntil(4_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.sent", "b.txt") })
            waitUntil(8_000) { !(g.sftp!!.openedFiles().firstOrNull()?.let { it.pending() } ?: true) }
            val t = local.lastModified()
            local.writeText("v2 bbbb\n"); local.setLastModified(t)
            ck("open in app: a same-size same-time save is still sent (${remote.readText().trim()})", waitUntil(12_000) { remote.readText() == "v2 bbbb\n" })
            ck("open in app: … two uploads in all (${ups()})", waitUntil(4_000) { ups() == 2 })
        }
    } finally { com.lulabs.consolu.desktop.platform.Platform.openFileHook = null }

    // ---- pinned folders
    val host = g.sftp!!.hostId
    sw { g.sftp!!.cd("/pl/var/log") }
    ck("pins: Files is at /pl/var/log", waitUntil(6_000) { cwd() == "/pl/var/log" })
    UiProbe.rects.remove("files-pin-toggle")
    clickUntil(w, "files-pins") { UiProbe.rects["files-pin-toggle"] != null }
    ck("pins: the pin menu offers Pin this folder, inside the window", UiProbe.rects["files-pin-toggle"] != null && inside(w, "files-pin-toggle"))
    shot(w, File(out, "69-pins-empty.png"), 200)
    click(w, "files-pin-toggle")
    ck("pins: the folder is pinned (${UiProbe.texts["files-pins"]})", waitUntil(4_000) { UiProbe.texts["files-pins"] == "/pl/var/log" })
    ck("pins: … kept for this host on disk", com.lulabs.consolu.desktop.sftp.FilesPrefs(prefs.file).pinsFor(host) == listOf("/pl/var/log"))
    sw { g.sftp!!.cd("/") }
    ck("pins: browsed away", waitUntil(6_000) { cwd() == "/" })
    UiProbe.rects.remove("files-pin:/pl/var/log")
    clickUntil(w, "files-pins") { UiProbe.rects["files-pin:/pl/var/log"] != null }
    shot(w, File(out, "70-pins-menu.png"), 200)
    click(w, "files-pin:/pl/var/log")
    ck("pins: one click goes back (${cwd()})", waitUntil(6_000) { cwd() == "/pl/var/log" })
    ck("negative control: another host has no pins", com.lulabs.consolu.desktop.sftp.FilesPrefs(prefs.file).pinsFor(host + "-other").isEmpty())
    UiProbe.rects.remove("files-pin-toggle")
    clickUntil(w, "files-pins") { UiProbe.rects["files-pin-toggle"] != null }
    click(w, "files-pin-toggle")
    ck("pins: unpinned again (${UiProbe.texts["files-pins"]})", waitUntil(4_000) { UiProbe.texts["files-pins"] == "" } && prefs.pinsFor(host).isEmpty())

    // ---- Traditional Chinese, word for word
    sw { app.setLanguage("zh_TW") }
    val z = { k: String, a: Array<Any> -> com.lulabs.consolu.desktop.i18n.tr(k, *a) }
    ck("[zh_TW] 1.16 strings read as written",
        z("termx.path.elsewhere", arrayOf("db", "web")) == "這個路徑在 db 上，不在 web。" && z("termx.path.open_here", arrayOf("web")) == "仍要在 web 開啟" &&
            z("termx.path.back_on", arrayOf("web")) == "我已回到 web" &&
            z("ui.sftp.pins.dropped", arrayOf("/srv/1", 20)) == "已釘選。最多只能釘選 20 個，所以取消了最早的 /srv/1。" &&
            z("sftp.open_app.already", arrayOf("a.txt")) == "伺服器上的 a.txt 已經和你的存檔相同。" &&
            tr("ui.sftp.pins") == "釘選的資料夾" && tr("ui.sftp.pin") == "釘選這個資料夾" && tr("ui.sftp.unpin") == "取消釘選這個資料夾" &&
            tr("wn.pins") == "「檔案」可以釘選資料夾" && tr("wn.pathsmart") == "路徑連結更準確")
    UiProbe.rects.remove("files-pin-toggle")
    clickUntil(w, "files-pins") { UiProbe.rects["files-pin-toggle"] != null }
    shot(w, File(out, "71-pins-zh.png"), 200)
    robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE)
    sw { app.setLanguage("en"); app.toast("") }
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
}

/**
 * 1.17.0: Connect all on a host group's header (one tab per host, a host with a tab keeps it, a big group asks first,
 * Traditional Chinese), and a deleted host's pinned folders going with it.
 */
private fun batch117Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    val tr = { k: String -> com.lulabs.consolu.desktop.i18n.tr(k) }
    val gc = com.lulabs.consolu.desktop.ui.hosts.GroupConnect
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
    val ci = sw2 { app.stores.hosts.all().filter { it.group == "CI" } }
    ck("group: the CI group has a few hosts (${ci.size})", ci.size in 2..gc.ASK_OVER)
    // one of them open already: Connect all gives it back, it doesn't open a second tab
    sw { app.connect(lab) }
    val first = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("group: lab connects first", waitUntil(40_000) { live(first) })
    UiProbe.rects.remove("group-connect:CI")
    sw { app.nav = Nav.HOSTS }
    ck("group: the header has Connect all", waitUntil(6_000) { UiProbe.rects["group-connect:CI"] != null } && steadyRect("group-connect:CI") != null)
    shot(w, File(out, "72-group-connect.png"), 200)
    sw { app.toast("") }
    ck("group: one click opens the rest", clickUntil(w, "group-connect:CI", 4_000) { engine.tabObjects.size >= ci.size })
    val tabs = sw2 { engine.tabObjects.filter { it.originHostId == null } }
    ck("group: one tab per host (${tabs.map { it.host.name }})", ci.all { h -> tabs.count { it.host.id == h.id } == 1 } && tabs.size == ci.size)
    ck("group: lab kept its tab", tabs.firstOrNull { it.host.id == lab.id } === first)
    ck("group: the window shows the sessions", sw2 { app.nav } == Nav.SESSIONS)
    // 1.18.0: the first host's own tab shows, and the notice counts the tabs that really opened
    val firstShown = UiProbe.texts["hosts-shown"].orEmpty().split('|').firstNotNullOfOrNull { n -> ci.firstOrNull { it.displayName == n } }
    ck("group: the first host's own tab shows (${firstShown?.name})", firstShown != null && waitUntil(4_000) { sw2 { engine.activeId } == sw2 { engine.primaryTab(firstShown.id) } })
    val want = gc.message("CI", ci.size, ci.size - 1)
    ck("group: the notice counts what opened ($want / ${app.snack})", waitUntil(4_000) { app.snack == want })
    ck("group: every host connects (jump host included)", waitUntil(60_000) { engine.tabObjects.filter { it.originHostId == null }.all { live(it) } })
    shot(w, File(out, "73-group-connected.png"), 400)
    // again: nothing new, and it says so
    UiProbe.rects.remove("group-connect:CI")
    sw { app.toast(""); app.nav = Nav.HOSTS }
    waitUntil(6_000) { UiProbe.rects["group-connect:CI"] != null }; steadyRect("group-connect:CI")
    val all = gc.message("CI", ci.size, 0)
    ck("group: a second click says they're all open ($all)", clickUntil(w, "group-connect:CI", 4_000) { app.snack == all })
    ck("group: … and opens nothing new", sw2 { engine.tabObjects.count { it.originHostId == null } } == ci.size)
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // a big group asks first; Cancel opens nothing (the hosts point nowhere: nothing should dial them)
    val now = System.currentTimeMillis()
    val big = (1..gc.ASK_OVER + 1).map { i ->
        app.stores.hosts.save(lab.copy(id = newId(), name = "web-$i", hostname = "192.0.2.$i", group = "Web", createdAt = now, updatedAt = now, forwards = emptyList()))
    }
    for (lang in listOf("en", "zh_TW")) {
        UiProbe.rects.remove("group-connect:Web")
        sw { app.setLanguage(lang); app.toast(""); app.nav = Nav.HOSTS }
        UiProbe.texts.remove("group-connect-ask"); UiProbe.rects.remove("confirm-cancel")
        val shown = waitUntil(6_000) { UiProbe.rects["group-connect:Web"] != null }
        if (shown) { at(w, "group:CI")?.let { reveal(w, "group-connect:Web", it) }; steadyRect("group-connect:Web") }
        ck("[$lang] group: the big group has Connect all", shown && clickUntil(w, "group-connect:Web", 4_000) { UiProbe.texts["group-connect-ask"] != null })
        val body = UiProbe.texts["group-connect-ask"].orEmpty()
        ck("[$lang] group: it asks first, with the count ($body)", body == com.lulabs.consolu.desktop.i18n.tr("hosts.group.ask.body", big.size, "Web") &&
            (lang == "en" || body.any { it.code > 0x2E80 }))
        ck("[$lang] group: nothing opens while it asks", engine.tabObjects.isEmpty() && sw2 { app.modals.size } == 1)
        waitUntil(4_000) { UiProbe.rects["confirm-cancel"] != null }; steadyRect("confirm-cancel")
        if (lang == "zh_TW") shot(w, File(out, "74-group-ask-zh.png"), 300)
        ck("[$lang] group: Cancel closes the question", clickUntil(w, "confirm-cancel", 3_000) { sw2 { app.modals.isEmpty() } })
        Thread.sleep(300)
        ck("[$lang] group: … and opens nothing", engine.tabObjects.isEmpty())
    }
    ck("[zh_TW] group: Connect all is in Chinese", com.lulabs.consolu.desktop.i18n.tr("hosts.group.connect_all", 3, "CI").any { it.code > 0x2E80 })
    sw { app.setLanguage("en"); app.toast("") }

    // leftover from 1.16: deleting a host takes its pinned folders with it
    val pins = com.lulabs.consolu.desktop.sftp.FilesPrefs.get()
    val gone = big.first()
    sw { pins.togglePin(gone.id, "/var/log"); pins.togglePin(big[1].id, "/srv") }
    ck("pins: the host has a pin", pins.pinsFor(gone.id) == listOf("/var/log"))
    UiProbe.rects.remove("confirm-ok")
    sw { com.lulabs.consolu.desktop.ui.hosts.deleteHost(app, app.stores.hosts.get(gone.id)!!) }
    ck("pins: delete asks", waitUntil(4_000) { UiProbe.rects["confirm-ok"] != null } && steadyRect("confirm-ok") != null)
    ck("pins: Delete removes the host", clickUntil(w, "confirm-ok", 3_000) { app.stores.hosts.get(gone.id) == null })
    ck("pins: … and its pinned folders", waitUntil(3_000) { pins.pinsFor(gone.id).isEmpty() })
    ck("pins: other hosts keep theirs", pins.pinsFor(big[1].id) == listOf("/srv"))
    sw { pins.togglePin(big[1].id, "/srv") }
    for (h in big.drop(1)) app.stores.hosts.remove(h.id)
    sw { app.toast(""); app.nav = Nav.SESSIONS }
}

/** The point at [fx] of probe [name]'s width (0.75 = the right-hand choice of a two-way switch), in screen pixels. */
private fun atFrac(w0: java.awt.Window, name: String, fx: Double): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val w = probeWin(w0)
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height / 2.0) / s).toInt())
}

/**
 * 1.18.0: Connect all on a group a search narrowed (the header counts the hosts shown, its button names the group, and
 * it opens exactly those), hosts behind one new jump host asking for its key once, hosts that need a password taking
 * turns, and error / warning words coloured in the output (on screen, in the scrollback, and off in Settings).
 */
private fun batch118Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    val trA = { k: String, a: List<Any> -> com.lulabs.consolu.desktop.i18n.tr(k, *a.toTypedArray()) }
    val gc = com.lulabs.consolu.desktop.ui.hosts.GroupConnect
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    closeAll()
    val now = System.currentTimeMillis()
    val base = app.stores.hosts.get(lab.id)!!.copy(forwards = emptyList(), startupCommand = "")
    val made = ArrayList<Host>()
    fun host(name: String, group: String, change: (Host) -> Host = { it }) =
        app.stores.hosts.save(change(base.copy(id = newId(), name = name, group = group, createdAt = now, updatedAt = now))).also { made.add(it) }
    try {
        // ---- a search narrows a group: its header counts the hosts shown and Connect all opens just those
        host("lab-a", "Stage"); host("lab-b", "Stage"); host("web-c", "Stage")
        for (lang in listOf("en", "zh_TW")) {
            closeAll()
            UiProbe.rects.remove("hosts-search"); UiProbe.rects.remove("group-connect:Stage")
            sw { app.setLanguage(lang); app.toast(""); app.nav = Nav.HOSTS }
            ck("[$lang] narrowed group: the search box shows", waitUntil(5_000) { UiProbe.rects["hosts-search"] != null } && steadyRect("hosts-search") != null)
            clickUntil(w, "hosts-search") { true }
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); typeKeys("lab")
            val shown = waitUntil(4_000) { UiProbe.texts["hosts-shown"].orEmpty().split('|').let { l -> "lab-a" in l && "lab-b" in l && "web-c" !in l } }
            ck("[$lang] narrowed group: \"lab\" shows lab-a and lab-b, not web-c (${UiProbe.texts["hosts-shown"]})", shown)
            ck("[$lang] narrowed group: the header counts 2 (${UiProbe.texts["group-count:Stage"]})", waitUntil(3_000) { UiProbe.texts["group-count:Stage"] == "2" })
            val label = UiProbe.texts["group-connect:Stage".replace("connect:", "connect-label:")].orEmpty()
            ck("[$lang] narrowed group: the button says what it opens ($label)", label == trA("hosts.group.connect_all", listOf(2, "Stage")) &&
                label.contains("Stage") && label.contains("2") && (lang == "en" || label.any { it.code > 0x2E80 }))
            ck("[$lang] narrowed group: Connect all shows", waitUntil(4_000) { UiProbe.rects["group-connect:Stage"] != null } && steadyRect("group-connect:Stage") != null)
            if (lang == "zh_TW") shot(w, File(out, "75-group-narrowed-zh.png"), 200)
            UiProbe.texts.remove("group-connect-ask")
            ck("[$lang] narrowed group: one click opens the two", clickUntil(w, "group-connect:Stage", 4_000) { engine.tabObjects.size >= 2 })
            waitUntil(1_000) { engine.tabObjects.size > 2 }
            val names = sw2 { engine.tabObjects.map { it.host.name } }
            ck("[$lang] narrowed group: exactly lab-a and lab-b ($names)", names.sorted() == listOf("lab-a", "lab-b"))
            ck("[$lang] narrowed group: nothing asked first", UiProbe.texts["group-connect-ask"] == null && sw2 { app.modals.isEmpty() })
            val want = gc.message("Stage", 2, 2)
            ck("[$lang] narrowed group: the notice counts 2 ($want / ${app.snack})", waitUntil(4_000) { app.snack == want })
            ck("[$lang] narrowed group: both connect", waitUntil(40_000) { engine.tabObjects.all { live(it) } })
        }
        sw { app.setLanguage("en"); app.toast("") }
        closeAll()

        // ---- two hosts behind a jump host whose key is new: one Trust answers both (in 繁體中文)
        val gate = app.stores.hosts.all().first { it.name == "gate" && it.group == "CI" }
        val inner = app.stores.hosts.all().first { it.name == "inner" && it.group == "CI" }
        val gateId = com.lulabs.consolu.core.model.KnownHost.idFor(gate)
        val autoWas = engine.prompts.auto
        try {
            engine.prompts.auto = null
            ck("jump key once: gate's key is forgotten", app.stores.knownHosts.forget(gateId) || app.stores.knownHosts.all().none { it.id == gateId })
            for (i in 1..2) host("behind-$i", "Behind") { inner.copy(id = it.id, name = it.name, group = it.group, createdAt = now, updatedAt = now, forwards = emptyList(), startupCommand = "") }
            UiProbe.rects.remove("group-connect:Behind")
            sw { app.setLanguage("zh_TW"); app.toast(""); app.nav = Nav.HOSTS }
            val shown = waitUntil(6_000) { UiProbe.rects["group-connect:Behind"] != null }
            if (shown) { at(w, "group:CI")?.let { reveal(w, "group-connect:Behind", it) }; steadyRect("group-connect:Behind") }
            ck("[zh_TW] jump key once: Connect all opens both", shown && clickUntil(w, "group-connect:Behind", 4_000) { engine.tabObjects.size >= 2 })
            fun keyAsks() = sw2 { engine.prompts.pending.count { it is Prompt.HostKey && !it.isDone } }
            ck("[zh_TW] jump key once: both ask for gate's key (${keyAsks()})", waitUntil(40_000) { keyAsks() == 2 })
            // the question is a dialog window of its own; its button's spot is reported inside that window
            val dlg = askDialog()
            // the button's spot is only reported when it's laid out: drop any earlier question's spot and lay this
            // dialog out again (one pixel taller) so it reports its own
            UiProbe.rects.remove("prompt-ok")
            if (dlg != null) sw { dlg.setSize(dlg.width, dlg.height + 1); dlg.validate() }
            ck("[zh_TW] jump key once: the key question shows", dlg != null && waitUntil(8_000) { UiProbe.rects["prompt-ok"] != null } && steadyRect("prompt-ok") != null)
            shot(w, File(out, "76-jump-key-once-zh.png"), 200)
            val trusted = dlg != null && clickUntil(dlg, "prompt-ok", 4_000) { keyAsks() == 0 }
            ck("[zh_TW] jump key once: one Trust answers both (${keyAsks()} left; ${(dlg as? java.awt.Dialog)?.title}, ${UiProbe.rects["prompt-ok"]}, ${dlg?.let { at(it, "prompt-ok") }})", trusted)
            ck("[zh_TW] jump key once: both connect", waitUntil(40_000) { engine.tabObjects.size == 2 && engine.tabObjects.all { live(it) } })
            ck("[zh_TW] jump key once: … without asking again", sw2 { engine.prompts.pending.none { !it.isDone } })
            ck("[zh_TW] jump key once: gate's key is saved", app.stores.knownHosts.all().any { it.id == gateId })
        } finally { engine.prompts.auto = autoWas }
        sw { app.setLanguage("en"); app.toast("") }
        closeAll()

        // ---- hosts that need a password take turns: the second dials once the first was answered
        val pw1 = host("pw-1", "Pw") { it.copy(auth = HostAuth.Password("ci-none-" + newId())) }
        val pw2 = host("pw-2", "Pw") { it.copy(auth = HostAuth.Password("ci-none-" + newId())) }
        UiProbe.rects.remove("group-connect:Pw")
        sw { app.toast(""); app.nav = Nav.HOSTS }
        val shownPw = waitUntil(6_000) { UiProbe.rects["group-connect:Pw"] != null }
        if (shownPw) { at(w, "group:CI")?.let { reveal(w, "group-connect:Pw", it) }; steadyRect("group-connect:Pw") }
        ck("password turns: Connect all opens both tabs", shownPw && clickUntil(w, "group-connect:Pw", 4_000) { engine.tabObjects.size >= 2 })
        val t1 = engine.tabObjects.firstOrNull { it.host.id == pw1.id }
        val t2 = engine.tabObjects.firstOrNull { it.host.id == pw2.id }
        fun asking(t: Tab?) = sw2 { engine.prompts.pending.any { p -> (p is Prompt.Password || p is Prompt.KeyboardInteractive) && !p.isDone && p.session.id == t?.sessionId } }
        ck("password turns: pw-1 asks", waitUntil(40_000) { asking(t1) })
        ck("password turns: pw-2 waits its turn, shown as connecting", t2 != null && sw2 { t2.sessionId == null && t2.pending && t2.state == TabState.CONNECTING })
        ck("password turns: the password question shows", askDialog() != null)
        shot(w, File(out, "77-password-turns.png"), 200)
        typeKeys(CI_PASSWORD + "\n")
        ck("password turns: pw-1 signs in", waitUntil(40_000) { live(t1) })
        ck("password turns: then pw-2 dials and asks", waitUntil(10_000) { t2?.sessionId != null } && waitUntil(40_000) { asking(t2) })
        ck("password turns: pw-2's question shows", askDialog() != null)
        typeKeys(CI_PASSWORD + "\n")
        ck("password turns: pw-2 signs in", waitUntil(40_000) { live(t2) })
        ck("password turns: nothing else asks", sw2 { engine.prompts.pending.none { !it.isDone } })
        // Connect all again after both dropped (the usual retry): they take turns again instead of both dialling
        sw { engine.disconnect(t1!!.id); engine.disconnect(t2!!.id) }
        ck("password retry: both tabs dropped", waitUntil(20_000) { sw2 { t1?.state == TabState.DISCONNECTED && t2?.state == TabState.DISCONNECTED } })
        fun dbg() = sw2 { listOf(t1, t2).joinToString("; ") { t -> "${t?.host?.displayName} state=${t?.state} sid=${t?.sessionId} info=${t?.info?.state} pending=${t?.pending}/${t?.waitingTurn}" } + " | prompts=" + engine.prompts.pending.filter { !it.isDone }.joinToString { "${it::class.simpleName}@${it.session.id}" } + " | tabs=${engine.tabObjects.size}" }
        UiProbe.rects.remove("group-connect:Pw")
        sw { app.toast(""); app.nav = Nav.HOSTS }
        val shownPw2 = waitUntil(6_000) { UiProbe.rects["group-connect:Pw"] != null }
        if (shownPw2) { at(w, "group:CI")?.let { reveal(w, "group-connect:Pw", it) }; steadyRect("group-connect:Pw") }
        ck("password retry: Connect all again", shownPw2 && clickUntil(w, "group-connect:Pw", 4_000) { sw2 { t1?.state == TabState.CONNECTING && t2?.state == TabState.CONNECTING } })
        // the group lists hosts by last use now, so either may go first: one asks, the other waits on its own tab
        ck("password retry: one host asks (${dbg()})", waitUntil(40_000) { asking(t1) || asking(t2) })
        val (first, second) = if (asking(t1)) t1 to t2 else t2 to t1
        ck("password retry: the other waits its turn, same tab, shown as connecting (${dbg()})", sw2 { engine.tabObjects.count { it.host.id == second?.host?.id } == 1 && second!!.pending && second.waitingTurn && second.state == TabState.CONNECTING } && !asking(second))
        typeKeys(CI_PASSWORD + "\n")
        ck("password retry: the first signs in", waitUntil(40_000) { live(first) })
        ck("password retry: then the other asks (${dbg()})", waitUntil(40_000) { asking(second) })
        typeKeys(CI_PASSWORD + "\n")
        ck("password retry: the other signs in", waitUntil(40_000) { live(second) })
        closeAll()
    } finally {
        sw { app.setLanguage("en"); app.toast("") }
        for (h in made) app.stores.hosts.remove(h.id)
    }

    // ---- error and warning words stand out in the output
    sw { app.connect(lab); app.nav = Nav.SESSIONS }
    val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
    ck("highlight: tab connects", waitUntil(40_000) { live(t) })
    val hl = t?.terminal?.highlights
    fun marked() = hl?.marked().orEmpty()
    fun wordsOf(line: String) = marked().filter { it.first == line }.map { it.second }
    val bad = "build failed with 3 errors and 0 warnings"
    val fine = "tail error.log"
    sw { t?.terminal?.type("echo $bad\r") }
    ck("highlight: failed is coloured, not the 0 warnings (${marked()})", waitUntil(5_000) { wordsOf(bad) == listOf(listOf("failed")) })
    sw { t?.terminal?.type("echo $fine\r") }
    waitUntil(5_000) { lines(t, fine) >= 1 }
    ck("negative control: error.log is a file name, not an error", settled(t, 400, 5_000) && wordsOf(fine).all { it.isEmpty() })
    // what is on screen, not just what was asked for: red on the output line's word, none on the error.log line
    fun redOn(text: String): Int {
        val at = sw2 { t?.terminal?.rowPointForTest(text) }?.first ?: return -1
        val img = robot.createScreenCapture(Rectangle(at.x - 30, at.y - 4, (text.length * 14 * scale(w)).toInt() + 30, 8))
        var n = 0
        for (x in 0 until img.width) for (y in 0 until img.height) {
            val c = java.awt.Color(img.getRGB(x, y)); if (c.red > 150 && c.green < 120 && c.blue < 120) n++
        }
        return n
    }
    var red = 0
    ck("highlight: the word is drawn in red on screen (${red} px)", waitUntil(5_000) { red = redOn(bad); red >= 10 })
    ck("negative control: nothing red on the error.log line (${redOn(fine)} px)", redOn(fine) == 0)
    shot(w, File(out, "78-highlight.png"), 200)
    // pushed into the scrollback: still coloured
    sw { t?.terminal?.type("rows 80\r") }
    ck("highlight: the output scrolls on", waitUntil(10_000) { lines(t, "row 80") == 1 })
    ck("highlight: … and the line in the scrollback keeps its colour", waitUntil(5_000) { wordsOf(bad) == listOf(listOf("failed")) })
    // the switch in Settings → Terminal, in both languages
    val mid = content(w).let { java.awt.Point(it.x + it.width * 2 / 3, it.y + it.height / 2) }
    for (lang in listOf("en", "zh_TW")) {
        UiProbe.rects.remove("set-highlight-words")
        sw { app.setLanguage(lang); app.toast(""); app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.TERMINAL }
        ck("[$lang] highlight: the switch shows", waitUntil(5_000) { UiProbe.rects["set-highlight-words"] != null })
        reveal(w, "set-highlight-words", mid)
        ck("[$lang] highlight: … inside the window", steadyRect("set-highlight-words") != null && inside(w, "set-highlight-words"))
        val label = com.lulabs.consolu.desktop.i18n.tr("set.highlight_words")
        ck("[$lang] highlight: its label reads right ($label)", if (lang == "en") label == "Colour error and warning words in the output" else label == "為輸出中的錯誤和警告字詞上色")
        if (lang == "zh_TW") shot(w, File(out, "79-highlight-setting-zh.png"), 200)
        // Off (the right-hand choice)
        var off = false
        for (i in 1..3) {
            atFrac(w, "set-highlight-words", 0.75)?.let { p -> move(java.awt.Point(p.x + 30, p.y + 30)); move(p); press(InputEvent.BUTTON1_DOWN_MASK) }
            if (waitUntil(2_000) { !com.lulabs.consolu.desktop.term.TerminalPrefs.get().values.highlightWords }) { off = true; break }
        }
        ck("[$lang] highlight: Off turns it off", off)
        ck("[$lang] highlight: … and the colours go", waitUntil(5_000) { marked().isEmpty() })
        var on = false
        for (i in 1..3) {
            atFrac(w, "set-highlight-words", 0.25)?.let { p -> move(java.awt.Point(p.x + 30, p.y + 30)); move(p); press(InputEvent.BUTTON1_DOWN_MASK) }
            if (waitUntil(2_000) { com.lulabs.consolu.desktop.term.TerminalPrefs.get().values.highlightWords }) { on = true; break }
        }
        ck("[$lang] highlight: On brings it back", on)
        ck("[$lang] highlight: … with the line in the scrollback coloured again", waitUntil(5_000) { wordsOf(bad) == listOf(listOf("failed")) })
    }
    sw { app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
    closeAll()
}

/**
 * 1.19.0: what you type is never coloured (a finished command line, and text at the prompt before Enter), nor a Chinese
 * "no errors" line; and a server's localhost address Ctrl+clicked in the terminal opens through a port forward.
 */
private fun batch119Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, echoPort: Int) {
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    closeAll()
    markOutput = true
    try {
        sw { app.setLanguage("en"); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
        val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
        ck("calmer colours: tab connects", waitUntil(40_000) { live(t) })
        val hl = t?.terminal?.highlights
        fun marked() = hl?.marked().orEmpty()
        fun wordsOf(line: String) = marked().filter { it.first == line }.map { it.second }
        // ---- a command you ran: its output is coloured, the command line itself isn't
        val bad = "build failed with 2 errors"
        sw { t?.terminal?.type("echo $bad\r") }
        ck("typed command: the output's failed is coloured (${marked()})", waitUntil(5_000) { wordsOf(bad) == listOf(listOf("failed")) })
        ck("typed command: the command line \"$ echo $bad\" isn't (${marked()})", settled(t, 400, 5_000) && wordsOf("$ echo $bad").isEmpty())
        // ---- text at the prompt, no Enter yet
        val typing = "git commit -m fix error"
        sw { t?.terminal?.type(typing) }
        ck("typing: the text shows at the prompt", waitUntil(5_000) { screenOf(t).lines().any { it.trimEnd() == "$ $typing" } })
        ck("typing: nothing on that line is coloured (${marked()})", settled(t, 400, 5_000) && wordsOf("$ $typing").isEmpty())
        shot(w, File(out, "80-typed-not-coloured.png"), 200)
        sw { t?.terminal?.type("\u007f".repeat(typing.length)) }
        ck("typing: cleared again", waitUntil(5_000) { screenOf(t).lines().none { it.contains(typing) } })
        // ---- "no errors" in Chinese and English is no problem; a real Chinese error is
        val none = "編譯完成，沒有錯誤"
        val zero = "0 個錯誤"
        val en0 = "Found 0 errors"
        val real = "編譯錯誤：找不到檔案"
        for (l in listOf(none, zero, en0, real)) sw { t?.terminal?.type("echo $l\r") }
        ck("no errors: the real Chinese error is coloured (${marked()})", waitUntil(5_000) { wordsOf(real) == listOf(listOf("錯誤")) })
        ck("no errors: 沒有錯誤 / 0 個錯誤 / 0 errors aren't (${marked()})", settled(t, 400, 5_000) &&
            wordsOf(none).isEmpty() && wordsOf(zero).isEmpty() && wordsOf(en0).isEmpty())
        shot(w, File(out, "81-no-errors-zh.png"), 200)
        ck("shell setup: the bash and zsh lines include the command start and end marks (133;C, 133;D)",
            listOf("bash", "zsh").all { sh -> com.lulabs.consolu.desktop.term.ShellSetup.snippet(sh).let { it.contains("133;C") && it.contains("133;D") } })

        // ---- a server's localhost address opens through a port forward
        val opened = java.util.concurrent.atomic.AtomicReference<String?>(null)
        com.lulabs.consolu.desktop.platform.Platform.openBrowserHook = { u -> opened.set(u); true }
        try {
            for (lang in listOf("en", "zh_TW")) {
                opened.set(null); sw { app.setLanguage(lang); app.toast("") }
                sw { engine.forwards.list(t!!.sessionId!!).forEach { f -> engine.forwards.stop(t.sessionId!!, f.spec.id) } }
                waitUntil(5_000) { engine.forwards.listeningCount(t!!.sessionId!!) == 0 }
                val url = "http://localhost:$echoPort/app?x=1"
                val printed = "Local:   $url"
                sw { t?.terminal?.type("echo $printed\r") }
                ck("[$lang] web link: the address is printed", waitUntil(5_000) { lines(t, printed.trimEnd()) >= 1 } && settled(t, 400, 5_000))
                // the link is on the output line (column 14 = inside the address)
                val at = sw2 { t?.terminal?.rowPointForTest(printed.trimEnd(), 14) }
                ck("[$lang] web link: the address is a link (${at?.second})", at?.second == true)
                if (at != null) {
                    move(at.first); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                    Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL); Thread.sleep(450)
                }
                ck("[$lang] web link: Ctrl+click opens it here (${opened.get()})", waitUntil(15_000) { opened.get() != null })
                val got = opened.get().orEmpty()
                val port = Regex("""^http://127\.0\.0\.1:(\d+)/app\?x=1$""").find(got)?.groupValues?.get(1)?.toIntOrNull()
                ck("[$lang] web link: … as the same address at 127.0.0.1 on this PC, on another port since the echo server holds ${echoPort} here ($got)", port != null && port != echoPort)
                val fw = sw2 { engine.forwards.list(t!!.sessionId!!).firstOrNull { it.spec.bindPort == port } }
                ck("[$lang] web link: … through a forward to the server's port ($fw)", fw != null && fw.spec.destPort == echoPort && fw.state == com.lulabs.consolu.core.fwd.ForwardState.LISTENING)
                // the echo server answers through it
                val echoed = port != null && try {
                    java.net.Socket("127.0.0.1", port).use { s -> s.soTimeout = 5_000; s.getOutputStream().write("ping\n".toByteArray()); s.getOutputStream().flush()
                        s.getInputStream().bufferedReader().readLine() == "ping" }
                } catch (_: Exception) { false }
                ck("[$lang] web link: the server's port answers through it", echoed)
                val said = app.snack.orEmpty()
                ck("[$lang] web link: it says what it did ($said)", said.contains(echoPort.toString()) && (lang == "en" || said.any { it.code > 0x2E80 }))
                if (lang == "zh_TW") shot(w, File(out, "82-web-link-zh.png"), 200)
                // a second Ctrl+click reuses the forward
                opened.set(null); sw { app.toast("") }
                if (at != null) {
                    move(at.first); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                    Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL); Thread.sleep(450)
                }
                ck("[$lang] web link: again opens at once ($opened)", waitUntil(10_000) { opened.get() == got })
                // 1.20.0 (review N2): the reused forward is on another port here: it says so
                ck("[$lang] web link: … and says it opens here on $port (${app.snack})", waitUntil(3_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("weblink.reused", echoPort, port ?: -1) })
                ck("[$lang] web link: … with the same forward, not a second one", sw2 { engine.forwards.list(t!!.sessionId!!).count { it.spec.destPort == echoPort } } == 1)
                // negative control: an address elsewhere opens as it is
                opened.set(null)
                val other = "https://example.com/docs"
                sw { engine.openWebLink(t!!, other) }
                ck("[$lang] negative control: an address elsewhere opens unchanged, no forward", waitUntil(5_000) { opened.get() == other } &&
                    sw2 { engine.forwards.list(t!!.sessionId!!).count { it.spec.destPort == echoPort } } == 1)
            }
            // ---- a port that is free on this PC: the same port here, so the address reads the same
            sw { app.setLanguage("en"); app.toast("") }
            val freePort = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val same = "Serving at http://localhost:$freePort/"
            opened.set(null)
            sw { t?.terminal?.type("echo $same\r") }
            ck("same port: the address is printed", waitUntil(5_000) { lines(t, same) >= 1 } && settled(t, 400, 5_000))
            val at2 = sw2 { t?.terminal?.rowPointForTest(same, 20) }
            ck("same port: the address is a link (${at2?.second})", at2?.second == true)
            if (at2 != null) {
                move(at2.first); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL); Thread.sleep(450)
            }
            ck("same port: it opens on the same port here (${opened.get()})", waitUntil(15_000) { opened.get() == "http://127.0.0.1:$freePort/" })
            ck("same port: the notice says so (${app.snack})", waitUntil(5_000) { app.snack == com.lulabs.consolu.desktop.i18n.tr("weblink.forwarded", freePort) })
            ck("same port: the forward listens on $freePort", sw2 { engine.forwards.list(t!!.sessionId!!).any { it.spec.bindPort == freePort && it.spec.destPort == freePort && it.state == com.lulabs.consolu.core.fwd.ForwardState.LISTENING } })
            // ---- a link printed inside another ssh opens as it is, even after leaving it
            opened.set(null)
            val inside = "http://localhost:$freePort/inner"
            sw { t?.terminal?.type("ssh box2\r") }
            ck("nested: the shell is on box2", waitUntil(5_000) { lines(t, "Welcome to box2") >= 1 })
            sw { t?.terminal?.type("echo $inside\r") }
            waitUntil(5_000) { lines(t, inside) >= 1 }
            sw { t?.terminal?.type("exit\r") }
            ck("nested: back on the tab's own server", waitUntil(5_000) { lines(t, "Connection to box2 closed.") >= 1 } && settled(t, 400, 5_000))
            val at3 = sw2 { t?.terminal?.rowPointForTest(inside, 10) }
            if (at3 != null) {
                move(at3.first); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL); Thread.sleep(450)
            }
            ck("nested: a link printed on box2 opens unchanged after exit (${opened.get()})", at3?.second == true && waitUntil(10_000) { opened.get() == inside })
        } finally { com.lulabs.consolu.desktop.platform.Platform.openBrowserHook = null }

    } finally {
        markOutput = false
        sw { app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }
}

/**
 * 1.20.0: the server at a glance above the terminal (EN + 繁中; hover hint; warn colour on a full disk; off in Settings;
 * a server that doesn't answer shows nothing), and a running command's output coloured while it runs on a shell that
 * doesn't mark where output starts (bash before 4.4).
 */
private fun batch120Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    val tr = { k: String -> com.lulabs.consolu.desktop.i18n.tr(k) }
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    val tp = com.lulabs.consolu.desktop.term.TerminalPrefs.get()
    val before = tp.values
    closeAll()
    val normal = """@L
0.42 0.30 0.25 1/123 4567
@M
MemTotal:        8000000 kB
MemAvailable:    4720000 kB
@C
4
@D
Filesystem     1024-blocks     Used Available Capacity Mounted on
/dev/sda1         41152736 25102168  16050568      61% /
"""
    val full = normal.replace("61% /", "96% /").replace("16050568", "1646000")
    com.lulabs.consolu.desktop.session.ServerGlance.everyMs = 1_500
    try {
        for (lang in listOf("en", "zh_TW")) {
            glanceAnswer = normal
            sw { tp.update { it.copy(serverGlance = true) }; app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] glance: tab connects", waitUntil(40_000) { live(t) })
            ck("[$lang] glance: the tab in front asks its server (${t?.sessionId})", t?.sessionId != null)
            val want = com.lulabs.consolu.desktop.i18n.tr("glance.load", "0.42") + " · " + com.lulabs.consolu.desktop.i18n.tr("glance.mem", 41) + " · " +
                com.lulabs.consolu.desktop.i18n.tr("glance.disk", 61)
            ck("[$lang] glance: load, memory and disk show above the terminal (${UiProbe.texts["server-glance"]})",
                waitUntil(10_000) { "server-glance" in UiProbe.shown && UiProbe.texts["server-glance"] == want })
            // 1.25.0: the first frame that shows the glance can report its place before the row is laid out (seen once on the
            // Windows runner: shown and "outside" in the same millisecond), so wait for its place to settle
            steadyRect("server-glance")
            ck("[$lang] glance: it is inside the window (${UiProbe.rects["server-glance"]})", waitUntil(3_000) { inside(w, "server-glance") })
            ck("[$lang] glance: calm colour at 61% (${UiProbe.texts["server-glance-busy"]})", UiProbe.texts["server-glance-busy"] == "false")
            // hover: the details in the hint (where the glance is now; the mouse leaves and comes back if the first move is lost)
            val hint = UiProbe.texts["server-glance-hint"].orEmpty()
            var hovered = false
            for (i in 1..3) {
                steadyRect("server-glance")
                at(w, "server-glance")?.let { move(java.awt.Point(it.x + 30, it.y + 40)); move(it) }
                if (hint.isNotEmpty() && waitUntil(3_000) { UiProbe.texts["chrome-hint"] == hint }) { hovered = true; if (i > 1) println("note: glance hover took $i tries"); break }
            }
            ck("[$lang] glance: hovering shows the hint (${UiProbe.texts["chrome-hint"]})", hovered)
            ck("[$lang] glance: the hint gives cores, GB and free space ($hint)",
                hint.contains("4") && hint.contains("3.1") && hint.contains("7.6") && hint.contains("15.3"))
            shot(w, File(out, "90-glance-$lang.png"), 200)
            // the disk fills up: warn colour on the next answer
            glanceAnswer = full
            ck("[$lang] glance: a 96% full disk shows in the warn colour (${UiProbe.texts["server-glance"]})",
                waitUntil(10_000) { UiProbe.texts["server-glance"]?.contains("96") == true && UiProbe.texts["server-glance-busy"] == "true" })
            shot(w, File(out, "91-glance-full-$lang.png"), 200)
            // Settings → Terminal → Off (a real click): gone from the tab; On: back
            val mid = content(w).let { java.awt.Point(it.x + it.width * 2 / 3, it.y + it.height / 2) }
            UiProbe.rects.remove("set-server-glance")
            sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.TERMINAL }
            ck("[$lang] glance: the switch shows in Settings → Terminal", waitUntil(5_000) { UiProbe.rects["set-server-glance"] != null })
            steadyRect("set-server-glance")   // after the jump to Terminal has moved it
            reveal(w, "set-server-glance", mid)
            ck("[$lang] glance: … inside the window", steadyRect("set-server-glance") != null && inside(w, "set-server-glance"))
            val label = tr("set.server_glance")
            ck("[$lang] glance: its label reads right ($label)", if (lang == "en") label == "Show the server's load, memory and disk above the terminal" else label == "在終端機上方顯示伺服器的負載、記憶體與磁碟用量")
            if (lang == "zh_TW") shot(w, File(out, "93-glance-setting-zh.png"), 200)
            var off = false
            for (i in 1..3) {
                atFrac(w, "set-server-glance", 0.75)?.let { p -> move(java.awt.Point(p.x + 30, p.y + 30)); move(p); press(InputEvent.BUTTON1_DOWN_MASK) }
                if (waitUntil(2_000) { !tp.values.serverGlance }) { off = true; break }
            }
            ck("[$lang] glance: Off turns it off", off)
            sw { app.nav = Nav.SESSIONS }
            ck("[$lang] glance: … and it's gone from the tab", waitUntil(5_000) { "server-glance" !in UiProbe.shown })
            // 1.23.0: the place the switch had when Settings was left is stale. Settings opens at the top of Terminal again,
            // and in a 688 px tall window the switch is now below the fold (the own-words fields sit above it), so the old
            // place pointed past the window and the On click went to the desktop. Wait for the new place, scroll it in and
            // check it's inside before clicking, as the Off pass does.
            UiProbe.rects.remove("set-server-glance")
            sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.TERMINAL }
            ck("[$lang] glance: the switch shows again", waitUntil(5_000) { UiProbe.rects["set-server-glance"] != null })
            steadyRect("set-server-glance")
            reveal(w, "set-server-glance", mid)
            ck("[$lang] glance: … inside the window again", steadyRect("set-server-glance") != null && inside(w, "set-server-glance"))
            var on = false
            for (i in 1..3) {
                atFrac(w, "set-server-glance", 0.25)?.let { p -> move(java.awt.Point(p.x + 30, p.y + 30)); move(p); press(InputEvent.BUTTON1_DOWN_MASK) }
                if (waitUntil(2_000) { tp.values.serverGlance }) { on = true; break }
            }
            ck("[$lang] glance: On turns it back on", on)
            sw { app.nav = Nav.SESSIONS }
            ck("[$lang] glance: … and it's back on the tab", waitUntil(10_000) { "server-glance" in UiProbe.shown })
            closeAll()
        }
        // negative control: a server without /proc (macOS, BSD: only df answers) shows nothing, and stops being asked
        glanceAnswer = "@L\ncat: /proc/loadavg: No such file or directory\n@M\n@C\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/disk3s1s1 971350180 10184004 612346180 2% /\n"
        sw { app.setLanguage("en"); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
        val t2 = engine.tabObjects.firstOrNull { it.host.id == lab.id }
        ck("glance: tab connects (server without /proc, df only)", waitUntil(40_000) { live(t2) })
        Thread.sleep(6_000)
        ck("glance: nothing shows for a server without /proc", "server-glance" !in UiProbe.shown)
        // 1.21: waited for, not read once after 6 s (under load the three answers can take longer to come back)
        ck("glance: … and it stops asking after three tries", waitUntil(20_000) { t2?.sessionId?.let { com.lulabs.consolu.desktop.session.ServerGlance.gaveUp(it) } == true })
        glanceAnswer = null   // from here on the server refuses the command outright, as before 1.20

        // ---- S6: a shell without the output mark (bash < 4.4): a running command's output is coloured while it runs
        val hl = t2?.terminal?.highlights
        fun wordsOf(line: String) = hl?.marked().orEmpty().filter { it.first == line }.map { it.second }
        val bad = "error: cannot open config"
        sw { t2?.terminal?.type("slowecho $bad\r") }
        ck("running: the output's error is coloured before the command ends (${hl?.marked()})",
            waitUntil(2_500) { wordsOf(bad) == listOf(listOf("error")) } && lines(t2, "finished") == 0)
        shot(w, File(out, "92-running-coloured.png"), 0)
        waitUntil(6_000) { lines(t2, "finished") >= 1 }
        val typing = "git commit -m fix error"
        sw { t2?.terminal?.type(typing) }
        ck("running: text typed at the next prompt still isn't (${hl?.marked()})",
            waitUntil(5_000) { screenOf(t2).lines().any { it.trimEnd() == "$ $typing" } } && settled(t2, 400, 5_000) && wordsOf("$ $typing").isEmpty())
        sw { t2?.terminal?.type("\u007f".repeat(typing.length)) }
    } finally {
        glanceAnswer = null
        com.lulabs.consolu.desktop.session.ServerGlance.everyMs = com.lulabs.consolu.desktop.session.ServerGlance.EVERY_MS
        sw { tp.update { before }; app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }
}

/**
 * 1.21.0: the server glance says why it's amber, names the tab's own server while the shell is inside another ssh (and
 * stays muted there), reads older Linux boxes (no nproc, no MemAvailable), and asks again after giving up without a
 * reconnect; web addresses with [ ] | { } become links that open in their encoded form, a localhost one through a
 * forward (EN + 繁中).
 */
private fun batch121Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File, echoPort: Int) {
    val G = com.lulabs.consolu.desktop.session.ServerGlance
    fun tr(k: String, vararg a: Any) = com.lulabs.consolu.desktop.i18n.tr(k, *a)
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    fun ctrlClick(p: java.awt.Point) {
        move(p); robot.keyPress(KeyEvent.VK_CONTROL); Thread.sleep(80)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(80); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        Thread.sleep(80); robot.keyRelease(KeyEvent.VK_CONTROL); Thread.sleep(450)
    }
    val tp = com.lulabs.consolu.desktop.term.TerminalPrefs.get()
    val before = tp.values
    closeAll()
    // an old box: no nproc (the cores come from /proc/cpuinfo) and no MemAvailable (free + buffers + cache)
    val old = """@L
0.42 0.30 0.25 1/123 4567
@M
MemTotal:        8000000 kB
MemFree:         1000000 kB
Buffers:          280000 kB
Cached:          3440000 kB
@C
sh: nproc: not found
@P
4
@D
Filesystem     1024-blocks     Used Available Capacity Mounted on
/dev/sda1         41152736 25102168  16050568      61% /
"""
    val full = old.replace("61% /", "96% /").replace("16050568", "1646000")
    G.everyMs = 1_500
    val retry0 = G.retryMs
    val opened = java.util.concurrent.atomic.AtomicReference<String?>(null)
    com.lulabs.consolu.desktop.platform.Platform.openBrowserHook = { u -> opened.set(u); true }
    try {
        for (lang in listOf("en", "zh_TW")) {
            glanceAnswer = old
            sw { tp.update { it.copy(serverGlance = true) }; app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.21 glance: tab connects", waitUntil(40_000) { live(t) })
            val host = t?.host?.displayName.orEmpty()
            val plain = tr("glance.load", "0.42") + " · " + tr("glance.mem", 41) + " · " + tr("glance.disk", 61)
            ck("[$lang] 1.21 glance: an old box without nproc or MemAvailable still shows memory (${UiProbe.texts["server-glance"]})",
                waitUntil(10_000) { "server-glance" in UiProbe.shown && UiProbe.texts["server-glance"] == plain })
            ck("[$lang] 1.21 glance: … and its cores from /proc/cpuinfo (${UiProbe.texts["server-glance-hint"]})",
                UiProbe.texts["server-glance-hint"].orEmpty().contains(tr("glance.hint.loadCores", "0.42", 4)))
            // amber: the hint says why, first
            glanceAnswer = full
            ck("[$lang] 1.21 glance: a 96% disk is amber (${UiProbe.texts["server-glance"]})",
                waitUntil(10_000) { UiProbe.texts["server-glance"]?.contains("96") == true && UiProbe.texts["server-glance-busy"] == "true" })
            at(w, "server-glance")?.let { move(it) }
            val why = tr("glance.why.disk")
            ck("[$lang] 1.21 glance: the hint starts with why ($why): ${UiProbe.texts["chrome-hint"]}",
                waitUntil(4_000) { UiProbe.texts["chrome-hint"]?.startsWith("$why · ") == true })
            if (lang == "zh_TW") shot(w, File(out, "95-glance-why-zh.png"), 200)
            move(content(w).let { java.awt.Point(it.x + it.width / 2, it.y + it.height / 2) })
            // inside another ssh: the text names the tab's own server and stays muted; the hint says whose figures
            sw { t?.terminal?.type("ssh box2\r") }
            ck("[$lang] 1.21 nested glance: the shell is on box2", waitUntil(5_000) { lines(t, "Welcome to box2") >= 1 })
            val named = tr("glance.of", host, tr("glance.load", "0.42") + " · " + tr("glance.mem", 41) + " · " + tr("glance.disk", 96))
            ck("[$lang] 1.21 nested glance: the text names $host (${UiProbe.texts["server-glance"]})",
                waitUntil(6_000) { UiProbe.texts["server-glance"] == named })
            // 1.22.0 (1.21 review N4): a full disk on the tab's own server stays amber in another ssh (the name says whose)
            ck("[$lang] 1.21 nested glance: … amber for the full disk (1.22)", UiProbe.texts["server-glance-busy"] == "true")
            ck("[$lang] 1.21 nested glance: … still inside the window", inside(w, "server-glance"))
            ck("[$lang] 1.21 nested glance: the hint says they're $host's, not box2's (${UiProbe.texts["server-glance-hint"]})",
                UiProbe.texts["server-glance-hint"].orEmpty().startsWith(tr("glance.hint.away", host, "box2")))
            shot(w, File(out, "96-glance-nested-$lang.png"), 200)
            sw { t?.terminal?.type("exit\r") }
            ck("[$lang] 1.21 nested glance: back home, the plain text and amber again (${UiProbe.texts["server-glance"]})",
                waitUntil(6_000) { UiProbe.texts["server-glance"]?.startsWith(host) == false && UiProbe.texts["server-glance-busy"] == "true" })
            // gave up (three refusals), then asked again later without a reconnect
            G.retryMs = 2_500
            val sid = t?.sessionId
            glanceAnswer = null
            ck("[$lang] 1.21 glance: a server that refuses three times: nothing shows",
                waitUntil(12_000) { sid != null && G.gaveUp(sid) } && waitUntil(3_000) { "server-glance" !in UiProbe.shown })
            glanceAnswer = old
            ck("[$lang] 1.21 glance: … it's asked again a little later and shows again, same session (${UiProbe.texts["server-glance"]})",
                waitUntil(12_000) { "server-glance" in UiProbe.shown && UiProbe.texts["server-glance"] == plain } && t?.sessionId == sid && sid != null && !G.gaveUp(sid))
            G.retryMs = retry0

            // ---- links with [ ] | { } open in their encoded form; a localhost one through a forward
            sw { engine.forwards.list(t!!.sessionId!!).forEach { f -> engine.forwards.stop(t.sessionId!!, f.spec.id) } }
            waitUntil(5_000) { engine.forwards.listeningCount(t!!.sessionId!!) == 0 }
            opened.set(null); sw { app.toast("") }
            val local = "Local: http://localhost:$echoPort/api?filter[status]=open&q=a|b"
            sw { t?.terminal?.type("echo $local\r") }
            ck("[$lang] 1.21 links: the address with [ ] and | is printed", waitUntil(5_000) { lines(t, local) >= 1 } && settled(t, 400, 5_000))
            val at1 = sw2 { t?.terminal?.rowPointForTest(local, 40) }
            ck("[$lang] 1.21 links: … and is a link (${at1?.second})", at1?.second == true)
            at1?.let { ctrlClick(it.first) }
            ck("[$lang] 1.21 links: Ctrl+click opens it (${opened.get()})", waitUntil(15_000) { opened.get() != null })
            val got = opened.get().orEmpty()
            val port = Regex("""^http://127\.0\.0\.1:(\d+)/api\?filter%5Bstatus%5D=open&q=a%7Cb$""").find(got)?.groupValues?.get(1)?.toIntOrNull()
            ck("[$lang] 1.21 links: … encoded, at 127.0.0.1 on this PC ($got)", port != null && port != echoPort)
            ck("[$lang] 1.21 links: … through a forward to the server's port", sw2 { engine.forwards.list(t!!.sessionId!!).any { it.spec.bindPort == port && it.spec.destPort == echoPort && it.state == com.lulabs.consolu.core.fwd.ForwardState.LISTENING } })
            ck("[$lang] 1.21 links: the notice is in this language (${app.snack})", app.snack.orEmpty().contains(echoPort.toString()) && (lang == "en" || app.snack.orEmpty().any { it.code > 0x2E80 }))
            if (lang == "zh_TW") shot(w, File(out, "97-bracket-link-zh.png"), 200)
            // a link elsewhere: opened as the browser would send it, no forward
            opened.set(null)
            val ext = "Docs: https://example.com/items?ids[]=1&x={y}"
            sw { t?.terminal?.type("echo $ext\r") }
            waitUntil(5_000) { lines(t, ext) >= 1 }; settled(t, 400, 5_000)
            val at2 = sw2 { t?.terminal?.rowPointForTest(ext, 20) }
            ck("[$lang] 1.21 links: a link elsewhere with [ ] { } is a link (${at2?.second})", at2?.second == true)
            at2?.let { ctrlClick(it.first) }
            ck("[$lang] 1.21 links: … and opens encoded, unchanged otherwise (${opened.get()})", waitUntil(10_000) { opened.get() == "https://example.com/items?ids%5B%5D=1&x=%7By%7D" })
            ck("[$lang] 1.21 links: … without a second forward", sw2 { engine.forwards.list(t!!.sessionId!!).count { it.spec.destPort == echoPort } } == 1)
            // negative control: a | in the host is still no link
            val bad = "Bad: https://a|b.example/x"
            sw { t?.terminal?.type("echo $bad\r") }
            waitUntil(5_000) { lines(t, bad) >= 1 }; settled(t, 400, 5_000)
            ck("[$lang] 1.21 links: negative control: a | in the host makes no link", sw2 { t?.terminal?.rowPointForTest(bad, 12) }?.second == false)
            // a shell pipe right after an address: the link ends before the |
            val pipe = "Pipe: curl -s https://api.example/v1/x|jq ."
            sw { t?.terminal?.type("echo $pipe\r") }
            waitUntil(5_000) { lines(t, pipe) >= 1 }; settled(t, 400, 5_000)
            val pi = pipe.indexOf('|')
            ck("[$lang] 1.21 links: the address before a shell pipe is a link", sw2 { t?.terminal?.rowPointForTest(pipe, pi - 1) }?.second == true)
            ck("[$lang] 1.21 links: … and the | and jq after it aren't", sw2 { t?.terminal?.rowPointForTest(pipe, pi) }?.second == false &&
                sw2 { t?.terminal?.rowPointForTest(pipe, pi + 1) }?.second == false)
            ck("[$lang] 1.21 strings are in this language (${tr("glance.why.mem")} / ${tr("wn.weblinks")})",
                lang == "en" || listOf("glance.why.disk", "glance.why.mem", "glance.why.load", "wn.weblinks", "wn.glancewhy").all { k -> tr(k).any { it.code > 0x2E80 } })
            closeAll()
        }
    } finally {
        glanceAnswer = null
        G.everyMs = G.EVERY_MS; G.retryMs = retry0
        com.lulabs.consolu.desktop.platform.Platform.openBrowserHook = null
        sw { tp.update { before }; app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }
}

/**
 * 1.22.0: the 1.21 review's glance and link leftovers (a full disk stays amber in another ssh, an ssh back into the
 * tab's own server isn't "another", a long name is cut short, chroot disks and tmpfs memory, closing a tab forgets its
 * glance, Copy link copies what's printed) and "Tell me when text shows" (EN + 繁中).
 */
private fun batch122Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    val G = com.lulabs.consolu.desktop.session.ServerGlance
    fun tr(k: String, vararg a: Any) = com.lulabs.consolu.desktop.i18n.tr(k, *a)
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    val tp = com.lulabs.consolu.desktop.term.TerminalPrefs.get()
    val before = tp.values
    closeAll()
    // an OpenVZ / chroot box: no df line for "/", and tmpfs (Shmem) inside Cached, which isn't free memory
    val ovz = """@L
0.42 0.30 0.25 1/123 4567
@M
MemTotal:        8000000 kB
MemFree:         1000000 kB
Buffers:          280000 kB
Cached:          3440000 kB
Shmem:           2000000 kB
@C
4
@D
Filesystem         1024-blocks     Used Available Capacity Mounted on
/dev/ploop12345p1     41152736 25102168  16050568      61% /vz/root/101
"""
    val full = ovz.replace("61% /vz", "96% /vz").replace("16050568", "1646000")
    val now = System.currentTimeMillis()
    val longHost = app.stores.hosts.save(lab.copy(id = newId(), name = "Production API gateway eu-west", createdAt = now, updatedAt = now, forwards = emptyList()))
    G.everyMs = 1_500
    try {
        for (lang in listOf("en", "zh_TW")) {
            glanceAnswer = ovz
            sw { tp.update { it.copy(serverGlance = true) }; app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.22 glance: tab connects", waitUntil(40_000) { live(t) })
            val host = t?.host?.displayName.orEmpty()
            // 66% used: free + buffers + (cache − tmpfs) = 2.72 of 8 GB free (41% if tmpfs were counted as free)
            val plain = tr("glance.load", "0.42") + " · " + tr("glance.mem", 66) + " · " + tr("glance.disk", 61)
            ck("[$lang] 1.22 glance: a chroot's disk shows, and tmpfs isn't free memory (${UiProbe.texts["server-glance"]})",
                waitUntil(10_000) { "server-glance" in UiProbe.shown && UiProbe.texts["server-glance"] == plain })
            // an ssh back into the tab's own server: the plain text, no "figures for …" in the hint
            sw { t?.terminal?.type("ssh $host\r") }
            ck("[$lang] 1.22 same host: the shell is on $host again", waitUntil(5_000) { lines(t, "Welcome to $host") >= 1 })
            Thread.sleep(2_500)
            ck("[$lang] 1.22 same host: the text isn't named (${UiProbe.texts["server-glance"]})", UiProbe.texts["server-glance"] == plain)
            ck("[$lang] 1.22 same host: … and the hint doesn't say \"not $host\" (${UiProbe.texts["server-glance-hint"]})",
                UiProbe.texts["server-glance-hint"].orEmpty().let { h -> h.isNotEmpty() && !h.contains(tr("glance.hint.away", host, host)) && h.contains(tr("glance.hint.loadCores", "0.42", 4)) })
            // negative control: the address (127.0.0.1) is the same server too
            sw { t?.terminal?.type("exit\r") }; waitUntil(5_000) { screenOf(t).contains("Connection to $host closed") }
            sw { t?.terminal?.type("ssh ${t.host.hostname}\r") }
            waitUntil(5_000) { lines(t, "Welcome to ${t?.host?.hostname}") >= 1 }
            Thread.sleep(2_500)
            ck("[$lang] 1.22 same host: … by its address too (${UiProbe.texts["server-glance"]})", UiProbe.texts["server-glance"] == plain)
            sw { t?.terminal?.type("exit\r") }
            // another server with the disk full: named and amber
            glanceAnswer = full
            sw { t?.terminal?.type("ssh box2\r") }
            ck("[$lang] 1.22 nested: the shell is on box2", waitUntil(5_000) { lines(t, "Welcome to box2") >= 1 })
            val named = tr("glance.of", host, tr("glance.load", "0.42") + " · " + tr("glance.mem", 66) + " · " + tr("glance.disk", 96))
            ck("[$lang] 1.22 nested: a full disk is amber in another ssh, named $host (${UiProbe.texts["server-glance"]})",
                waitUntil(8_000) { UiProbe.texts["server-glance"] == named && UiProbe.texts["server-glance-busy"] == "true" })
            shot(w, File(out, "98-glance-nested-full-$lang.png"), 200)
            glanceAnswer = ovz
            ck("[$lang] 1.22 nested: negative control: a disk with room is muted there (${UiProbe.texts["server-glance-busy"]})",
                waitUntil(8_000) { UiProbe.texts["server-glance"]?.contains(tr("glance.disk", 61)) == true && UiProbe.texts["server-glance-busy"] == "false" })
            sw { t?.terminal?.type("exit\r") }
            // closing the tab forgets its glance
            val sid = t?.sessionId
            ck("[$lang] 1.22 glance: the open tab has a glance", sid != null && G.lastOf(sid) != null)
            closeAll()
            ck("[$lang] 1.22 glance: closing the tab forgets it (${sid?.let { G.lastOf(it) }})", sid != null && waitUntil(5_000) { G.lastOf(sid) == null && !G.gaveUp(sid) })
            ck("[$lang] 1.22 glance: … and it's off the screen (${UiProbe.shown.filter { it.startsWith("server") }})", waitUntil(5_000) { "server-glance" !in UiProbe.shown })

            // a long saved name is cut short inside another ssh, so the figures still show
            sw { app.toast(""); app.connect(longHost); app.nav = Nav.SESSIONS }
            val lt = engine.tabObjects.firstOrNull { it.host.id == longHost.id }
            ck("[$lang] 1.22 long name: tab connects", waitUntil(40_000) { live(lt) })
            waitUntil(10_000) { UiProbe.texts["server-glance"] == plain }
            sw { lt?.terminal?.type("ssh box2\r") }
            waitUntil(5_000) { lines(lt, "Welcome to box2") >= 1 }
            val cut = tr("glance.of", "Production API…", tr("glance.load", "0.42") + " · " + tr("glance.mem", 66) + " · " + tr("glance.disk", 61))
            ck("[$lang] 1.22 long name: cut to \"Production API…\" (${UiProbe.texts["server-glance"]})", waitUntil(8_000) { UiProbe.texts["server-glance"] == cut })
            ck("[$lang] 1.22 long name: … inside the window", inside(w, "server-glance"))
            ck("[$lang] 1.22 long name: … the hint still has the full name", UiProbe.texts["server-glance-hint"].orEmpty().contains("Production API gateway eu-west"))
            if (lang == "zh_TW") shot(w, File(out, "99-glance-longname-zh.png"), 200)
            sw { lt?.terminal?.type("exit\r") }

            // Copy link (right-click, Paste mode) copies the address as printed, not its encoded form
            glanceAnswer = null
            sw { tp.update { it.copy(rightClick = com.lulabs.consolu.desktop.term.TerminalPrefs.RIGHT_PASTE) } }
            val ext = "Docs: https://example.com/items?ids[]=1&x={y}"
            sw { lt?.terminal?.type("echo $ext\r") }
            waitUntil(5_000) { lines(lt, ext) >= 1 }; settled(lt, 400, 5_000)
            var at: Pair<java.awt.Point, Boolean>? = null
            waitUntil(5_000) { at = sw2 { lt?.terminal?.rowPointForTest(ext, 20) }; at?.second == true }
            ck("[$lang] 1.22 copy link: the address is a link", at?.second == true)
            setClip("")
            at?.let { move(it.first); press(InputEvent.BUTTON3_DOWN_MASK) }
            val copy = swingMenuItem(tr("termx.menu.copyLink"))
            ck("[$lang] 1.22 copy link: the menu shows Copy link", copy != null)
            if (copy != null) { move(copy); press(InputEvent.BUTTON1_DOWN_MASK) }
            ck("[$lang] 1.22 copy link: it copies the address as printed (${clip()})", waitUntil(4_000) { clip() == "https://example.com/items?ids[]=1&x={y}" })
            ck("[$lang] 1.22 copy link: negative control: not the encoded form", clip() != "https://example.com/items?ids%5B%5D=1&x=%7By%7D")
            sw { tp.update { it.copy(rightClick = before.rightClick) } }
            closeAll()
        }
    } finally {
        glanceAnswer = null
        G.everyMs = G.EVERY_MS
        sw { tp.update { before }; app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
        sw { app.stores.hosts.remove(longHost.id) }
    }
    watchCheck(app, engine, lab, w, out)
    batch123Check(app, engine, lab, w, out)
    batch124Check(app, engine, lab, w, out)
    batch125Check(app, engine, lab, w, out)
}

/** 1.22.0: Tell me when text shows: tab menu → the box → the chip; once, the echo of a typed line doesn't count, × stops it. */
private fun watchCheck(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    fun tr(k: String, vararg a: Any) = com.lulabs.consolu.desktop.i18n.tr(k, *a)
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    fun found(n0: Int, text: String) = waitUntil(8_000) { engine.noticeLog.size > n0 && engine.noticeLog.drop(n0).any { it.second.endsWith(tr("watch.found", text)) } }
    closeAll()
    try {
        for (lang in listOf("en", "zh_TW")) {
            sw { app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] watch: tab connects", waitUntil(40_000) { live(t) })
            // 1.23.0: 繁中 in the light theme, English in the dark one (the typed text showed in neither on Windows)
            sw { app.setTheme(if (lang == "zh_TW") Theme.LIGHT else Theme.DARK) }
            // tab menu → the box (a real right-click and click)
            val item = tabMenuItem(w, t!!, tr("watch.menu"))
            ck("[$lang] watch: the tab menu offers ${tr("watch.menu")}", item != null)
            item?.let { move(it); press(InputEvent.BUTTON1_DOWN_MASK) }
            ck("[$lang] watch: the box opens", waitUntil(5_000) { engine.watchAsk == t.id && UiProbe.rects.containsKey("watch-field") })
            Thread.sleep(400)
            typeKeys("build ok")
            // 1.23.0: what's typed shows: the field keeps its height and its text stands out from the field's background
            Thread.sleep(500)
            val ink = fieldInk(tr("watch.title"), "watch-field")
            ck("[$lang] 1.23 watch: the field is its full height (${ink?.first?.let { "%.0f dp".format(it) }})", ink != null && ink.first >= 50.0)
            ck("[$lang] 1.23 watch: the typed text is drawn in a colour that stands out (${ink?.second?.let { "%.0f dp²".format(it) }} at 3:1+)", ink != null && ink.second >= 100.0)
            if (lang == "zh_TW") shot(w, File(out, "9a-watch-box-zh.png"), 200)
            typeKeys("\n")
            ck("[$lang] watch: Enter starts watching (${t.watching})", waitUntil(5_000) { t.watching == "build ok" && engine.watchAsk == null })
            ck("[$lang] watch: the chip says what (${UiProbe.texts["watch-chip"]})", waitUntil(5_000) { "watch-chip" in UiProbe.shown && UiProbe.texts["watch-chip"] == tr("watch.chip", "build ok") })
            ck("[$lang] watch: … inside the window", inside(w, "watch-chip"))
            if (lang == "zh_TW") sw { app.setTheme(Theme.DARK) }
            ck("[$lang] watch: the menu now offers Stop watching", sw2 { com.lulabs.consolu.desktop.session.TabMenu.entries(engine, t).any { it.first == "watch.menu.stop" } })
            shot(w, File(out, "9b-watch-chip-$lang.png"), 200)
            // the echo of what's typed isn't output
            val n0 = engine.noticeLog.size
            // a real click in the terminal gives it the keys back after the box (as a user would)
            sw2 { t.terminal?.rowPointForTest("ready", 20) }?.let { move(it.first); press(InputEvent.BUTTON1_DOWN_MASK) }
            focusPane(engine, t)
            typeKeys("echo build ok")
            ck("[$lang] watch: the typed line is on screen", waitUntil(4_000) { screenOf(t).contains("echo build ok") })
            Thread.sleep(800)
            ck("[$lang] watch: negative control: typing it doesn't count (${engine.noticeLog.drop(n0)})", engine.noticeLog.size == n0 && t.watching == "build ok")
            sw { t.terminal?.type("\u007f".repeat("echo build ok".length)) }
            Thread.sleep(500)
            // output that arrives later, coloured and in pieces: once
            typeKeys("slowecho BUILD OK\n")
            ck("[$lang] watch: the output says so (${engine.noticeLog.drop(n0)})", found(n0, "build ok"))
            ck("[$lang] watch: … in this language (${app.snack})", lang == "en" || app.snack.orEmpty().any { it.code > 0x2E80 })
            ck("[$lang] watch: … and watching stops (chip gone)", t.watching == null && waitUntil(4_000) { "watch-chip" !in UiProbe.shown })
            if (lang == "zh_TW") shot(w, File(out, "9c-watch-found-zh.png"), 200)
            waitUntil(6_000) { lines(t, "finished") >= 1 }
            val n1 = engine.noticeLog.size
            typeKeys("echo build ok\n")
            Thread.sleep(1_500)
            ck("[$lang] watch: once only: the next one says nothing", engine.noticeLog.size == n1)
            // × on the chip stops it
            sw { engine.watchFor(t.id, "slept") }
            ck("[$lang] watch: watching again", waitUntil(4_000) { "watch-chip" in UiProbe.shown })
            ck("[$lang] watch: × stops watching (${UiProbe.rects["watch-stop"]})", clickUntil(w, "watch-stop", 3_000) { t.watching == null } && waitUntil(4_000) { "watch-chip" !in UiProbe.shown })
            val n2 = engine.noticeLog.size
            typeKeys("sleep 300\n")
            waitUntil(4_000) { lines(t, "slept") >= 1 }
            Thread.sleep(800)
            ck("[$lang] watch: … and the text no longer says anything", engine.noticeLog.size == n2)
            // a tab not on screen: the notice and its dot
            val t2 = sw2 { engine.duplicate(t.id) }
            ck("[$lang] watch: a second tab opens in front", waitUntil(40_000) { live(t2) && engine.activeId == t2?.id })
            sw { engine.watchFor(t.id, "slept"); t.bellBadge = false; t.terminal?.type("sleep 1500\r") }
            val n3 = engine.noticeLog.size
            ck("[$lang] watch: a tab in the back says so too", found(n3, "slept"))
            ck("[$lang] watch: … and gets its dot", t.bellBadge)
            ck("[$lang] watch: strings are in this language (${tr("watch.menu")})",
                lang == "en" || listOf("watch.menu", "watch.menu.stop", "watch.title", "watch.found", "watch.chip", "wn.watch", "wn.glancemore").all { k -> tr(k).any { it.code > 0x2E80 } })
            closeAll()
        }
    } finally {
        sw { app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }
}

/**
 * 1.23.0: text watch and commands you didn't type (a snippet, ↑ history, Tab completion, Type into all tabs): their echo
 * doesn't count, the output after it does; words of your own to colour (Settings → Terminal); the chip, the glance and
 * a hint at the smallest window still leave Disconnect on screen; an ssh into the name the tab's own shell reported
 * isn't "another" server (EN + 繁中).
 */
private fun batch123Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    val G = com.lulabs.consolu.desktop.session.ServerGlance
    fun tr(k: String, vararg a: Any) = com.lulabs.consolu.desktop.i18n.tr(k, *a)
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    fun found(n0: Int, text: String) = waitUntil(8_000) { engine.noticeLog.size > n0 && engine.noticeLog.drop(n0).any { it.second.endsWith(tr("watch.found", text)) } }
    fun quiet(n0: Int, t: Tab?, text: String): Boolean { Thread.sleep(1_000); return engine.noticeLog.size == n0 && t?.watching == text }
    val tp = com.lulabs.consolu.desktop.term.TerminalPrefs.get()
    val before = tp.values
    closeAll()
    try {
        for (lang in listOf("en", "zh_TW")) {
            sw { app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.23 watch: tab connects", waitUntil(40_000) { live(t) })
            t!!
            focusPane(engine, t)

            // a snippet (and the command palette: both send through sendToActive): its own echo isn't output
            sw { engine.watchFor(t.id, "deployed") }
            var n0 = engine.noticeLog.size
            sw { engine.activate(t.id); engine.sendToActive("sleep 100 deployed", true) }
            ck("[$lang] 1.23 snippet: the command ran", waitUntil(5_000) { screenOf(t).contains("sleep 100 deployed") } && waitUntil(5_000) { lines(t, "slept") >= 1 })
            ck("[$lang] 1.23 snippet: its echo doesn't count (${engine.noticeLog.drop(n0)})", quiet(n0, t, "deployed"))
            sw { engine.sendToActive("echo app deployed", true) }
            ck("[$lang] 1.23 snippet: negative control: what the command prints does (${engine.noticeLog.drop(n0)})", found(n0, "deployed"))
            ck("[$lang] 1.23 snippet: … and watching stops", waitUntil(4_000) { t.watching == null })

            // ↑ brings back a command holding the text: the redrawn line doesn't count, nor Enter's echo of it
            sw { engine.sendToActive("sleep 200 started", true) }
            waitUntil(5_000) { lines(t, "slept") >= 2 }
            focusPane(engine, t)
            sw { engine.watchFor(t.id, "started") }
            n0 = engine.noticeLog.size
            val shown0 = screenOf(t).lines().count { it.contains("sleep 200 started") }
            chord(KeyEvent.VK_UP)
            ck("[$lang] 1.23 ↑ history: the line comes back", waitUntil(4_000) { screenOf(t).lines().count { it.contains("sleep 200 started") } > shown0 })
            ck("[$lang] 1.23 ↑ history: it doesn't count (${engine.noticeLog.drop(n0)})", quiet(n0, t, "started"))
            if (lang == "zh_TW") shot(w, File(out, "9d-watch-history-zh.png"), 200)
            typeKeys("\n")
            ck("[$lang] 1.23 ↑ history: it runs", waitUntil(5_000) { lines(t, "slept") >= 3 })
            ck("[$lang] 1.23 ↑ history: … and its echo doesn't count either", quiet(n0, t, "started"))
            sw { engine.sendToActive("echo job started", true) }
            ck("[$lang] 1.23 ↑ history: negative control: the output after it does", found(n0, "started"))

            // Tab completion: "sta" + Tab, the shell fills in "rted"
            focusPane(engine, t)
            sw { engine.watchFor(t.id, "started") }
            n0 = engine.noticeLog.size
            typeKeys("echo sta")
            chord(KeyEvent.VK_TAB)
            ck("[$lang] 1.23 Tab completion: the shell completes the word", waitUntil(4_000) { screenOf(t).lines().any { it.trimEnd().endsWith("$ echo started") } })
            ck("[$lang] 1.23 Tab completion: the completed word doesn't count (${engine.noticeLog.drop(n0)})", quiet(n0, t, "started"))
            typeKeys("\n")
            ck("[$lang] 1.23 Tab completion: negative control: what the command prints does", found(n0, "started"))

            // Type into all tabs: the other tab's echo doesn't count, its output does
            val t2 = sw2 { engine.duplicate(t.id) }
            ck("[$lang] 1.23 all tabs: a second tab connects", waitUntil(40_000) { live(t2) })
            t2!!
            sw { engine.watchFor(t2.id, "deployed"); engine.activate(t.id) }
            focusPane(engine, t)
            n0 = engine.noticeLog.size
            sw { Broadcast.start(engine); t.terminal?.focus() }
            ck("[$lang] 1.23 all tabs: on", waitUntil(3_000) { Broadcast.isOn(engine) })
            Thread.sleep(500)
            typeKeys("sleep 300 deployed\n")
            ck("[$lang] 1.23 all tabs: both tabs run it", waitUntil(6_000) { lines(t, "slept") >= 4 && lines(t2, "slept") >= 1 && screenOf(t2).contains("sleep 300 deployed") })
            ck("[$lang] 1.23 all tabs: the echo in the other tab doesn't count (${engine.noticeLog.drop(n0)})", quiet(n0, t2, "deployed"))
            sw { Broadcast.stop() }
            ck("[$lang] 1.23 all tabs: off", waitUntil(3_000) { !Broadcast.isOn(engine) })
            sw { t2.terminal?.type("echo app deployed\r") }
            ck("[$lang] 1.23 all tabs: negative control: output in that tab does", found(n0, "deployed"))
            closeAll()
        }
    } finally {
        sw { if (Broadcast.isOn(engine)) Broadcast.stop(); app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }

    // ---- own words to colour: the fields in Settings → Terminal, then the output
    try {
        sw { tp.update { it.copy(highlightWords = true, redWords = "", yellowWords = "") } }
        val mid = content(w).let { java.awt.Point(it.x + it.width * 2 / 3, it.y + it.height / 2) }
        for (lang in listOf("en", "zh_TW")) {
            sw { tp.update { it.copy(redWords = "", yellowWords = "") } }
            UiProbe.rects.remove("set-red-words"); UiProbe.rects.remove("set-yellow-words")
            sw { app.setLanguage(lang); app.toast(""); app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.TERMINAL }
            ck("[$lang] 1.23 own words: the fields show", waitUntil(5_000) { UiProbe.rects["set-red-words"] != null && UiProbe.rects["set-yellow-words"] != null })
            reveal(w, "set-yellow-words", mid)
            ck("[$lang] 1.23 own words: … inside the window", steadyRect("set-red-words") != null && inside(w, "set-red-words") && inside(w, "set-yellow-words"))
            val red = tr("set.own_red"); val yellow = tr("set.own_yellow")
            ck("[$lang] 1.23 own words: labels read right ($red / $yellow)",
                if (lang == "en") red == "Also colour red" && yellow == "Also colour yellow" else red == "也標成紅色" && yellow == "也標成黃色")
            ck("[$lang] 1.23 own words: the note is in this language", lang == "en" || tr("set.own_words.d").any { it.code > 0x2E80 })
            ck("[$lang] 1.23 own words: a click in the red field", clickUntil(w, "set-red-words", 3_000) { sw2 { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner != null } })
            Thread.sleep(300)
            // "oom" as well, so "room" and oom.log below are real negatives (whole words only)
            typeKeys("oomkilled, oom, out of memory")
            ck("[$lang] 1.23 own words: typing there saves it (${tp.values.redWords})", waitUntil(3_000) { tp.values.redWords == "oomkilled, oom, out of memory" })
            ck("[$lang] 1.23 own words: a click in the yellow field", clickUntil(w, "set-yellow-words", 3_000) { true })
            Thread.sleep(300)
            typeKeys("retrying")
            ck("[$lang] 1.23 own words: … and the yellow one (${tp.values.yellowWords})", waitUntil(3_000) { tp.values.yellowWords == "retrying" })
            if (lang == "zh_TW") shot(w, File(out, "9e-own-words-setting-zh.png"), 200)

            sw { app.nav = Nav.SESSIONS; app.connect(lab) }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.23 own words: tab connects", waitUntil(40_000) { live(t) })
            val hl = t?.terminal?.highlights
            fun marked() = hl?.marked().orEmpty()
            fun wordsOf(line: String) = marked().filter { it.first == line }.map { it.second }
            val bad = "pod web1 OOMKilled, retrying"
            val slow = "connect: retrying in 5s"
            val fine = "cat /var/log/oom.log /var/log/oomkilled.log"
            val room = "room for more"
            sw { t?.terminal?.type("echo $bad\r") }
            // a line gets one colour: its first red word (a red word of yours wins over a yellow one)
            ck("[$lang] 1.23 own words: a red word of yours is coloured (${marked()})", waitUntil(5_000) { wordsOf(bad) == listOf(listOf("OOMKilled")) })
            sw { t?.terminal?.type("echo $slow\r") }
            ck("[$lang] 1.23 own words: … and a yellow one", waitUntil(5_000) { wordsOf(slow) == listOf(listOf("retrying")) })
            val lv = hl?.let { h -> sw2 { h.markedLevels() } }.orEmpty()
            ck("[$lang] 1.23 own words: … red and yellow (${lv.filter { it.first == bad || it.first == slow }})",
                lv.filter { it.first == bad }.map { it.second } == listOf(OutputWords.Level.ERROR) && lv.filter { it.first == slow }.map { it.second } == listOf(OutputWords.Level.WARNING))
            sw { t?.terminal?.type("echo kernel: Out of memory\r") }
            ck("[$lang] 1.23 own words: a phrase of several words", waitUntil(5_000) { wordsOf("kernel: Out of memory") == listOf(listOf("Out of memory")) })
            sw { t?.terminal?.type("echo $fine\r"); t?.terminal?.type("echo $room\r") }
            waitUntil(5_000) { lines(t, fine) >= 1 && lines(t, room) >= 1 }
            ck("[$lang] 1.23 own words: negative control: file names and \"room\" aren't coloured by \"oom\" (${marked()})", settled(t, 400, 5_000) && wordsOf(fine).all { it.isEmpty() } && wordsOf(room).all { it.isEmpty() })
            sw { t?.terminal?.type("echo oom score 900\r") }
            ck("[$lang] 1.23 own words: … while \"oom\" on its own is (${marked()})", waitUntil(5_000) { wordsOf("oom score 900") == listOf(listOf("oom")) })
            // a word added later colours a line already on screen (once typing in the field pauses)
            val disk = "disk slow"
            sw { t?.terminal?.type("echo $disk\r") }
            waitUntil(5_000) { lines(t, disk) >= 1 }
            ck("[$lang] 1.23 own words: before \"slow\" is added, the line is plain (${marked()})", settled(t, 400, 5_000) && wordsOf(disk).all { it.isEmpty() })
            sw { tp.update { it.copy(yellowWords = "retrying, slow") } }
            ck("[$lang] 1.23 own words: added, the line already shown turns yellow (${marked()})",
                waitUntil(6_000) { wordsOf(disk) == listOf(listOf("slow")) && hl?.let { h -> sw2 { h.markedLevels() } }.orEmpty().filter { it.first == disk }.map { it.second } == listOf(OutputWords.Level.WARNING) })
            if (lang == "zh_TW") shot(w, File(out, "9f-own-words-zh.png"), 200)
            // a Chinese word, set in Settings the way a Chinese keyboard would
            sw { tp.update { it.copy(redWords = "oomkilled, 逾時") } }
            sw { t?.terminal?.type("echo 連線逾時\r") }
            ck("[$lang] 1.23 own words: a Chinese word (${marked()})", waitUntil(5_000) { wordsOf("連線逾時").singleOrNull()?.singleOrNull()?.replace(OutputWords.DWC.toString(), "") == "逾時" })
            // emptied: only the built-in list is left, the lines already shown lose the colour
            sw { tp.update { it.copy(redWords = "", yellowWords = "") } }
            ck("[$lang] 1.23 own words: emptied, the colours go (${marked()})", waitUntil(5_000) { wordsOf(bad).all { it.isEmpty() } && wordsOf("連線逾時").all { it.isEmpty() } })
            // off: the fields are kept but not used
            sw { tp.update { it.copy(redWords = "oomkilled", highlightWords = false) } }
            ck("[$lang] 1.23 own words: with colouring off, not even yours", waitUntil(5_000) { marked().isEmpty() })
            sw { tp.update { it.copy(highlightWords = true) } }
            ck("[$lang] 1.23 own words: on again, back", waitUntil(5_000) { wordsOf(bad) == listOf(listOf("OOMKilled")) })
            closeAll()
        }
    } finally {
        sw { tp.update { before }; app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }

    // ---- the smallest window: chip + glance + a hint still leave Disconnect; the tab's own reported name isn't "another"
    val glance = "@L\n0.42 0.30 0.25 1/123 4567\n@M\nMemTotal: 8000000 kB\nMemAvailable: 4000000 kB\n@C\n4\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/sda1 100 61 39 61% /\n"
    val size0 = sw2 { w.size }
    G.everyMs = 1_500
    homeName = "quiet-box"
    try {
        for (lang in listOf("en", "zh_TW")) {
            glanceAnswer = glance
            sw { tp.update { it.copy(serverGlance = true) }; app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.23 narrow: tab connects", waitUntil(40_000) { live(t) })
            t!!
            sw { w.setSize(com.lulabs.consolu.desktop.platform.WindowMemory.MIN_W, w.height); w.validate() }
            ck("[$lang] 1.23 narrow: the window is at its smallest width (${sw2 { w.width }})", waitUntil(4_000) { sw2 { w.width } <= com.lulabs.consolu.desktop.platform.WindowMemory.MIN_W + 2 })
            sw { engine.watchFor(t.id, "a fairly long line of text to wait for in the output") }
            ck("[$lang] 1.23 narrow: chip and glance both show", waitUntil(10_000) { "watch-chip" in UiProbe.shown && "server-glance" in UiProbe.shown })
            steadyRect("watch-chip")
            at(w, "watch-chip")?.let { move(java.awt.Point(it.x + 20, it.y + 20)); move(it) }
            ck("[$lang] 1.23 narrow: hovering the chip shows its hint (${UiProbe.texts["chrome-hint"]})", waitUntil(4_000) { UiProbe.texts["chrome-hint"] == tr("watch.chip.hint", "a fairly long line of text to wait for in the output") })
            Thread.sleep(600)
            ck("[$lang] 1.23 narrow: Disconnect is still inside the window (${UiProbe.rects["session-disconnect"]})", steadyRect("session-disconnect") != null && inside(w, "session-disconnect"))
            ck("[$lang] 1.23 narrow: … and so is the chip's ×", inside(w, "watch-stop"))
            narrowChrome("[$lang] 1.23 narrow", w, t)
            if (lang == "zh_TW") shot(w, File(out, "9g-narrow-chip-zh.png"), 200)
            // narrower still: a screen narrower than 960 logical pixels (1920x1080 at 250 % is 768) caps the window
            // below its minimum; the chip and the glance give way there too. 1.24.0: the minimum guard is lowered with it.
            try {
                sw { com.lulabs.consolu.desktop.platform.MinSizeGuard.min = java.awt.Dimension(560, com.lulabs.consolu.desktop.platform.WindowMemory.MIN_H)
                    w.minimumSize = java.awt.Dimension(560, com.lulabs.consolu.desktop.platform.WindowMemory.MIN_H); w.setSize(600, w.height); w.validate() }
                ck("[$lang] 1.23 narrower: the window is 600 wide (${sw2 { w.width }})", waitUntil(4_000) { sw2 { w.width } <= 602 })
                Thread.sleep(800)
                ck("[$lang] 1.23 narrower: the chip still shows", "watch-chip" in UiProbe.shown && steadyRect("watch-chip") != null && inside(w, "watch-chip") && inside(w, "watch-stop"))
                // 1.24.0 (review S5): the glance too, not only where it sits when it happens to show
                ck("[$lang] 1.23 narrower: the glance still shows", waitUntil(4_000) { "server-glance" in UiProbe.shown })
                narrowChrome("[$lang] 1.23 narrower", w, t)
                if (lang == "zh_TW") shot(w, File(out, "9h-narrower-chip-zh.png"), 200)
            } finally {
                sw { com.lulabs.consolu.desktop.platform.MinSizeGuard.min = java.awt.Dimension(com.lulabs.consolu.desktop.platform.WindowMemory.MIN_W, com.lulabs.consolu.desktop.platform.WindowMemory.MIN_H)
                    w.minimumSize = java.awt.Dimension(com.lulabs.consolu.desktop.platform.WindowMemory.MIN_W, com.lulabs.consolu.desktop.platform.WindowMemory.MIN_H) }
            }
            move(java.awt.Point(content(w).x + 40, content(w).y + content(w).height / 2))
            sw { engine.stopWatch(t.id); w.setSize(size0); w.validate() }
            waitUntil(4_000) { sw2 { w.width } >= size0.width - 2 }

            // the tab's shell reports its machine as quiet-box (not the saved name or address): an ssh to quiet-box, a
            // shell that reports nothing itself, is this same server
            val plain = tr("glance.load", "0.42") + " · " + tr("glance.mem", 50) + " · " + tr("glance.disk", 61)
            ck("[$lang] 1.23 own name: the glance is plain (${UiProbe.texts["server-glance"]})", waitUntil(10_000) { UiProbe.texts["server-glance"] == plain })
            ck("[$lang] 1.23 own name: the tab's shell reported quiet-box (${t.cwdHost})", waitUntil(4_000) { t.cwdHost == "quiet-box" })
            // typed for real: telling that the shell went into another ssh goes by what you type
            ck("[$lang] 1.23 own name: the terminal has the keyboard", focusPane(engine, t))
            typeKeys("ssh quiet-box\n")
            ck("[$lang] 1.23 own name: the shell is on quiet-box", waitUntil(5_000) { lines(t, "Welcome to quiet-box") >= 1 } && waitUntil(4_000) { t.terminal?.nested?.away() != null })
            Thread.sleep(2_500)
            ck("[$lang] 1.23 own name: not named as another server (${UiProbe.texts["server-glance"]})", UiProbe.texts["server-glance"] == plain)
            sw { t.terminal?.type("exit\r") }
            waitUntil(5_000) { screenOf(t).contains("Connection to quiet-box closed") }
            // negative control: a server of another name: the figures are named as the tab's
            focusPane(engine, t)
            typeKeys("ssh quiet-db2\n")
            ck("[$lang] 1.23 own name: negative control: another server, the figures say whose (${UiProbe.texts["server-glance"]})",
                waitUntil(6_000) { UiProbe.texts["server-glance"] == G.text(G.parse(glance)!!, G.prefix(t.host.displayName)) })
            sw { t.terminal?.type("exit\r") }
            closeAll()
        }
    } finally {
        glanceAnswer = null
        homeName = "localhost"
        G.everyMs = G.EVERY_MS
        sw { w.setSize(size0); tp.update { before }; app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }
}

/**
 * 1.24.0: times in Log to file (the Settings → Terminal switch, a real click), the find bar's font following its text,
 * and the window kept at its minimum when the platform lets it go smaller. EN + 繁中, each with a negative control.
 */
private fun batch124Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    fun tr(k: String, vararg a: Any) = com.lulabs.consolu.desktop.i18n.tr(k, *a)
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    val tp = com.lulabs.consolu.desktop.term.TerminalPrefs.get()
    val before = tp.values
    val dir = java.nio.file.Files.createTempDirectory("consolu-124").toFile()
    val stamp = Regex("""^\[\d{4}-\d\d-\d\d \d\d:\d\d:\d\d] """)
    val guard = com.lulabs.consolu.desktop.platform.MinSizeGuard
    val minW = com.lulabs.consolu.desktop.platform.WindowMemory.MIN_W
    val minH = com.lulabs.consolu.desktop.platform.WindowMemory.MIN_H
    val size0 = sw2 { w.size }
    closeAll()
    try {
        for (lang in listOf("en", "zh_TW")) {
            sw { tp.update { it.copy(logTimes = false) }; app.setLanguage(lang); app.toast(""); app.nav = Nav.SESSIONS }

            // ---- Settings → Terminal: the switch, found where it is now and clicked for real
            val mid = content(w).let { java.awt.Point(it.x + it.width * 2 / 3, it.y + it.height / 2) }
            UiProbe.rects.remove("set-log-times")
            sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.TERMINAL }
            ck("[$lang] 1.24 log times: the switch shows in Settings → Terminal", waitUntil(5_000) { UiProbe.rects["set-log-times"] != null })
            steadyRect("set-log-times")
            reveal(w, "set-log-times", mid)
            ck("[$lang] 1.24 log times: … inside the window", steadyRect("set-log-times") != null && inside(w, "set-log-times"))
            val label = tr("set.log_times")
            ck("[$lang] 1.24 log times: its label reads right ($label)",
                if (lang == "en") label == "Start each line in Log to file with the time" else label == "記錄到檔案時，在每一行前面加上時間")
            var on = false
            for (i in 1..3) {
                steadyRect("set-log-times")
                atFrac(w, "set-log-times", 0.25)?.let { p -> move(java.awt.Point(p.x + 30, p.y + 30)); move(p); press(InputEvent.BUTTON1_DOWN_MASK) }
                if (waitUntil(2_000) { tp.values.logTimes }) { on = true; break }
            }
            ck("[$lang] 1.24 log times: On turns it on", on)
            if (lang == "zh_TW") shot(w, File(out, "9i-log-times-setting-zh.png"), 200)
            sw { app.nav = Nav.SESSIONS; app.connect(lab) }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.24 log times: tab connects", waitUntil(40_000) { live(t) })
            t!!
            val timed = File(dir, "timed-$lang.log")
            sw { engine.startLogTo(t.id, timed) }
            ck("[$lang] 1.24 log times: logging starts", waitUntil(3_000) { t.terminal?.logFile != null })
            focusPane(engine, t)
            typeKeys("echo stamped124\n")
            waitUntil(5_000) { lines(t, "stamped124") >= 1 }
            Thread.sleep(600)
            sw { engine.stopLog(t.id) }
            waitUntil(3_000) { t.terminal?.logFile == null }
            val tl = if (timed.isFile) timed.readText().lines() else emptyList()
            val hit = tl.firstOrNull { it.endsWith("] stamped124") }
            ck("[$lang] 1.24 log times: the output line starts with its time ($hit)", hit != null && stamp.containsMatchIn(hit))
            ck("[$lang] 1.24 log times: every line has a time (${tl.count { it.isNotEmpty() }} lines)", tl.isNotEmpty() && tl.filter { it.isNotEmpty() }.all { stamp.containsMatchIn(it) })
            val today = java.time.LocalDate.now().toString()
            ck("[$lang] 1.24 log times: it's today's date", hit?.startsWith("[$today ") == true || hit?.startsWith("[" + java.time.LocalDate.now().minusDays(1)) == true)
            // negative control: switched off, a new log has no times
            sw { tp.update { it.copy(logTimes = false) } }
            val plain = File(dir, "plain-$lang.log")
            sw { engine.startLogTo(t.id, plain) }
            waitUntil(3_000) { t.terminal?.logFile != null }
            focusPane(engine, t)
            typeKeys("echo plain124\n")
            waitUntil(5_000) { lines(t, "plain124") >= 1 }
            Thread.sleep(600)
            sw { engine.stopLog(t.id) }
            waitUntil(3_000) { t.terminal?.logFile == null }
            val pl = if (plain.isFile) plain.readText().lines() else emptyList()
            ck("[$lang] 1.24 log times: negative control: off, no times (${pl.firstOrNull { it.contains("plain124") && !it.contains("echo") }})",
                pl.any { it.trimEnd() == "plain124" } && pl.none { stamp.containsMatchIn(it) })

            // ---- the find bar: English keeps the UI face, Chinese gets a face that draws it
            focusPane(engine, t)
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_F)
            ck("[$lang] 1.24 find: the find bar opens", waitUntil(4_000) { sw2 { t.terminal?.findFontsForTest() } != null })
            val ui = com.lulabs.consolu.desktop.ui.theme.SwingFonts.base(java.awt.Font.PLAIN, 13)
            typeKeys("stamped")
            ck("[$lang] 1.24 find: English stays in the UI face (${sw2 { t.terminal?.findFontsForTest() }?.second?.family})",
                waitUntil(4_000) { sw2 { t.terminal?.findFontsForTest() }?.let { it.first == "stamped" && it.second.family == ui.family } == true })
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A)
            setClip("連線逾時")
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
            val zhOk = waitUntil(4_000) { sw2 { t.terminal?.findFontsForTest() }?.let { it.first == "連線逾時" && it.second.canDisplayUpTo("連線逾時") == -1 } == true }
            val zhFace = sw2 { t.terminal?.findFontsForTest() }?.second?.family
            ck("[$lang] 1.24 find: Chinese search text draws ($zhFace)", zhOk)
            // where the UI face has no Chinese (Segoe UI on Windows), the field really switched face
            if (ui.canDisplayUpTo("連線逾時") != -1) ck("[$lang] 1.24 find: … in another face than ${ui.family} ($zhFace)", zhFace != null && zhFace != ui.family)
            val count = sw2 { t.terminal?.findFontsForTest() }
            val countText = sw2 { t.terminal?.findCountForTest() }.orEmpty().trim()
            ck("[$lang] 1.24 find: the count draws too ($countText)", count != null && count.third.canDisplayUpTo(countText) == -1)
            if (lang == "zh_TW") shot(w, File(out, "9j-find-font-zh.png"), 200)
            chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A)
            typeKeys("back")
            ck("[$lang] 1.24 find: negative control: back to English, back to the UI face",
                waitUntil(4_000) { sw2 { t.terminal?.findFontsForTest() }?.let { it.first == "back" && it.second.family == ui.family } == true })
            chord(KeyEvent.VK_ESCAPE)
            waitUntil(3_000) { sw2 { t.terminal?.findFontsForTest() } == null }

            // ---- the window under its minimum: the platform lets it go to 700, the guard puts it back
            val fixes0 = guard.fixes
            try {
                sw { w.minimumSize = java.awt.Dimension(560, minH); w.setSize(700, w.height); w.validate() }
                val back = waitUntil(4_000) { sw2 { w.width } >= minW - 1 } && guard.fixes > fixes0
                ck("[$lang] 1.24 minimum: a window let go to 700 comes back to ${minW} (${sw2 { w.width }})", back)
                // negative control: with the guard's minimum lowered too, 700 stays
                sw { guard.min = java.awt.Dimension(560, minH); w.setSize(700, w.height); w.validate() }
                Thread.sleep(800)
                ck("[$lang] 1.24 minimum: negative control: a lower minimum keeps 700 (${sw2 { w.width }})", sw2 { w.width } in 698..702)
            } finally {
                sw { guard.min = java.awt.Dimension(minW, minH); w.minimumSize = java.awt.Dimension(minW, minH); w.setSize(size0); w.validate() }
                waitUntil(4_000) { sw2 { w.width } >= size0.width - 2 }
            }
            closeAll()
        }
    } finally {
        sw { guard.min = java.awt.Dimension(minW, minH); w.minimumSize = java.awt.Dimension(minW, minH); w.setSize(size0); tp.update { before }; app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
        dir.deleteRecursively()
    }
}

/**
 * 1.25.0: Tell me when it goes quiet: tab menu (a real right-click and click) → the chip; nothing said while nothing
 * moved, nor while lines keep coming; said once when they stop; a status-bar clock that redraws by moving the cursor
 * doesn't keep it busy; × and the menu's Stop end it; a tab in the back gets its dot (EN + 繁中).
 */
private fun batch125Check(app: AppState, engine: SessionEngine, lab: Host, w: java.awt.Window, out: File) {
    fun tr(k: String, vararg a: Any) = com.lulabs.consolu.desktop.i18n.tr(k, *a)
    fun closeAll() { sw { engine.closeTabs(engine.tabObjects.map { it.id }) }; waitUntil(5_000) { engine.tabObjects.isEmpty() } }
    val secs = 4
    val quietSaid = tr("quiet.found", secs)
    fun said(n0: Int) = engine.noticeLog.drop(n0).any { it.second.endsWith(tr("quiet.found", secs)) }
    closeAll()
    sw { engine.quietMsForTest = secs * 1_000L }
    try {
        for (lang in listOf("en", "zh_TW")) {
            sw { app.setLanguage(lang); app.toast(""); app.connect(lab); app.nav = Nav.SESSIONS; app.setTheme(if (lang == "zh_TW") Theme.LIGHT else Theme.DARK) }
            val t = engine.tabObjects.firstOrNull { it.host.id == lab.id }
            ck("[$lang] 1.25 quiet: tab connects", waitUntil(40_000) { live(t) })
            t!!
            // ---- the tab menu, clicked where the item is now
            val item = tabMenuItem(w, t, tr("quiet.menu"))
            ck("[$lang] 1.25 quiet: the tab menu offers ${tr("quiet.menu")}", item != null)
            item?.let { move(it); press(InputEvent.BUTTON1_DOWN_MASK) }
            ck("[$lang] 1.25 quiet: a click starts waiting", waitUntil(4_000) { t.quieting })
            ck("[$lang] 1.25 quiet: the chip says so (${UiProbe.texts["quiet-chip"]})", waitUntil(5_000) { "quiet-chip" in UiProbe.shown && UiProbe.texts["quiet-chip"] == tr("quiet.chip") })
            ck("[$lang] 1.25 quiet: … inside the window", inside(w, "quiet-chip"))
            ck("[$lang] 1.25 quiet: the menu now offers ${tr("quiet.menu.stop")}", sw2 { com.lulabs.consolu.desktop.session.TabMenu.entries(engine, t).any { it.first == "quiet.menu.stop" } })
            ck("[$lang] 1.25 quiet: the check runs once a second while it waits", engine.quietTicking)
            if (lang == "zh_TW") shot(w, File(out, "9k-quiet-chip-zh.png"), 200)
            // negative control: nothing has moved yet, so a still screen isn't "quiet"
            val n0 = engine.noticeLog.size
            Thread.sleep((secs + 2) * 1_000L)
            ck("[$lang] 1.25 quiet: negative control: nothing moved, nothing said (${engine.noticeLog.drop(n0)})",
                !said(n0) && t.quieting && engine.quietTicking && sw2 { t.terminal!!.quietWatch.waitingForOutput })
            // lines every 500 ms for 4 s: busy; then they stop: said once
            focusPane(engine, t)
            typeKeys("ticks 8 500 job\n")
            ck("[$lang] 1.25 quiet: the job prints", waitUntil(6_000) { lines(t, "job 7") >= 1 })
            ck("[$lang] 1.25 quiet: negative control: not while lines keep coming", !said(n0) && t.quieting && engine.quietTicking && !sw2 { t.terminal!!.quietWatch.waitingForOutput })
            ck("[$lang] 1.25 quiet: the job ends", waitUntil(6_000) { lines(t, "job done") >= 1 })
            // the watch's own clock, read on every poll until it fires: the longest stillness it saw before saying so
            var stillest = 0L
            ck("[$lang] 1.25 quiet: … and once it's still, it says so (${engine.noticeLog.drop(n0)})",
                waitUntil((secs + 6) * 1_000L) { sw2 { t.terminal!!.quietWatch.stillFor }?.let { stillest = maxOf(stillest, it) }; said(n0) })
            ck("[$lang] 1.25 quiet: … after $secs s of quiet, not before (${stillest} ms still when last seen waiting)", stillest >= (secs - 2) * 1_000L && stillest < secs * 1_000L + 3_000)
            val said0 = engine.noticeLog.drop(n0).lastOrNull()?.second.orEmpty()
            ck("[$lang] 1.25 quiet: … in this language ($said0)", if (lang == "en") said0.endsWith("Output went quiet (nothing new for $secs s)") else said0.endsWith("輸出停下來了（$secs 秒沒有新內容）"))
            ck("[$lang] 1.25 quiet: … and the wait ends (chip gone)", !t.quieting && waitUntil(4_000) { "quiet-chip" !in UiProbe.shown })
            if (lang == "zh_TW") shot(w, File(out, "9l-quiet-found-zh.png"), 200)
            val n1 = engine.noticeLog.size
            typeKeys("echo again\n")
            Thread.sleep((secs + 2) * 1_000L)
            ck("[$lang] 1.25 quiet: once only: the next quiet says nothing", engine.noticeLog.drop(n1).none { it.second.endsWith(quietSaid) } && !t.quieting && !sw2 { t.terminal!!.quietWatch.armed })

            // ---- a status-bar clock redrawn every second (cursor moves, no line break) doesn't keep it busy
            sw { engine.quietFor(t.id) }
            val n2 = engine.noticeLog.size
            focusPane(engine, t)
            typeKeys("clockbar 12\n")
            ck("[$lang] 1.25 quiet: with a clock ticking, it still goes quiet", waitUntil((secs + 7) * 1_000L) { said(n2) })
            ck("[$lang] 1.25 quiet: … while the clock is still running", lines(t, "clocked") == 0)
            waitUntil(12_000) { lines(t, "clocked") >= 1 }

            // ---- × on the chip stops it, clicked where it is now
            sw { engine.quietFor(t.id) }
            ck("[$lang] 1.25 quiet: waiting again", waitUntil(4_000) { UiProbe.rects.containsKey("quiet-stop") && "quiet-chip" in UiProbe.shown })
            ck("[$lang] 1.25 quiet: × stops waiting (${UiProbe.rects["quiet-stop"]})", clickUntil(w, "quiet-stop", 3_000) { !t.quieting } && waitUntil(4_000) { "quiet-chip" !in UiProbe.shown })
            val n3 = engine.noticeLog.size
            focusPane(engine, t)
            typeKeys("ticks 2 200 two\n")
            waitUntil(5_000) { lines(t, "two done") >= 1 }
            Thread.sleep((secs + 2) * 1_000L)
            ck("[$lang] 1.25 quiet: … and the quiet after it says nothing", engine.noticeLog.drop(n3).none { it.second.endsWith(quietSaid) } && !sw2 { t.terminal!!.quietWatch.armed })

            // ---- the menu's Stop entry, clicked for real
            sw { engine.quietFor(t.id) }
            val stopItem = tabMenuItem(w, t, tr("quiet.menu.stop"))
            ck("[$lang] 1.25 quiet: the menu offers ${tr("quiet.menu.stop")}", stopItem != null)
            stopItem?.let { move(it); press(InputEvent.BUTTON1_DOWN_MASK) }
            ck("[$lang] 1.25 quiet: … and it stops waiting", waitUntil(4_000) { !t.quieting })
            ck("[$lang] 1.25 quiet: with nothing waiting, the once-a-second check stops", waitUntil(4_000) { !engine.quietTicking })

            // ---- a tab in the back: the notice and its dot
            val t2 = sw2 { engine.duplicate(t.id) }
            ck("[$lang] 1.25 quiet: a second tab opens in front", waitUntil(40_000) { live(t2) && engine.activeId == t2?.id })
            sw { engine.quietFor(t.id); t.bellBadge = false; t.terminal?.type("ticks 3 300 back\r") }
            val n4 = engine.noticeLog.size
            ck("[$lang] 1.25 quiet: a tab in the back says so too", waitUntil((secs + 8) * 1_000L) { said(n4) })
            ck("[$lang] 1.25 quiet: … and gets its dot", t.bellBadge)
            val qKeys = listOf("quiet.menu", "quiet.menu.stop", "quiet.chip", "quiet.chip.hint", "quiet.found", "wn.quiet", "wn.quiet.d")
            ck("[$lang] 1.25 quiet: strings are in this language (${tr("quiet.menu")})",
                if (lang == "en") qKeys.all { k -> tr(k, 30).none { it.code > 0x2E80 } && tr(k, 30) != k } else listOf("quiet.menu", "quiet.menu.stop", "quiet.chip", "quiet.chip.hint", "quiet.found", "wn.quiet", "wn.quiet.d").all { k -> tr(k, 30).any { it.code > 0x2E80 } })
            ck("[$lang] 1.25 quiet: the notice names the seconds ($quietSaid)", quietSaid.contains("$secs"))
            closeAll()
        }
    } finally {
        sw { engine.quietMsForTest = null; app.setTheme(Theme.DARK); app.setLanguage("en"); app.toast(""); app.nav = Nav.SESSIONS }
        closeAll()
    }
}
