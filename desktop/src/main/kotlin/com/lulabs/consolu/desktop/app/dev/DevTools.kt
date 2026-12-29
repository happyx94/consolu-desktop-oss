package com.lulabs.consolu.desktop.app.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.model.Snippet
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.core.power.BackupCodec
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.BackupIo
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.api.SessionTab
import com.lulabs.consolu.desktop.api.Sessions
import com.lulabs.consolu.desktop.api.SessionsFactory
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.ui.hosts.openHostEditor
import com.lulabs.consolu.desktop.ui.importer.openBackupImport
import com.lulabs.consolu.desktop.ui.openPalette
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Developer-only switches (never on by default, nothing here runs in a normal launch):
 *  -Dconsolu.dev.fakeSessions=1  a placeholder Sessions so the shell can be exercised before the real engine is merged
 *  -Dconsolu.dev.seed=1          demo hosts / keys / snippets (example.com only) when the data dir is empty
 *  -Dconsolu.dev.shots=<dir>     walk every screen × theme × language, save PNGs to <dir>, then exit
 */
object DevTools {
    private fun flag(name: String) = System.getProperty("consolu.dev.$name")?.takeIf { it.isNotBlank() }

    fun installIfRequested() {
        if (flag("fakeSessions") == "1") SessionsFactory.create = { stores, shell -> FakeSessions(stores, shell) }
    }

    fun seedIfRequested(app: AppState) {
        if (flag("seed") != "1" || app.stores.hosts.all().isNotEmpty()) return
        seed(app.stores)
    }

    fun seed(s: AppStores) {
        val now = System.currentTimeMillis()
        val k1 = s.keys.add(SshKeys.generate(KeyType.ED25519, "consolu@desk", null), "Desk PC", "generated", false, now - 86_400_000L * 12)
        s.keys.add(SshKeys.generate(KeyType.RSA, "consolu@desk", 4096), "Legacy RSA", "imported", true, now - 86_400_000L * 40)
        val bastion = s.hosts.save(Host(id = newId(), name = "bastion", hostname = "bastion.example.com", username = "ops", group = "Work",
            auth = HostAuth.Key(k1.id), createdAt = now, updatedAt = now))
        val token = s.cfIdentities.addServiceToken("Deploy bot", "ssh-web.example.com", "demo1234.access".toCharArray(), "demo-not-a-secret".toCharArray())
        s.cfIdentities.saveBrowserToken("ssh-nas.example.com", "demo.jwt.value".toByteArray(), "demo@example.com", now + 3_600_000L * 20)
        val web1 = Host(id = newId(), name = "web-1", hostname = "", username = "deploy", group = "Work", auth = HostAuth.Key(k1.id),
            forwards = listOf(ForwardSpec(newId(), ForwardKind.LOCAL, 8080, "localhost", 80, "Admin UI", autoStart = true)), createdAt = now, updatedAt = now)
            .withRoutes(listOf(
                RouteOption(RouteOption.PRIMARY_ID, "Home LAN", Route.Direct, "web-1.lan.example.com", 22, RouteCondition.ON_SUBNET, subnet = "192.168.10.0/24"),
                RouteOption("r2", "Tailnet", Route.Direct, "web-1.tail.example.com", 22, RouteCondition.ON_VPN),
                RouteOption("r3", "Cloudflare", Route.CloudflareAccess("ssh-web.example.com", AccessAuth.ServiceToken(token.id)), "localhost", 22),
            ))
        val w = s.hosts.save(web1)
        val nas = s.hosts.save(Host(id = newId(), name = "nas", hostname = "", username = "admin", group = "Home", auth = HostAuth.AskEveryTime, createdAt = now, updatedAt = now)
            .withRoutes(listOf(
                RouteOption(RouteOption.PRIMARY_ID, "", Route.Direct, "nas.example.com", 22),
                RouteOption("r2", "", Route.CloudflareAccess("ssh-nas.example.com", AccessAuth.BrowserSignIn), "localhost", 22),
            )))
        s.hosts.save(Host(id = newId(), name = "pi", hostname = "pi.example.com", port = 2222, username = "pi", group = "Home",
            route = Route.Jump(listOf(bastion.id)), auth = HostAuth.Key(k1.id), createdAt = now, updatedAt = now))
        // A trusted host key, so the editor's host-key box and Settings → Known hosts have something to show.
        val blob = Base64.getDecoder().decode(k1.publicKeyOpenSsh.split(' ')[1])
        s.knownHosts.trust(KnownHost.idFor(nas), "ssh-ed25519", blob, "nas", nas.id)
        s.snippets.save(Snippet(newId(), "Disk usage", "df -h", sendEnter = true))
        s.snippets.save(Snippet(newId(), "Follow a service log", "journalctl -fu {{unit:nginx}}", hostIds = listOf(w.id), sendEnter = true))
        s.snippets.save(Snippet(newId(), "Restart service", "sudo systemctl restart {{service}}", hostIds = listOf(w.id, bastion.id)))
        s.snippets.save(Snippet(newId(), "Who is here", "w && last -n 5", sendEnter = true))
    }

    fun startShotsIfRequested(app: AppState, window: Window) {
        val out = flag("shots")?.let { File(it) } ?: return
        out.mkdirs()
        thread(name = "dev-shots", isDaemon = true) {
            try { Shots(app, window, out).run() } catch (e: Throwable) { e.printStackTrace(); File(out, "FAILED.txt").writeText(e.toString()) }
            exitProcess(0)
        }
    }
}

private class Shots(val app: AppState, val window: Window, val out: File) {
    val robot = Robot()
    fun ui(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
    fun shot(name: String, waitMs: Long = 900) {
        window.locationOnScreen.let { robot.mouseMove(it.x + 5, it.y + window.height - 5) }
        Thread.sleep(waitMs)
        val r = Rectangle(window.locationOnScreen, window.size)
        val img = robot.createMultiResolutionScreenCapture(r).resolutionVariants.maxByOrNull { it.getWidth(null) }!!
        val bi = java.awt.image.BufferedImage(img.getWidth(null), img.getHeight(null), java.awt.image.BufferedImage.TYPE_INT_RGB)
        bi.createGraphics().apply { drawImage(img, 0, 0, null); dispose() }
        ImageIO.write(bi, "png", File(out, "$name.png"))
    }

    /** Mouse-wheel over the middle of the window (scrolls the open dialog). */
    fun scroll(notches: Int) {
        val p = window.locationOnScreen
        robot.mouseMove(p.x + window.width / 2, p.y + window.height / 2)
        repeat(notches) { robot.mouseWheel(1); Thread.sleep(40) }
        robot.mouseMove(p.x + 5, p.y + window.height - 5)
    }

    fun run() {
        Thread.sleep(2500)
        val web1 = app.stores.hosts.all().first { it.name == "web-1" }
        // A backup of the demo data, imported back over itself → the preview shows conflicts.
        val pass = "demo passphrase 123"
        val backup = File(out, "demo.consolu.tmp")
        val payload = BackupIo(app.stores).export(includeSecrets = true)
        backup.writeBytes(BackupCodec.encrypt(payload, pass.toCharArray(), System.currentTimeMillis() / 1000, "1.4.0", SecureRandom()))
        payload.fill(0)
        try {
            for (theme in listOf(Theme.DARK, Theme.LIGHT)) for (lang in listOf("en", "zh_TW")) {
                val tag = "${if (theme == Theme.DARK) "dark" else "light"}-${if (lang == "en") "en" else "zh"}"
                ui { app.modals.clear(); app.setTheme(theme); app.setLanguage(lang); app.nav = Nav.HOSTS }
                shot("01-hosts-$tag", 1500)
                ui { openHostEditor(app, web1.id) }; shot("02-editor-$tag")
                scroll(9); shot("02b-editor-routes-$tag", 700)
                scroll(14); shot("02c-editor-auth-$tag", 700)
                ui { app.modals.clear(); app.nav = Nav.KEYS }; shot("03-keys-$tag")
                ui { app.nav = Nav.SNIPPETS }; shot("04-snippets-$tag")
                ui { app.nav = Nav.SETTINGS }; shot("05-settings-$tag")
                ui { openBackupImport(app, backup, devPass = pass) }; shot("06-import-$tag", 6000)
                ui { app.modals.clear(); app.nav = Nav.HOSTS; openPalette(app) }; shot("07-palette-$tag")
                ui { app.modals.clear() }
            }
            // Sessions view (fake engine) once, dark EN.
            ui { app.setTheme(Theme.DARK); app.setLanguage("en"); app.connect(web1) }
            shot("08-sessions-dark-en", 2500)
        } finally { backup.delete() }
    }
}

/** DEV ONLY placeholder engine: tabs that pretend to connect, an Area that draws a fake terminal. */
class FakeSessions(private val stores: AppStores, @Suppress("unused") private val shell: ShellCallbacks) : Sessions {
    private class Tab(override val id: String, override val title: String, override val hostId: String?) : SessionTab {
        override var state by mutableStateOf(TabState.CONNECTING)
        val lines = mutableStateListOf<String>()
    }
    private val list = mutableStateListOf<Tab>()
    private var active by mutableStateOf<String?>(null)
    override val tabs: List<SessionTab> get() = list
    override val activeId: String? get() = active

    private fun add(title: String, hostId: String?, user: String, host: String) {
        val t = Tab(newId(), title, hostId)
        list.add(t); active = t.id
        thread(isDaemon = true) {
            Thread.sleep(700)
            SwingUtilities.invokeLater {
                t.state = TabState.CONNECTED
                t.lines.addAll(listOf("Welcome to Ubuntu 24.04.1 LTS (GNU/Linux 6.8.0-49-generic x86_64)", "", "Last login: Fri Dec 25 17:02:11 2026", "$user@$host:~$ "))
            }
        }
    }
    override fun open(host: Host, routeId: String?) = add(host.displayName, host.id, host.username, host.name.ifBlank { host.hostname })
    override fun openQuick(spec: String) = add(spec, null, spec.substringBefore('@', "user"), spec.substringAfter('@'))
    override fun activate(id: String) { active = id }
    override fun disconnect(id: String) { list.firstOrNull { it.id == id }?.state = TabState.DISCONNECTED }
    override fun reconnect(id: String) { list.firstOrNull { it.id == id }?.state = TabState.CONNECTED }
    override fun close(id: String) {
        val i = list.indexOfFirst { it.id == id }; if (i < 0) return
        list.removeAt(i)
        if (active == id) active = list.getOrNull(i.coerceAtMost(list.size - 1))?.id
    }
    override fun next() { val i = list.indexOfFirst { it.id == active }; if (list.isNotEmpty()) active = list[(i + 1) % list.size].id }
    override fun previous() { val i = list.indexOfFirst { it.id == active }; if (list.isNotEmpty()) active = list[(i - 1 + list.size) % list.size].id }
    override fun sendToActive(text: String, enter: Boolean) {
        val t = list.firstOrNull { it.id == active } ?: return
        if (t.lines.isEmpty()) t.lines.add("")
        t.lines[t.lines.size - 1] = t.lines.last() + text
        if (enter) t.lines.add("")
    }
    override fun shutdown() { list.clear() }

    @Composable
    override fun Area(modifier: Modifier) {
        Column(modifier.background(Color(0xFF0B0E13))) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF141920)).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (t in list) {
                    val on = t.id == active
                    Row(Modifier.background(if (on) Color(0xFF232A35) else Color.Transparent, RoundedCornerShape(8.dp)).clickable { active = t.id }.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(if (t.state == TabState.CONNECTED) Color(0xFF4CC38A) else Color(0xFFF4B544), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(t.title, color = Color(0xFFE9EDF2), fontSize = 13.sp)
                        Spacer(Modifier.width(10.dp))
                        Text("×", color = Color(0xFF8A94A3), fontSize = 14.sp, modifier = Modifier.clickable { close(t.id) })
                    }
                }
            }
            val t = list.firstOrNull { it.id == active }
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Text("DEV placeholder terminal (lane A engine not merged)", color = Color(0xFF8A94A3), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.size(8.dp))
                for (l in t?.lines.orEmpty()) Text(l, color = Color(0xFFE9EDF2), fontFamily = FontFamily.Monospace, fontSize = 14.sp)
            }
        }
    }
}
