package com.lulabs.consolu.desktop.shots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Screenshot harness for lane A (build host + Xvfb only): connects to the test bed, shows the terminal, the Files
 * panel, the Forwards panel and the editor (and its review step) in dark and light, and writes PNGs to args[0].
 * Run: `xvfb-run -s "-screen 0 4200x2800x24" ./gradlew :desktop:laneAShots -PshotsOut=/tmp/shots`.
 */
private class MemCipher : VaultCipher {
    override val keyAlias = "shots_memory_key"
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    override fun seal(plain: ByteArray, aad: ByteArray): Sealed {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)); c.updateAAD(aad)
        return Sealed(iv, c.doFinal(plain))
    }
    override fun open(sealed: Sealed, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.iv)); c.updateAAD(aad)
        return c.doFinal(sealed.ciphertext)
    }
    override fun destroyKey() {}
}

private var darkTheme by mutableStateOf(true)
@Volatile private var mainWindow: java.awt.Window? = null

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/laneA-shots" }).apply { mkdirs() }
    if (args.getOrNull(1) == "zh") I18n.lang = I18n.Lang.ZH_TW
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-shots").toFile()
    val stores = AppStores(dir, Notifier { it.run() }, MemCipher(), "shots")
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "bed", "import", false).id } finally { raw.fill(0) }
    val host = stores.hosts.save(Host(id = "shots", name = "Test bed", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = HostAuth.Key(keyId),
        forwards = listOf(ForwardSpec("f1", ForwardKind.LOCAL, 18080, "consolu-testbed-echo", 8080, label = "Echo web", autoStart = true))))
    val engine = SessionEngine(stores, object : ShellCallbacks {
        override fun openBrowser(url: String) {}
        override fun notify(message: String) { println("notify: $message") }
    })
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }

    Thread { try { drive(engine, host, out) } catch (t: Throwable) { t.printStackTrace() } finally {
        engine.shutdown(); dir.deleteRecursively(); exitProcess(0)
    } }.apply { isDaemon = true }.start()

    application(exitProcessOnExit = false) {
        val st = rememberWindowState(size = DpSize(1240.dp, 780.dp), position = WindowPosition(Alignment.TopStart))
        Window(onCloseRequest = ::exitApplication, state = st, title = "Consolu") {
            mainWindow = window
            com.lulabs.consolu.desktop.ui.theme.ConsoluTheme(com.lulabs.consolu.desktop.ui.theme.tokensFor(darkTheme, null)) {
                engine.Area(Modifier.fillMaxSize())
            }
        }
    }
}

private fun capture(w: java.awt.Window, file: File) {
    Thread.sleep(700)
    var r: Rectangle? = null
    SwingUtilities.invokeAndWait { w.toFront() }
    Thread.sleep(900)
    // settle: wait until the reported position stops moving (no window manager under Xvfb)
    var last: java.awt.Point? = null
    repeat(20) {
        var p: java.awt.Point? = null
        SwingUtilities.invokeAndWait { p = (w as? javax.swing.RootPaneContainer)?.contentPane?.takeIf { it.isShowing }?.locationOnScreen }
        if (p != null && p == last) return@repeat
        last = p; Thread.sleep(300)
    }
    Thread.sleep(600)
    // the content pane's on-screen position (Xvfb has no window manager: Window.bounds can lag the real position)
    SwingUtilities.invokeAndWait {
        val cp = (w as? javax.swing.RootPaneContainer)?.contentPane
        r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds
    }
    val mr = Robot().createMultiResolutionScreenCapture(r!!)
    val img = mr.resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", file)
    println("shot ${file.name} ${img.width}x${img.height}")
}

private fun waitFor(ms: Long, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end && !cond()) Thread.sleep(100)
}

private fun drive(engine: SessionEngine, host: Host, out: File) {
    waitFor(20_000) { mainWindow?.isShowing == true }
    lateinit var tab: Tab
    SwingUtilities.invokeAndWait { tab = engine.openTab(host) }
    waitFor(30_000) { tab.state == TabState.CONNECTED && tab.connector != null }
    Thread.sleep(1500)
    // a file to edit + a little colour / CJK / truecolor in the terminal
    val s = run { var x: SftpSession? = null; SwingUtilities.invokeAndWait { x = engine.files(tab) }; x!! }
    waitFor(20_000) { s.phase == SftpSession.Phase.READY }
    val conf = "server {\n    listen 8080;\n    server_name example.internal;\n    # 中文註解：寬字元測試\n    location / {\n        proxy_pass http://127.0.0.1:3000;\n    }\n}\n"
    s.fs!!.mkdir(s.home.trimEnd('/') + "/shots-demo").let { }
    s.fs!!.upload(conf.toByteArray().inputStream(), conf.toByteArray().size.toLong(), s.home.trimEnd('/') + "/shots-demo/site.conf", ConflictPolicy.REPLACE)
    s.fs!!.upload("{\"name\": \"consolu\", \"debug\": false}\n".byteInputStream(), 36, s.home.trimEnd('/') + "/shots-demo/app.json", ConflictPolicy.REPLACE)
    SwingUtilities.invokeAndWait { s.refresh() }
    engine.sendToActive("clear; ls -la --color=always ~ | head -12; printf '\\e[1;32m256:\\e[0m '; for i in 16 52 88 124 160 196 202 208 214 220 226 190 154 118 82 46; do printf \"\\e[48;5;\${i}m  \"; done; printf '\\e[0m\\n\\e[38;2;255;120;40mtruecolor 24-bit\\e[0m  中文寬字元 測試 ✓  https://getconsolu.example/docs\\n'", true)
    Thread.sleep(2500)

    for (theme in listOf("dark", "light")) {
        SwingUtilities.invokeAndWait { darkTheme = theme == "dark"; tab.panel = SidePanel.NONE }
        Thread.sleep(1200)
        capture(mainWindow!!, File(out, "terminal-$theme.png"))
        SwingUtilities.invokeAndWait { tab.panel = SidePanel.FILES }
        SwingUtilities.invokeAndWait { s.cd(s.home.trimEnd('/') + "/shots-demo") }
        Thread.sleep(1500)
        capture(mainWindow!!, File(out, "files-$theme.png"))
        SwingUtilities.invokeAndWait { tab.panel = SidePanel.FORWARDS }
        Thread.sleep(2000)
        capture(mainWindow!!, File(out, "forwards-$theme.png"))
        SwingUtilities.invokeAndWait { tab.panel = SidePanel.FILES; engine.openEditor(tab, s.home.trimEnd('/') + "/shots-demo/site.conf") }
        waitFor(15_000) { engine.editors.open.firstOrNull()?.doc?.phase == com.lulabs.consolu.desktop.edit.EditorDoc.Phase.READY }
        Thread.sleep(1500)
        val ew = java.awt.Window.getWindows().first { it.isShowing && it is java.awt.Frame && it.title.contains("site.conf") }
        // explicit move (a real XMoveWindow) so AWT's idea of the position matches the X server's
        SwingUtilities.invokeAndWait { ew.setLocation(48, 48) }
        Thread.sleep(800)
        val doc = engine.editors.open.first().doc
        SwingUtilities.invokeAndWait { doc.text = doc.text.replace("listen 8080;", "listen 8443 ssl;\n    http2 on;") }
        Thread.sleep(800)
        capture(ew, File(out, "editor-$theme.png"))
        SwingUtilities.invokeAndWait { engine.editors.closeAll() }
        Thread.sleep(600)
    }
    try { s.fs?.removeTree(s.home.trimEnd('/') + "/shots-demo") } catch (_: Exception) { }
    SwingUtilities.invokeAndWait { engine.disconnect(tab.id); tab.panel = SidePanel.NONE }
    Thread.sleep(1500)
    capture(mainWindow!!, File(out, "disconnected-light.png"))
}
