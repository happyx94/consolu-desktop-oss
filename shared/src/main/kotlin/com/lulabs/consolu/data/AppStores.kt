package com.lulabs.consolu.data

import java.io.File

/**
 * Desktop wiring of the store set (replaces the Android AppStores, which needs android.content.Context).
 * Same public surface as the Android class so service/RouteTestRunner and BackupIo(stores) compile unchanged.
 * Files live in [dir] (on Windows: %APPDATA%\Lu Labs\Consolu). [notifier] decides which thread listeners run on.
 */
class AppStores(
    val dir: File, notifier: Notifier, cipher: VaultCipher, val appVersion: String,
    internal val projects: ProjectsPort? = null,
    internal val display: DisplayPrefsPort? = null,
) {
    val vault = Vault(File(dir, "vault.json"), cipher, notifier)
    val hosts = HostStore(File(dir, "hosts.json"), notifier)
    val keys = SshKeyStore(File(dir, "keys.json"), notifier, vault)
    val knownHosts = KnownHostsStore(File(dir, "known_hosts.json"), notifier).also { k -> k.savedHosts = { hosts.all() } }
    val settings = SettingsStore(File(dir, "settings.json"), notifier)
    val cfIdentities = CfIdentityStore(File(dir, "cf_identities.json"), notifier, vault)
    val snippets = SnippetStore(File(dir, "snippets.json"), notifier)

    fun loadProblems(): List<String> {
        hosts.all(); keys.all(); knownHosts.all(); settings.get(); cfIdentities.all(); snippets.all(); vault.list()
        return listOfNotNull(
            hosts.lastLoadProblem, keys.lastLoadProblem, knownHosts.lastLoadProblem, settings.lastLoadProblem,
            cfIdentities.lastLoadProblem, snippets.lastLoadProblem, vault.lastLoadProblem,
        )
    }

    fun eraseAll() {
        vault.wipe()
        hosts.replaceAll(emptyList())
        keys.replaceAll(emptyList())
        knownHosts.replaceAll(emptyList())
        knownHosts.clearPending()
        cfIdentities.replaceAll(emptyList())
        snippets.replaceAll(emptyList())
        settings.update { com.lulabs.consolu.core.model.Settings() }
    }
}

fun BackupIo(stores: AppStores): BackupIo = BackupIo(
    hosts = stores.hosts, keys = stores.keys, knownHosts = stores.knownHosts, settings = stores.settings,
    cfIdentities = stores.cfIdentities, snippets = stores.snippets, vault = stores.vault, appVersion = stores.appVersion,
    projects = stores.projects, display = stores.display,
)
