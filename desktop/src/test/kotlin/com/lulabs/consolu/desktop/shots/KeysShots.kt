package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.HostFocus
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SessionExtras
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.ssh.DotSsh
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
import com.lulabs.consolu.service.AgentAuth
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.15 keys / sessions screens: .ssh keys auto-imported + first-run "Found N keys and M hosts" card, Keys screen
 * (Import from .ssh, passphrase line), the import report, SSH config import, host editor (Use SSH agent, tmux session
 * name), tmux attach chip + Save host on a quick-connect tab, palette quick connect, Settings → Reopen tabs.
 * Uses a temp HOME/.ssh made from the test-bed key + a fresh passphrase key (never the machine's own .ssh).
 * `:desktop:keysShots -PshotsScale=1|3` (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var ksWin: java.awt.Window? = null
private val ksRes = ArrayList<String>()

private fun ksRun(vararg cmd: String): Int = try {
    val p = ProcessBuilder(*cmd).redirectErrorStream(true).start(); p.inputStream.readBytes(); p.waitFor(60, TimeUnit.SECONDS); p.exitValue()
} catch (_: Exception) { -1 }

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/keys-shots" }).apply { mkdirs() }
    val langs = args.getOrElse(1) { "en,zh_TW" }.split(',')
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-ks").toFile()
    val home = Files.createTempDirectory("consolu-ks-home").toFile()
    val ssh = File(home, ".ssh").apply { mkdirs() }
    // a temp .ssh: the bed key as id_ed25519 (+ .pub), a fresh passphrase key, a DSA-looking file, known_hosts, config
    File(secrets, "id_ed25519").copyTo(File(ssh, "id_ed25519"))
    File(ssh, "id_ed25519").setReadable(false, false); File(ssh, "id_ed25519").setReadable(true, true)
    val pub = ProcessBuilder("ssh-keygen", "-y", "-f", File(ssh, "id_ed25519").path).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }
    File(ssh, "id_ed25519.pub").writeText(pub.trim() + " lab@consolu\n")
    ksRun("ssh-keygen", "-q", "-t", "ed25519", "-N", "shots-pass-1", "-C", "work@consolu", "-f", File(ssh, "id_work").path)
    File(ssh, "id_dsa").writeText("-----BEGIN DSA PRIVATE KEY-----\nMIIBuwIBAAKBgQ==\n-----END DSA PRIVATE KEY-----\n")
    File(ssh, "known_hosts").writeText("example.test ssh-ed25519 AAAA\n")
    File(ssh, "config").writeText("""
        Host lab
          HostName 127.0.0.1
          Port 2222
          User consolu
          IdentityFile ~/.ssh/id_ed25519
        Host gateway
          HostName gateway.example.net
          User ops
        Host build
          HostName 192.0.2.40
          ProxyJump gateway
        Host nas
          HostName nas.example.org
        Host mini-nohostname
          User consolu
        Host loop
          HostName localhost
          User consolu
        Host *
          ServerAliveInterval 30
    """.trimIndent() + "\n")
    System.setProperty("consolu.sshDir", ssh.path)
    System.setProperty("user.name", "consolu")

    installSessionEngine()
    val app = AppState.create(dir)
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    DotSshUi.enabled = true
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            ksWin = w
            Thread {
                var code = 0
                try { drive(app, engine, out, langs) } catch (t: Throwable) { t.printStackTrace(); ck("harness ran to the end (${t.javaClass.simpleName}: ${t.message})", false); code = 1 } finally {
                    File(out, "checks.txt").writeText(ksRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively(); home.deleteRecursively()
                    exitProcess(if (ksRes.any { it.contains("FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private fun sw(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun waitUntil(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}
private fun ck(name: String, ok: Boolean) { synchronized(ksRes) { ksRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name") }; println("CHECK ${if (ok) "PASS" else "FAIL"} $name") }
private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun shot(w: java.awt.Window, f: File, settle: Long = 1000): BufferedImage {
    Thread.sleep(settle)
    val img = Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    println("shot ${f.name} ${img.width}x${img.height}")
    return img
}
private val robot by lazy { Robot().apply { autoDelay = 30 } }
/** A probe rect reported by the UI (waits up to [ms]). */
private fun fresh(name: String, ms: Long = 4000): Rectangle? {
    waitUntil(ms) { UiProbe.rects[name] != null }
    return UiProbe.rects[name]
}
private fun at(w: java.awt.Window, r: Rectangle, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point {
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun click(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500) }
private fun park(w: java.awt.Window) { val c = content(w); robot.mouseMove(c.x + 30, c.y + c.height - 30); Thread.sleep(200) }

private fun drive(app: AppState, engine: SessionEngine, out: File, langs: List<String>) {
    waitUntil(20_000) { ksWin?.isShowing == true }
    Thread.sleep(2500)
    val w = ksWin!!
    sw { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }

    // ---- first run: keys copied in (no prompt), the passphrase key waits, the card offers the config hosts
    sw { DotSshUi.autoImport(app) }
    ck("auto import: id_ed25519 copied into the store", waitUntil(10_000) { app.stores.keys.all().any { it.name == "id_ed25519" } })
    ck("auto import: the passphrase key waits for its passphrase", waitUntil(5_000) { DotSshUi.locked.any { it.name == "id_work" } })
    ck("auto import: DSA skipped, nothing else imported", app.stores.keys.all().size == 1)
    ck("welcome line counts 2 keys, 1 locked, 6 hosts (${DotSshUi.welcome})", waitUntil(5_000) { DotSshUi.welcome == DotSshUi.WelcomeInfo(2, 1, 6) })
    ck("welcome line + Import from SSH config on the Hosts welcome", fresh("welcome-dotssh") != null && fresh("welcome-import-config") != null)
    park(w)
    shot(w, File(out, "k01-hosts-first-run-card-dark.png"), 900)

    // ---- Keys screen: imported key + one line for the passphrase key + Import from .ssh
    sw { app.nav = Nav.KEYS }
    ck("Keys: passphrase line shown", fresh("dotssh-locked") != null)
    park(w)
    shot(w, File(out, "k02-keys-imported-dark.png"), 900)
    sw { DotSshUi.importNow(app) }
    ck("Import from .ssh: report dialog", waitUntil(6_000) { app.modals.any { it.tag == "dotssh-report" } })
    shot(w, File(out, "k03-import-report-dark.png"), 700)
    sw { app.modals.clear() }

    // passphrase prompt (same card as Import key) → imported, line gone
    sw { DotSshUi.unlockAll(app) }
    Thread.sleep(800)
    shot(w, File(out, "k04-passphrase-prompt-dark.png"), 500)
    sw { app.modals.clear() }
    val c = DotSshUi.locked.first()
    sw { DotSsh.importOne(app.stores.keys, c, "shots-pass-1".toCharArray()); DotSshUi.locked.clear() }
    ck("passphrase key imported (2 keys)", app.stores.keys.all().size == 2)

    // ---- SSH config import (Hosts ⋯ → Import from SSH config)
    sw { app.nav = Nav.HOSTS; DotSshUi.openConfigImport(app) }
    ck("SSH config dialog", waitUntil(6_000) { app.modals.any { it.tag == "ssh-config-import" } })
    Thread.sleep(800)
    // 0.1.17: each row says where this PC finds the address; an alias with no HostName that won't resolve is flagged
    ck("0.1.17 import card: 'loop' found at 127.0.0.1 on this PC", fresh("cfg-lookup-loop") != null)
    ck("0.1.17 import card: 'mini-nohostname' flagged as not found", fresh("cfg-lookup-missing-mini-nohostname") != null)
    ck("0.1.17 import card: an IP-literal HostName isn't looked up", UiProbe.rects["cfg-lookup-lab"] == null && UiProbe.rects["cfg-lookup-missing-lab"] == null)
    shot(w, File(out, "k05-ssh-config-import-dark.png"), 600)
    sw { app.modals.clear() }
    val plan = com.lulabs.consolu.desktop.ssh.SshConfigFiles.plan(app.stores.hosts.all(), app.stores.keys.all())!!
    val sel = plan.resolve(setOf("lab", "build", "nas"), mapOf("nas" to "consolu", "build" to "consolu"))
    app.stores.hosts.saveAll(sel.hosts)
    val lab = app.stores.hosts.all().first { it.name == "lab" || it.hostname == "127.0.0.1" }
    ck("config: lab signs in with id_ed25519", (lab.auth as? HostAuth.Key)?.keyId == app.stores.keys.all().first { it.name == "id_ed25519" }.id)
    ck("config: build goes through gateway (jump host added)", app.stores.hosts.all().any { it.hostname == "gateway.example.net" })

    // ---- host editor: Use SSH agent + tmux session name
    val agentHost = app.stores.hosts.save(Host(id = newId(), name = "agents-box", hostname = "127.0.0.1", port = 2222, username = "consolu",
        auth = HostAuth.Key(AgentAuth.KEY_ID), tmuxAutoAttach = true, tmuxSession = "agents", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
    sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, agentHost.id, HostFocus.PORT) }
    Thread.sleep(1500)
    run { val c = content(w); robot.mouseMove(c.x + c.width / 2, c.y + c.height / 2); Thread.sleep(200); robot.mouseWheel(4); Thread.sleep(600) }
    shot(w, File(out, "k06b-host-editor-tmux-name-dark.png"), 600)
    robot.mouseWheel(-20); Thread.sleep(400)
    park(w)
    shot(w, File(out, "k06-host-editor-agent-tmux-dark.png"), 600)
    sw { app.modals.clear() }

    // ---- tmux chip + Save host on a quick-connect tab
    sw { app.connect(lab) }
    val t1 = engine.tabObjects.first { it.host.id == lab.id }
    ck("lab connected", waitUntil(40_000) { t1.state == TabState.CONNECTED && t1.shellAttached })
    val made = java.util.concurrent.LinkedBlockingQueue<String>()
    engine.registry.exec(t1.sessionId!!, "tmux new -d -s agents; tmux new -d -s build-logs; tmux ls", 8_000, 4096) { o, f -> made.add("exit=${o?.exitCode} fail=${f?.reason}") }
    val mr = made.poll(10, TimeUnit.SECONDS)
    ck("tmux sessions made on the bed ($mr)", mr == "exit=0 fail=null")
    sw { engine.openQuick("consolu@localhost:2222") }
    val t2 = engine.tabObjects.first { it.quickSpec != null }
    ck("quick tab connected", waitUntil(40_000) { t2.state == TabState.CONNECTED && t2.shellAttached })
    ck("tmux sessions found on the quick tab", waitUntil(8_000) { SessionExtras.tmux[t2.sessionId]?.map { it.name }?.containsAll(listOf("agents", "build-logs")) == true })
    ck("extras line shown", fresh("session-extras") != null)
    park(w)
    shot(w, File(out, "k07-tmux-chip-save-host-dark.png"), 900)

    // ---- palette: user@host:port is the top item
    sw { com.lulabs.consolu.desktop.ui.openPalette(app, "deploy@203.0.113.7:2200") }
    Thread.sleep(1200)
    shot(w, File(out, "k08-palette-quick-connect-dark.png"), 500)
    sw { app.modals.clear() }

    // ---- Settings → Connections: Reopen tabs on start
    sw { app.nav = Nav.SETTINGS }
    Thread.sleep(800)
    fresh("settings-sec:CONNECTIONS")?.let { click(at(w, it)) }
    park(w)
    shot(w, File(out, "k09-settings-reopen-tabs-dark.png"), 900)

    // ---- zh-TW: Keys screen + config dialog
    if ("zh_TW" in langs) {
        sw { app.setLanguage("zh_TW"); app.nav = Nav.KEYS; DotSshUi.importNow(app) }
        waitUntil(6_000) { app.modals.any { it.tag == "dotssh-report" } }
        shot(w, File(out, "k10-import-report-zh-dark.png"), 700)
        sw { app.modals.clear(); DotSshUi.openConfigImport(app) }
        waitUntil(6_000) { app.modals.any { it.tag == "ssh-config-import" } }
        shot(w, File(out, "k11-ssh-config-import-zh-dark.png"), 800)
        sw { app.modals.clear(); app.setLanguage("en") }
    }
    val killed = java.util.concurrent.LinkedBlockingQueue<Int>()
    engine.registry.exec(t1.sessionId!!, "tmux kill-session -t agents; tmux kill-session -t build-logs; true", 8_000, 4096) { _, _ -> killed.add(1) }
    killed.poll(10, TimeUnit.SECONDS)
}
