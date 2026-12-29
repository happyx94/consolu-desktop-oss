package com.lulabs.consolu.data

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.KnownHost

/**
 * Consolu 1.3.1 (lane C84-B, rev-vc94b NIT-4): the known-hosts side of Host edit's Save, pulled out of the Activity so
 * the Activity and the fix107 wire rows run the SAME code (no android.*).
 *  - [draft]: the host as it will be stored (a 1 → 2+ edit records the identity it had: KnownHost.withCarry).
 *  - [apply]: after the host is saved: 1 → 2+ = the old identity's key is carried over to host:<id>
 *    (KnownHostsStore.carryOverOnSave, a newer host:<id> entry stays); 2+ → 1 = host:<id>'s key moves to the remaining
 *    route's identity if that has none, then host:<id> is forgotten (collapseOnSave, NIT-1). Returns true when the host's
 *    last connect results stay (same server, its trusted key kept); false = start fresh (LastResults.forget).
 * A key mismatch on any route stays Changed: nothing here writes a key the user hasn't trusted for this host.
 */
object HostSave {

    fun draft(orig: Host?, edited: Host): Host = KnownHost.withCarry(orig, edited)

    fun apply(known: KnownHostsStore, orig: Host?, saved: Host, others: List<Host>? = null): Boolean {
        if (orig == null || KnownHost.idFor(orig) == KnownHost.idFor(saved)) return true
        if (KnownHost.carryIdFor(orig, saved) != null) {
            try { known.carryOverOnSave(orig, saved) } catch (_: Exception) { }
            return true
        }
        if (KnownHost.isCollapse(orig, saved)) {
            // 1.3.1 (C84-C, rev-vc95 SHOULD-2): host:<id> is always forgotten; its key moves only into one of the host's
            // original route ids (collapseIdFor). A readdressed remaining route = new server → false (start fresh).
            // 1.3.2 (C85-B, rev-vc95 NIT-4): [others] = every saved host (null = the store's [KnownHostsStore.savedHosts]);
            // an older entry there is replaced only when no other host uses that id; none known = keep it, fail-safe.
            return try { known.collapseOnSave(orig, saved, others) } catch (_: Exception) { false }
        }
        return false
    }
}
