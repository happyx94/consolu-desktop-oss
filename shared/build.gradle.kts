plugins { kotlin("jvm") }

kotlin { jvmToolchain(17) }

dependencies {
    api("com.github.mwiede:jsch:2.28.8")
    api("org.bouncycastle:bcprov-jdk18on:1.86")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.hamcrest:hamcrest-core:1.3")
}

/*
 * Unit tests = everything the Android JVM runners ran on pure-JVM code (tools/core_test.sh, edit_test.sh, sftp_test.sh,
 * power_test.sh, ws_test.sh as JUnit classes; net_unit.sh + fwd_test.sh as their own main() runners, wrapped below).
 * `./gradlew :shared:test` runs all of them. Needs ssh-keygen on PATH (SshKeygenVectorTest makes key vectors at run time).
 */
val fixtures = layout.projectDirectory.dir("src/test/fixtures")
val testOut = layout.buildDirectory.dir("test-out")

tasks.test {
    useJUnit()
    maxHeapSize = "768m"
    exclude("**/capture/**")           // WsCapture = fixture recorder tool, not a test
    filter {
        // Reads the Android app's source tree (app/src/main/.../ui, Fmt.kt) to check UI wording: Android-only.
        excludeTestsMatching("com.lulabs.consolu.service.SessionRegistryTest.netCodeListIsCompleteAndCipherTextHasOneSourceRC506")
        // Asserts home() == "/root": only true when the runner is root (the Android build boxes); environment-specific.
        excludeTestsMatching("com.lulabs.consolu.sftptest.SftpRootAndPathsTest.rootFlagAndHome")
    }
    systemProperty("consolu.fixtures", fixtures.dir("power").asFile.absolutePath)
    systemProperty("ws.fixtures", fixtures.dir("ws").asFile.absolutePath)
    systemProperty("sun.jnu.encoding", "UTF-8")
    systemProperty("file.encoding", "UTF-8")
    doFirst {
        val o = testOut.get().asFile; o.deleteRecursively(); o.mkdirs()
        systemProperty("sftp.test.root", File(o, "fs").absolutePath)
        systemProperty("edit.out", o.absolutePath)
    }
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

fun mainRunner(name: String, main: String, vararg a: String, props: Map<String, String> = emptyMap()) =
    tasks.register<JavaExec>(name) {
        group = "verification"
        description = "Runs $main (custom test runner ported from the Android tools/ scripts)"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set(main)
        args(*a)
        maxHeapSize = "384m"
        jvmArgs("-Djdk.util.jar.enableMultiRelease=false")
        systemProperties(props)
    }

val netUnitTest = mainRunner("netUnitTest", "com.lulabs.consolu.nettest.NetUnitMainKt", "-",
    layout.projectDirectory.dir("src/test/vectors").asFile.absolutePath)
val fwdUnitTest = mainRunner("fwdUnitTest", "com.lulabs.consolu.fwdtest.FwdTestMainKt", "-")
val fwdIpv6Test = mainRunner("fwdIpv6Test", "com.lulabs.consolu.fwdtest.FwdTestMainKt", "fwd.bindsIPv4Loopback",
    props = mapOf("java.net.preferIPv6Addresses" to "true"))
tasks.test { dependsOn(netUnitTest, fwdUnitTest, fwdIpv6Test) }

/*
 * Integration tests against the Consolu SSH test bed (docs/TESTBED.md): sshd on 127.0.0.1:2222 plus an optional
 * Cloudflare Access route (CONSOLU_IT_CF_HOST). They run only where the bed's secrets folder exists: credentials come
 * at run time from ~/consolu-testbed/secrets (override CONSOLU_TESTBED_SECRETS) and are never copied into the repo.
 *   ./gradlew :shared:integrationTest
 */
val integrationTest by sourceSets.creating {
    compileClasspath += sourceSets["main"].output + sourceSets["test"].output
    runtimeClasspath += output + compileClasspath
}
// ITs use core internals (MiniJson, ShellChannelImpl...) like the Android build, where everything was one module.
kotlin.target.compilations.getByName("integrationTest").associateWith(kotlin.target.compilations.getByName("main"))
kotlin.target.compilations.getByName("integrationTest").associateWith(kotlin.target.compilations.getByName("test"))
configurations[integrationTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[integrationTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

val secretsDir = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
val onBed: Boolean = secretsDir.isDirectory && File(secretsDir, "id_ed25519").canRead()

val itJunit = tasks.register<Test>("itJunit") {
    group = "verification"
    description = "Bed JUnit ITs"
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    useJUnit()
    onlyIf { onBed }
    maxHeapSize = "512m"
    jvmArgs("-Djdk.util.jar.enableMultiRelease=false")
    filter {
        listOf("service.NetSshConnectorIT", "service.RegistryLiveIT", "service.KbdCancelIT", "service.MultiRouteIT",
            "sftptest.it.SftpLiveIT", "edittest.it.EditLiveIT", "wstest.it.WsLiveIT", "wstest.it.WsBundleIT")
            .forEach { includeTestsMatching("com.lulabs.consolu.$it") }
    }
    systemProperty("sun.jnu.encoding", "UTF-8")
    systemProperty("file.encoding", "UTF-8")
    systemProperty("ws.it.flagprobe", file("src/integrationTest/fixtures/flagprobe.sh").absolutePath)
    doFirst {
        val o = layout.buildDirectory.dir("it-out").get().asFile; o.deleteRecursively(); o.mkdirs()
        val run = "gradle" + System.currentTimeMillis() / 1000
        systemProperty("sftp.test.root", File(o, "fs").absolutePath)
        systemProperty("sftp.it.secrets", secretsDir.absolutePath)
        systemProperty("sftp.it.raw", "jsch")
        systemProperty("sftp.it.routes", "DIRECT,ACCESS")
        systemProperty("edit.out", o.absolutePath)
        systemProperty("edit.it.secrets", secretsDir.absolutePath)
        systemProperty("edit.it.run", run)
        systemProperty("edit.it.routes", "DIRECT,ACCESS")
        systemProperty("ws.it.secrets", secretsDir.absolutePath)
        systemProperty("ws.it.out", o.absolutePath)
        systemProperty("ws.it.run", run)
        systemProperty("ws.fixtures", fixtures.dir("ws").asFile.absolutePath)
    }
    testLogging { events("failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

fun itRunner(name: String, main: String, vararg a: String) = tasks.register<JavaExec>(name) {
    group = "verification"
    classpath = integrationTest.runtimeClasspath
    mainClass.set(main)
    args(*a)
    maxHeapSize = "384m"
    jvmArgs("-Djdk.util.jar.enableMultiRelease=false")
    onlyIf { onBed }
}
val itFwd = itRunner("itFwd", "com.lulabs.consolu.fwdit.FwdITKt", "-")
val itNet = itRunner("itNet", "com.lulabs.consolu.nettest.integration.NetIntegrationKt", "--secrets", secretsDir.absolutePath)
// Access app-info + service-token precheck (the interactive browser login part needs a human and is not run here).
val itAccessPrecheck = itRunner("itAccessPrecheck", "com.lulabs.consolu.nettest.e2e.AccessLoginE2EKt",
    "--appinfo-check", "--precheck-service-token", File(secretsDir, "cf_service_token.json").absolutePath, "--precheck-only")

tasks.register("integrationTest") {
    group = "verification"
    description = "All bed-dependent integration tests (bed host only)"
    dependsOn(itJunit, itFwd, itNet, itAccessPrecheck)
}
