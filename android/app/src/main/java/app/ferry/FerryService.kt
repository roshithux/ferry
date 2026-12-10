package app.ferry

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket

/** Keeps Ferry reachable: listens for the Mac, advertises over Bonjour and watches for Macs. */
class FerryService : Service() {
    private var server: ServerSocket? = null
    private var discovery: Discovery? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var statusJob: Job? = null
    private var watchJob: Job? = null
    private var wifiWatcher: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        ServiceCompat.startForeground(
            this, Notifications.SERVICE_ID,
            Notifications.service(this, Ferry.paired.value?.name, online = false),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )

        // Android drops multicast packets without this, which hides Bonjour services.
        multicastLock = getSystemService(WifiManager::class.java).createMulticastLock("ferry").apply {
            setReferenceCounted(false)
            acquire()
        }

        val socket = openServer()
        server = socket
        Ferry.serverPort = socket.localPort
        Ferry.scope.launch {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: IOException) { break }
                Ferry.scope.launch { Inbox.handle(client) }
            }
        }

        discovery = Discovery(this, socket.localPort).also {
            it.start()
            Ferry.discovery = it
        }
        wifiWatcher = watchWifi()
        watchJob = Ferry.scope.launch { Ferry.watchMac() }

        val notifications = getSystemService(NotificationManager::class.java)
        statusJob = Ferry.scope.launch {
            combine(Ferry.paired, Ferry.macReachable) { mac, reachable -> mac?.name to (mac != null && reachable) }
                .distinctUntilChanged()
                .collect { (name, online) ->
                    notifications.notify(Notifications.SERVICE_ID, Notifications.service(this@FerryService, name, online))
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        statusJob?.cancel()
        watchJob?.cancel()
        wifiWatcher?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        Ferry.discovery = null
        discovery?.stop()
        runCatching { server?.close() }
        multicastLock?.release()
        Ferry.serverPort = 0
        super.onDestroy()
    }

    /**
     * Back on Wi-Fi after leaving it (out of range, or a different network): announce this phone
     * again, search again and check the Mac right away. The old announcement and search don't recover.
     */
    private fun watchWifi(): ConnectivityManager.NetworkCallback {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            private var lost = false

            override fun onAvailable(network: Network) {
                val changed = (current != null && current != network) || lost
                current = network
                lost = false
                if (changed) discovery?.restart()
                Ferry.checkMacSoon()
            }

            override fun onLost(network: Network) {
                if (network == current) lost = true
                Ferry.checkMacSoon()
            }
        }
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
            callback,
        )
        return callback
    }

    /** Prefers the fixed port so the Mac's remembered address keeps working; Bonjour carries whichever we get. */
    private fun openServer(): ServerSocket = try {
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(PORT))
        }
    } catch (e: IOException) {
        ServerSocket(0)
    }

    private companion object {
        const val PORT = 47821
    }
}
