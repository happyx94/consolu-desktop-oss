package com.lulabs.consolu.service

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.net.TransportFactory
import com.lulabs.consolu.data.AppStores

/**
 * Desktop addition (not in the Android tree, like data/AppStores.kt): the probe transport Auto pick uses for one route of
 * a multi-route host. Same logic as Android's AndroidRoutes.factoryFor; it lives in this module because
 * RouteTestRunner.Prepared.transport is internal here.
 */
object DesktopRouteSupport {
    fun probeTransport(stores: AppStores, owner: Host, opt: RouteOption): TransportFactory? {
        val r = opt.route
        val target: Host = if (r is Route.Jump) {
            // a jump route is probed at its first hop as dialled (reached over that hop's own route 1; 0.1.21: an
            // inline first hop is a direct address)
            val hop = JumpHops.hopsOrEmpty(owner, { stores.hosts.get(it) }, r).firstOrNull()?.host ?: return null
            hop.via(hop.primaryRoute)
        } else owner.via(opt)
        return RouteTestRunner.prepare(stores, target, null, null).transport
    }
}
