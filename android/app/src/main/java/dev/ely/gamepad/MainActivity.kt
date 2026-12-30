package dev.ely.gamepad

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

class MainActivity : Activity(), MenuActions {
    private lateinit var settings: Settings
    private lateinit var pad: PadView
    private lateinit var menu: MenuView
    private lateinit var root: FrameLayout
    private var link: Link? = null
    private var discovery: Discovery? = null
    private var started = false

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val bluetooth: BluetoothAdapter? by lazy { getSystemService(BluetoothManager::class.java)?.adapter }
    private val wifiLock by lazy {
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        applicationContext.getSystemService(WifiManager::class.java).createWifiLock(mode, "gamepad")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = Settings(this)
        pad = PadView(this, settings, onState = { link?.send(it) }, onMenu = { showMenu(true) })
        menu = MenuView(this, settings, this)
        root = FrameLayout(this).apply {
            addView(pad)
            addView(menu)
        }
        setContentView(root)
        val configured = settings.mode != Mode.WIFI || settings.host.isNotEmpty()
        showMenu(!configured)
    }

    override fun onStart() {
        super.onStart()
        started = true
        wifiLock.acquire()
        connect()
        updateDiscovery()
    }

    override fun onStop() {
        started = false
        pad.release()
        disconnect()
        updateDiscovery()
        wifiLock.release()
        super.onStop()
    }

    @Suppress("DEPRECATION") // one flag set that covers every supported version
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        } else {
            pad.release() // a dialog or the notification shade took over
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = showMenu(menu.visibility != View.VISIBLE)

    private fun showMenu(show: Boolean) {
        root.dissolve { menu.visibility = if (show) View.VISIBLE else View.GONE }
        updateDiscovery()
    }

    private fun updateDiscovery() {
        val wanted = started && settings.mode == Mode.WIFI && menu.visibility == View.VISIBLE
        if (wanted && discovery == null) {
            discovery = Discovery(connectivity) { name, address -> runOnUiThread { menu.pcFound(name, address) } }
        } else if (!wanted) {
            discovery?.stop()
            discovery = null
        }
    }

    // Connection

    private fun connect() {
        disconnect()
        if (!started) return
        val adapter = bluetooth
        when (settings.mode) {
            Mode.WIFI ->
                if (settings.host.isEmpty()) show(LinkStatus(false, "Choose a PC"))
                else link = UdpLink(connectivity, settings.host, settings.hostName, pad.state, listener())
            Mode.USB -> link = UsbLink(pad.state, listener())
            Mode.BLUETOOTH -> when {
                adapter == null -> show(LinkStatus(false, "This phone has no Bluetooth"))
                !bluetoothAllowed() -> show(LinkStatus(false, "Bluetooth not allowed yet"))
                !adapter.isEnabled -> show(LinkStatus(false, "Turn on Bluetooth"))
                else -> link = BluetoothLink(this, adapter, settings.bluetoothAddress.ifEmpty { null }, pad.state, ::pcConnected, listener())
            }
        }
    }

    private fun disconnect() {
        link?.stop()
        link = null
    }

    /** Status arrives from the link's own threads, possibly after it was replaced. */
    private fun listener(): (LinkStatus) -> Unit {
        connection++
        val mine = connection
        return { status -> runOnUiThread { if (mine == connection && status != pad.status) show(status) } }
    }

    private var connection = 0

    private fun show(status: LinkStatus) {
        pad.status = status
        menu.status = status
    }

    // Menu actions

    override fun play() = showMenu(false)

    override fun exit() = finish()

    override fun appearanceChanged() = pad.rebuild()

    private fun pcConnected(address: String) {
        if (settings.bluetoothAddress == address) return
        settings.bluetoothAddress = address
        menu.render()
    }

    override fun connectionChanged() {
        val current = link
        // Bluetooth stays registered as a gamepad; doing that anew takes seconds.
        if (settings.mode == Mode.BLUETOOTH && current is BluetoothLink) current.choose(settings.bluetoothAddress.ifEmpty { null })
        else connect()
        updateDiscovery()
        pad.invalidate()
    }

    private fun bluetoothAllowed() = Build.VERSION.SDK_INT < 31 ||
        BLUETOOTH_PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    override fun pairedPcs(): List<PairedPc>? {
        if (!bluetoothAllowed()) return null
        return bluetooth?.bondedDevices.orEmpty()
            .sortedByDescending { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER }
            .map { PairedPc(it.name ?: it.address, it.address) }
    }

    override fun allowBluetooth() {
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(BLUETOOTH_PERMISSIONS, 0)
    }

    /** Also offers to turn Bluetooth on. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // the replacement needs AndroidX
    override fun makeVisible() {
        settings.bluetoothAddress = "" // let the new PC be the one to connect
        (link as? BluetoothLink)?.choose(null)
        startActivityForResult(
            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180), 0,
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = refreshBluetooth()

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) = refreshBluetooth()

    private fun refreshBluetooth() {
        if (link !is BluetoothLink) connect()
        menu.render()
    }

    private companion object {
        val BLUETOOTH_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    }
}
