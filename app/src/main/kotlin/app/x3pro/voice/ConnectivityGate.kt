package app.x3pro.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Tells the assistant whether a *validated* internet connection exists (not just "connected to
 * the dongle's Wi-Fi", which usually has no internet). Cheap to query; a NetworkCallback keeps the
 * status dot on the orb up to date. Never blocks the UI and never throws.
 */
object ConnectivityGate {

    @Volatile private var online = false
    private var cm: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Fresh check (a few microseconds) -- use this right before deciding offline vs API. */
    fun isOnline(ctx: Context): Boolean {
        val manager = cm ?: ctx.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val v = compute(manager)
        online = v
        return v
    }

    /** Last known value, for UI only. */
    fun lastKnownOnline(): Boolean = online

    fun addListener(l: (Boolean) -> Unit) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: (Boolean) -> Unit) {
        listeners.remove(l)
    }

    @Synchronized
    fun start(ctx: Context) {
        if (callback != null) return
        val manager = ctx.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        cm = manager
        online = compute(manager)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { refresh() }
            override fun onLost(network: Network) { refresh() }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { refresh() }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        callback = runCatching { manager.registerNetworkCallback(request, cb); cb }.getOrNull()
    }

    @Synchronized
    fun stop() {
        val cb = callback ?: return
        runCatching { cm?.unregisterNetworkCallback(cb) }
        callback = null
    }

    private fun refresh() {
        val manager = cm ?: return
        val v = compute(manager)
        if (v != online) {
            online = v
            main.post { listeners.forEach { runCatching { it(v) } } }
        }
    }

    @Suppress("DEPRECATION")
    private fun compute(manager: ConnectivityManager): Boolean = runCatching {
        manager.allNetworks.any { net ->
            val caps = manager.getNetworkCapabilities(net)
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }.getOrDefault(false)
}
