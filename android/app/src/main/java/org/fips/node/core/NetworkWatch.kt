package org.fips.node.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import org.fips.node.FipsNative
import org.fips.node.galaxy.NetworkChanges

/**
 * Tells the node when the network underneath moves, such as from Wi-Fi to
 * mobile data, so it checks the path to each peer at once.
 *
 * fips watches for this itself through netlink, but Android refuses an app
 * that bind, so on a phone it falls back to polling, and a timer is not
 * reliable under Doze. [ConnectivityManager] knows the moment that network
 * changes; each callback here pokes the node's network-change
 * detector (`Node::netmon_trigger` in fips), which moves linked peers to the
 * new network without a redial.
 *
 * Not `registerDefaultNetworkCallback`: once our tunnel is up, this app's own
 * default network is the VPN, which stays put while Wi-Fi comes and goes, so
 * that callback never fires for the change we care about. Instead follow the
 * network the system would pick among the non-VPN ones with internet
 * (`NetworkRequest.Builder` asks for `NOT_VPN` by default), the same view
 * [org.fips.node.vpn.FipsVpnService] uses. Below Android 12 there is no
 * best-match callback, so any such network coming, going or changing pokes.
 *
 * Only the callbacks that mean the attachment moved. Not
 * `onCapabilitiesChanged`: on mobile data that fires every few seconds for
 * signal and bandwidth estimates, and would turn the poke into a faster poll.
 * The first `onAvailable`, on registering, is a spare poke: it costs the node
 * two samples and changes nothing.
 *
 * Runs for the life of the process once a node has started, like
 * [PublicNodesLane]. A poke with the node off is held and spent at its next
 * start; the core passes each poke to whichever node it has now.
 */
object NetworkWatch {
    private const val TAG = "fips-network-watch"

    @Volatile
    private var started = false

    /** When it moved, for the Network Map. */
    val changes = NetworkChanges()

    /** Each network there is now, as words. */
    private val networks = LinkedHashMap<Network, String>()

    fun start(context: Context) {
        synchronized(this) {
            if (started) return
            started = true
        }
        val thread = HandlerThread("fips-network-watch").apply { start() }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        // The best match is one network: a new one takes the place of the last.
        val best = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = moved("available $network")

            override fun onLost(network: Network) {
                networks.remove(network)
                note()
                moved("lost $network")
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                if (best) networks.clear()
                val routers = lp.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }.sorted()
                networks[network] = "$network ${lp.interfaceName} $routers"
                note()
                moved("addresses changed on $network")
            }
        }
        val handler = Handler(thread.looper)
        runCatching {
            if (best) {
                connectivity?.registerBestMatchingNetworkCallback(request, callback, handler)
            } else {
                connectivity?.registerNetworkCallback(request, callback, handler)
            }
        }.onFailure { Log.w(TAG, "could not watch the network underneath", it) }
    }

    private fun note() = changes.saw(networks.values.sorted().joinToString(), System.currentTimeMillis())

    private fun moved(why: String) {
        Log.i(TAG, "network underneath: $why")
        FipsNative.networkChanged()
    }
}
