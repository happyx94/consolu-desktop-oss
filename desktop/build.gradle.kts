import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin { jvmToolchain(17) }

val appVersion = "1.19.0"

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("net.java.dev.jna:jna-platform:5.19.1")
    // Terminal (lane A): JediTerm from the IntelliJ dependencies repo
    implementation("org.jetbrains.jediterm:jediterm-core:3.76")
    implementation("org.jetbrains.jediterm:jediterm-ui:3.76")
    implementation("org.slf4j:slf4j-nop:2.0.17")
    testImplementation("junit:junit:4.13.2")
    // winAppCheck only: two small SSH servers in the test process (a jump host and a target)
    testImplementation("org.apache.sshd:sshd-core:2.15.0")
    // 1.3.0: SFTP on those servers (Ctrl+V of copied files uploads)
    testImplementation("org.apache.sshd:sshd-sftp:2.15.0")
}

tasks.test {
    useJUnit()
    // Argon2id (BackupCodec) needs 64 MiB+ per derivation.
    maxHeapSize = "1g"
    systemProperty("java.awt.headless", "true")
    // LayoutKeysTest builds key events with an extended key code (no public setter)
    jvmArgs("--add-opens=java.desktop/java.awt.event=ALL-UNNAMED")
    // SessionEngineE2E runs only with CONSOLU_E2E=1 on the test-bed host (it skips itself elsewhere).
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// 0.1.11: dialogs / editor windows get the app's title bar (needs a real display: Windows CI, or Xvfb on the build host).
tasks.register<Test>("windowChromeTest") {
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnit()
    systemProperty("java.awt.headless", "false")
    filter { includeTestsMatching("com.lulabs.consolu.desktop.platform.WindowChromeFollowTest") }
    testLogging { events("passed", "skipped", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Lane A screenshot harness (build host + Xvfb + test bed only; not part of `test`).
tasks.register<JavaExec>("laneAShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.LaneAShotsKt")
    args((findProperty("shotsOut") ?: "build/laneA-shots").toString(), (findProperty("shotsLang") ?: "en").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "3"), "-Dfile.encoding=UTF-8", "-Xmx768m")
}

// Merged-app harness: real shell + engine on a temp data dir, key-press checks + screenshots (Xvfb + test bed only).
tasks.register<JavaExec>("integShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.IntegShotsKt")
    args((findProperty("shotsOut") ?: "build/integ-shots").toString(), (findProperty("shotsLangs") ?: "en,zh_TW").toString(), (findProperty("shotsMode") ?: "all").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "3"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.overlay.translucent=" + (findProperty("overlayTranslucent") ?: "1"))
}

// UI polish harness: chrome row, connect stages, error cards, host editor, palette (Xvfb + test bed only).
tasks.register<JavaExec>("polishShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.PolishShotsKt")
    args((findProperty("shotsOut") ?: "build/polish-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g")
}

// UI lane B: real-mouse screen checks + screenshots (Xvfb + test bed only). -PshotsMode=checks|shots|all|empty
tasks.register<JavaExec>("uiBShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.UiBShotsKt")
    args((findProperty("shotsOut") ?: "build/uib-shots").toString(), (findProperty("shotsMode") ?: "all").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "3"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.15: Hosts → "Found on your network" with injected scan results (Xvfb only, no network access).
tasks.register<JavaExec>("discShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.DiscShotsKt")
    args((findProperty("shotsOut") ?: "build/disc-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "3"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.18 lane B: paste card / links / discovery Stop / .ssh unlock / crash notice + diagnostics (Xvfb + test bed only).
tasks.register<JavaExec>("c18bShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C18bShotsKt")
    args((findProperty("shotsOut") ?: "build/c18b-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.5 real-PC findings: first draw, disconnect card, Files tooltips, host card states (Xvfb + test bed only).
tasks.register<JavaExec>("pcFixShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.PcFixShotsKt")
    args((findProperty("shotsOut") ?: "build/pcfix-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g",
        "-Dconsolu.uiprobe=1", "-Dconsolu.overlay.translucent=" + (findProperty("overlayTranslucent") ?: "0"))
}

// 0.1.7: terminal themes / find / tab strip / host groups / error cards / multi-file upload (Xvfb + test bed only).
tasks.register<JavaExec>("uiDShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.UiDShotsKt")
    args((findProperty("shotsOut") ?: "build/uid-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.15: .ssh key import, SSH config import, agent + tmux in the host editor, tmux chip, quick connect, reopen tabs.
tasks.register<JavaExec>("keysShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.KeysShotsKt")
    args((findProperty("shotsOut") ?: "build/keys-shots").toString(), (findProperty("shotsLangs") ?: "en,zh_TW").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "3"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.16: first-use walk — welcome SSH-config import + .ssh line, shortcut sheet, Ctrl+Shift+K, palette duplicate (Xvfb + test bed only).
tasks.register<JavaExec>("uxShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.UxShotsKt")
    args((findProperty("shotsOut") ?: "build/ux-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.17: Files wheel scroll / double-click / kept sort, host card last-used, stable rail (Xvfb + test bed only).
tasks.register<JavaExec>("c17Shots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C17ShotsKt")
    args((findProperty("shotsOut") ?: "build/c17-shots").toString(), (findProperty("shotsMode") ?: "all").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.18 lane A: Keys → Install on host… and Files → Follow terminal folder, real mouse input against the test bed.
// -PshotsScale=1|1.5|3  -PshotsOut=dir
tasks.register<JavaExec>("c18aShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C18aShotsKt")
    args((findProperty("shotsOut") ?: "build/c18a-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.19 lane A: split panes, Settings → Keyboard, cursor style; real keyboard / mouse input against the test bed.
// -PshotsScale=1|1.5|3  -PshotsOut=dir
tasks.register<JavaExec>("c19aShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C19aShotsKt")
    args((findProperty("shotsOut") ?: "build/c19a-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.20 lane B: Type into all tabs + per-host colour, real input against the test bed. -PshotsScale=1|3
tasks.register<JavaExec>("c20bShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C20bShotsKt")
    args((findProperty("shotsOut") ?: "build/c20b-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.21 lane A: jump chains in the editor (real input), a named failing hop, a refused loop, the import preview chain.
tasks.register<JavaExec>("c21aShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C21aShotsKt")
    args((findProperty("shotsOut") ?: "build/c21a-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// Blank-terminal regression (0.1.5 on a 4K / 300 % PC): grid > 0 and first output drawn without opening Files.
// -PshotsScale=1|1.5|3  -PshellDelayMs=1500 (shell opens after the tab reads CONNECTED)
tasks.register<JavaExec>("firstDrawCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.FirstDrawCheckKt")
    val sc = (findProperty("shotsScale") ?: "1").toString(); val dl = (findProperty("shellDelayMs") ?: "0").toString()
    args((findProperty("shotsOut") ?: "build/first-draw").toString(), "s$sc-d$dl")
    jvmArgs("-Dsun.java2d.uiScale=$sc", "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.test.shellDelayMs=$dl")
}

// Windows CI: Compose chrome around a SwingPanel terminal stays on screen after a heavyweight menu, maximize, restore.
// -PcrBlending=true|false (default: the app's own setting)  -PcrApi=DIRECT3D|OPENGL|SOFTWARE  -PcrProbe=1 (report only)
tasks.register<JavaExec>("chromeRepaintCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.ChromeRepaintCheckKt")
    args((findProperty("shotsOut") ?: "build/chrome-repaint").toString())
    val extra = mutableListOf("-Dsun.java2d.uiScale.enabled=true", "-Dfile.encoding=UTF-8", "-Dconsolu.probe=" + (findProperty("crProbe") ?: "0"))
    findProperty("crBlending")?.let { extra += "-Dcompose.interop.blending=$it" }
    findProperty("crApi")?.let { extra += "-Dskiko.renderApi=$it" }
    jvmArgs(extra)
}
// Windows CI: editor -> close -> Unsaved-changes -> Cancel must leave the main window usable and the editor in front (0.1.12).
tasks.register<JavaExec>("editorCancelCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.EditorCancelCheckKt")
    args((findProperty("shotsOut") ?: "build/editor-cancel").toString())
    jvmArgs("-Dsun.java2d.uiScale.enabled=true", "-Dfile.encoding=UTF-8", "-Dcompose.interop.blending=false",
        "-Dconsolu.probe=" + (findProperty("ecProbe") ?: "0"), "-Dconsolu.ecFollow=" + (findProperty("ecFollow") ?: "1"))
}
// Windows CI: Save/Open dialogs must be owned by the frame that opened them (GetWindow(dlg, GW_OWNER) == frame HWND).
tasks.register<JavaExec>("dialogOwnerCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.DialogOwnerCheckKt")
    jvmArgs("-Dsun.java2d.uiScale.enabled=true", "-Dfile.encoding=UTF-8", "-Dconsolu.dialogWarm=${findProperty("dialogWarm") ?: "0"}")
}

compose.desktop {
    application {
        mainClass = "com.lulabs.consolu.desktop.MainKt"
        // 0.1.9: no compose.interop.blending (experimental). With it, Compose draws as a transparent layer blended over
        // the window, and on a real Direct3D GPU that layer stopped presenting after a heavyweight menu closed or the
        // window was maximized / restored: sidebar, tab strip and toolbar went blank (the frame's grey showed through)
        // until a dialog window forced a recomposite. Nothing is drawn over the terminal (dialogs over a live session are
        // their own windows, the snackbar sits in the tab strip), so the opaque path costs nothing.
        jvmArgs += listOf("-Dsun.java2d.uiScale.enabled=true", "-Dfile.encoding=UTF-8", "-Dcompose.interop.blending=false",
            // Desktop app, one user: the serial collector starts faster than G1; a small initial heap that gives memory
            // back after bursts (big SFTP listings, scrollback) keeps the footprint down; no hsperfdata file per launch.
            "-XX:+UseSerialGC", "-Xms32m", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=30", "-XX:-UsePerfData")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Consolu"
            packageVersion = appVersion
            vendor = "Lu Labs"
            description = "Consolu SSH client"
            // jpackage on Windows reads its UTF-8 argument file with the ANSI code page, so the launcher's version
            // strings get "Â©"; the createDistributable step below repairs them (tools/winpkg/fix_exe_text.py), and
            // tools/winpkg/patch_msi.py does the same on Linux builds.
            copyright = "© 2026 Lu Labs"
            modules("java.desktop", "java.naming", "jdk.crypto.ec", "java.net.http", "jdk.unsupported", "java.management", "java.prefs", "jdk.accessibility", "java.instrument", "java.security.jgss", "java.sql",
                // zh-TW date / number formats (BackupImport's date line) and non-UTF-8 code pages (netsh OEM fallback)
                "jdk.localedata", "jdk.charsets")
            windows {
                // Stable forever: lets future MSIs upgrade 0.1.0 in place.
                upgradeUuid = "6C0F3E52-8B7D-4C2A-9F1E-5A4D3B2C1E07"
                menuGroup = "Lu Labs"
                shortcut = true
                menu = true
                perUserInstall = true
                dirChooser = false
                iconFile.set(project.file("packaging/consolu.ico"))
            }
        }
    }
}

// jpackage on Windows reads the argument file the Compose plugin writes (UTF-8) with the ANSI code page, so a non-ASCII
// --copyright lands double-encoded in Consolu.exe's version resource ("Â© 2026 Lu Labs"). Repair the app image's exe
// right after createDistributable, before packageMsi wraps it, so the MSI and the portable zip both carry "© 2026 Lu Labs".
// Needs Python 3 + pefile (CONSOLU_PYTHON picks the interpreter). CONSOLU_EXE_FIX=required (CI) makes a failed repair
// an error; otherwise it is a warning and the exe stays as jpackage wrote it.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val script = rootProject.file("tools/winpkg/fix_exe_text.py")
    val exe = layout.buildDirectory.file("compose/binaries/main/app/Consolu/Consolu.exe")
    val version = appVersion
    doLast {
        if (!System.getProperty("os.name").startsWith("Windows")) return@doLast
        val python = System.getenv("CONSOLU_PYTHON") ?: "python"
        var out = ""
        val code = try {
            val proc = ProcessBuilder(python, script.absolutePath, exe.get().asFile.absolutePath, version)
                .redirectErrorStream(true).start()
            out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
        } catch (e: java.io.IOException) {
            out = e.toString()
            -1
        }
        if (out.isNotEmpty()) logger.lifecycle(out)
        if (code != 0) {
            val msg = "tools/winpkg/fix_exe_text.py failed (exit $code): the launcher's copyright may read \"Â©\" (pip install pefile)\n$out"
            if (System.getenv("CONSOLU_EXE_FIX") == "required") throw GradleException(msg) else logger.warn(msg)
        }
    }
}

// 0.1.20 "Reliability": auto-reconnect strip + divider, Cancel / auth negative controls, Keep partial / Resume / auto-resume
// with sha256, panel ownership in split tabs (Xvfb + test bed; real mouse / keyboard). -PshotsScale=1|1.5|3  -PshotsOut=dir
tasks.register<JavaExec>("c20aShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C20aShotsKt")
    args((findProperty("shotsOut") ?: "build/c20a-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 0.1.20 leak / soak check (test bed): 50 tabs + panes, 50 Files, a 1M-line burst, then threads / fds / JSch / heap back to
// baseline. -PsoakLong=MINUTES adds the long-session run (periodic output for that long). -PshotsOut=dir
tasks.register<JavaExec>("soakCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.SoakCheckKt")
    args((findProperty("shotsOut") ?: "build/soak").toString(), (findProperty("soakLong") ?: "0").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx512m", "-Dconsolu.uiprobe=1",
        "--add-opens", "java.base/java.lang=ALL-UNNAMED")
}

// 0.1.21 bar F: polish sweep — every screen and dialog, EN + zh-TW × dark + light at one UI scale, screenshots + a
// semantics audit (clipped / ellipsized UI strings, overlaps, content past the 1280×800 window, English left in zh-TW).
// -PshotsScale=1|1.5|3  -PshotsOut=dir  -PshotsLangs=en,zh_TW  -PsweepThemes=dark,light  -PsweepOnly=regex (Xvfb + test bed)
tasks.register<JavaExec>("sweepShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.SweepShotsKt")
    args((findProperty("shotsOut") ?: "build/sweep-shots").toString(), (findProperty("shotsLangs") ?: "en,zh_TW").toString(),
        (findProperty("sweepThemes") ?: "dark,light").toString(), (findProperty("sweepOnly") ?: "all").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 1.0.0 lane c100a: "What's new" (none on a first run, once after an upgrade, not again, reopened from About) and the
// delete-host warning naming nested jump users; real mouse / keyboard. -PshotsScale=1|3  -PshotsOut=dir (Xvfb)
tasks.register<JavaExec>("c100aShots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.C100aShotsKt")
    args((findProperty("shotsOut") ?: "build/c100a-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1")
}

// 1.1.0: the whole app on the Windows CI desktop at 150 % against in-process SSH servers: split focus, Type into all tabs,
// paste card, Log to file, key rebinding, SSH config import, jump chain, port forward switch, host colour (dark + light).
tasks.register<JavaExec>("winAppCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.WinAppCheckKt")
    args((findProperty("shotsOut") ?: "build/win-app-shots").toString())
    jvmArgs("-Dsun.java2d.uiScale=" + (findProperty("shotsScale") ?: "1.5"), "-Dfile.encoding=UTF-8", "-Xmx1g", "-Dconsolu.uiprobe=1", "-Dconsolu.winapp.anyOs=" + (findProperty("winapp.anyOs") ?: "0"))
}

// 1.2.0: what LayoutKeys reads from real Windows keyboard layouts (CI prints it; never fails the build)
tasks.register<JavaExec>("layoutProbe") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.LayoutProbeKt")
    isIgnoreExitValue = true
}

// 1.0.1: Alt+Arrow between two terminals must not lose the next typed key (Windows only; CI runs it after the unit tests).
tasks.register<JavaExec>("altPaneCheck") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.lulabs.consolu.desktop.shots.AltPaneCheckKt")
    jvmArgs("-Dfile.encoding=UTF-8")
}
