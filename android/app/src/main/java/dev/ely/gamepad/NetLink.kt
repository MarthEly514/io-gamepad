package dev.ely.gamepad

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlin.concurrent.thread

const val PORT = 45454
private const val KEEP_ALIVE = 100L
private const val LOST_AFTER = 1500

/** Shared by Wi-Fi and USB: numbered packets out, acknowledgements in. */
abstract class NetLink(
    initial: PadState,
    onStatus: (LinkStatus) -> Unit,
    private val waiting: String,
) : Link(initial, onStatus) {
    private val sentAt = LongArray(256)
    private var seq = 0

    @Volatile
    private var lastAck = 0L

    @Volatile
    private var latency = 0f

    protected fun nextPacket(): ByteArray {
        val packet = next(KEEP_ALIVE).packet(++seq)
        sentAt[seq and 0xFF] = SystemClock.elapsedRealtime()
        return packet
    }

    protected fun acknowledged(data: ByteArray) {
        if (!data.startsWith(PadState.ACK_MAGIC)) return
        lastAck = SystemClock.elapsedRealtime()
        val sample = (lastAck - sentAt[data[3].toInt() and 0xFF]).toFloat()
        latency += (sample - latency) * 0.1f
    }

    protected fun refresh() {
        val connected = lastAck != 0L && SystemClock.elapsedRealtime() - lastAck < LOST_AFTER
        report(if (connected) LinkStatus(true, "Connected", latency.toInt()) else LinkStatus(false, waiting))
    }
}

/** Wi-Fi, the phone's own hotspot, or USB tethering: anything where the PC has an IP address. */
class UdpLink(
    private val connectivity: ConnectivityManager,
    private val host: String,
    name: String,
    initial: PadState,
    onStatus: (LinkStatus) -> Unit,
) : NetLink(initial, onStatus, "Looking for $name") {
    init {
        thread(name = "udp-link", block = ::run)
    }

    private fun run() {
        val address = try {
            InetAddress.getByName(host)
        } catch (_: IOException) {
            return report(LinkStatus(false, "Can't find $host"))
        }
        while (running) {
            try {
                DatagramSocket().use { talk(it, address) }
            } catch (_: IOException) {
                refresh()
                Thread.sleep(200) // network is changing
            }
        }
    }

    /** Returns when stopped, or when the PC has moved to another network and needs a new socket. */
    private fun talk(socket: DatagramSocket, address: InetAddress) {
        // Without this, a Wi-Fi that has no internet would lose out to mobile data. It has to come
        // before the first receive(), which holds the lock that bindSocket() needs.
        val network = connectivity.networkFor(address)
        network?.bindSocket(socket)
        thread(name = "udp-acks") {
            val packet = DatagramPacket(ByteArray(64), 64)
            while (!socket.isClosed) {
                try {
                    socket.receive(packet)
                    if (packet.length == 5) acknowledged(packet.data)
                } catch (_: IOException) {
                    Thread.sleep(50) // closed, or the PC refused; the sender decides
                }
            }
        }
        while (running) {
            val data = nextPacket()
            val current = connectivity.networkFor(address)
            if (current != null && current != network) return
            try {
                socket.send(DatagramPacket(data, data.size, address, PORT))
            } catch (_: IOException) {
                Thread.sleep(200) // network is changing
            }
            refresh()
        }
        runCatching { socket.send(DatagramPacket(PadState.BYE, 3, address, PORT)) }
    }
}

/** USB cable: the receiver forwards this phone's own port to the PC with `adb reverse`. */
class UsbLink(initial: PadState, onStatus: (LinkStatus) -> Unit) :
    NetLink(initial, onStatus, "Waiting for the cable") {
    init {
        thread(name = "usb-link", block = ::run)
    }

    private fun run() {
        while (running) {
            try {
                Socket().use(::talk)
            } catch (_: IOException) {
                refresh()
                Thread.sleep(500)
            }
        }
    }

    private fun talk(socket: Socket) {
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress("127.0.0.1", PORT), 1000)
        thread(name = "usb-acks") {
            try {
                val input = DataInputStream(socket.getInputStream())
                val ack = ByteArray(5)
                while (true) {
                    input.readFully(ack)
                    acknowledged(ack)
                }
            } catch (_: IOException) {
                socket.close() // makes the next write fail, which reconnects
            }
        }
        while (running) {
            socket.getOutputStream().write(nextPacket())
            refresh()
        }
    }
}

/** Asks every local network who is running the receiver, once a second until stopped. */
class Discovery(
    connectivity: ConnectivityManager,
    private val onFound: (name: String, address: String) -> Unit,
) {
    // One socket per Wi-Fi network, plus one for networks this phone hosts (hotspot, tethering).
    private val sockets = connectivity.localNetworks().map { network ->
        DatagramSocket().also { runCatching { network.bindSocket(it) } }
    } + DatagramSocket()

    init {
        for (socket in sockets) {
            socket.broadcast = true
            socket.soTimeout = 1000
            thread(name = "discovery") { search(socket) }
        }
    }

    private fun search(socket: DatagramSocket) {
        val packet = DatagramPacket(ByteArray(300), 300)
        while (!socket.isClosed) {
            for (target in broadcastAddresses()) {
                runCatching { socket.send(DatagramPacket(PadState.DISCOVER, 3, target, PORT)) }
            }
            val until = SystemClock.elapsedRealtime() + 1000
            try {
                while (SystemClock.elapsedRealtime() < until) {
                    packet.length = 300
                    socket.receive(packet)
                    if (packet.length > 3 && packet.data.startsWith(PadState.OFFER)) {
                        onFound(String(packet.data, 3, packet.length - 3), packet.address.hostAddress!!)
                    }
                }
            } catch (_: IOException) {
                // a quiet second, or closed
            }
        }
    }

    fun stop() = sockets.forEach { it.close() }
}

private fun broadcastAddresses(): List<InetAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses }
        .mapNotNull { it.broadcast }
}.getOrDefault(emptyList())

@Suppress("DEPRECATION") // the replacement is a callback, and a snapshot is what is needed
private fun ConnectivityManager.localNetworks(): List<Network> = allNetworks.filter {
    val capabilities = getNetworkCapabilities(it) ?: return@filter false
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

private fun ConnectivityManager.networkFor(address: InetAddress): Network? = localNetworks().find { network ->
    getLinkProperties(network)?.routes.orEmpty().any { !it.isDefaultRoute && it.matches(address) }
}

private fun ByteArray.startsWith(prefix: ByteArray) = prefix.indices.all { this[it] == prefix[it] }
