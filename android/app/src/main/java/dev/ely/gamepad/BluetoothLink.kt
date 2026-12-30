package dev.ely.gamepad

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/**
 * The phone as a standard Bluetooth gamepad, so the PC needs no extra software. [address] is the
 * paired PC to call; without one, the first PC that pairs is it. Needs BLUETOOTH_CONNECT.
 * Everything but sending happens on the main thread.
 */
@SuppressLint("MissingPermission")
class BluetoothLink(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private var address: String?,
    initial: PadState,
    private val onConnected: (address: String) -> Unit,
    onStatus: (LinkStatus) -> Unit,
) : Link(initial, onStatus) {
    private val main = Handler(Looper.getMainLooper())
    private var registered = false
    private var attempts = 0 // to register
    private var calls = 0 // since the last connection

    @Volatile
    private var hid: BluetoothHidDevice? = null

    @Volatile
    private var host: BluetoothDevice? = null

    private val register = Runnable { register() }
    private val registerAgain = Runnable { registerAgain() }
    private val call = Runnable { call() }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                // If Bluetooth goes off while the phone is a gamepad, Android can't make it one again until a restart.
                if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_TURNING_OFF) hid?.unregisterApp()
                return
            }
            if (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0) != BluetoothDevice.BOND_BONDED) return
            @Suppress("DEPRECATION") // the replacement needs Android 13
            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            if (address != null) return
            address = device.address
            callIn(4000) // the PC first looks up what this phone can do
        }
    }

    init {
        report(LinkStatus(false, "Starting Bluetooth"))
        context.registerReceiver(changes, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        })
        if (!adapter.getProfileProxy(context, Profile(), BluetoothProfile.HID_DEVICE)) {
            report(LinkStatus(false, "This phone can't be a Bluetooth gamepad"))
        }
        thread(name = "bluetooth-link", block = ::run)
    }

    /** Switches to another PC, or with null waits for a new one, without giving up the registration. */
    fun choose(address: String?) {
        this.address = address
        calls = 0
        val current = host
        if (current != null && address != null && current.address != address) hid?.disconnect(current)
        call()
    }

    private fun run() {
        var last = PadState()
        while (running) {
            val state = next(1000)
            val host = host
            if (host != null) {
                state.halfway(last)?.let {
                    hid?.sendReport(host, PadState.HID_GAMEPAD, it.hidReport())
                    Thread.sleep(40) // browsers look about every 16
                }
                hid?.sendReport(host, PadState.HID_GAMEPAD, state.hidReport())
                val mouse = state.mouseReport(last)
                if (!mouse.contentEquals(state.mouseReport(state)) || (state.buttons xor last.buttons) and Btn.TOUCHPAD != 0) {
                    hid?.sendReport(host, PadState.HID_MOUSE, mouse)
                }
            }
            last = state
            Thread.sleep(8) // about as fast as a Bluetooth link can deliver
        }
    }

    // Registration. PCs only see a gamepad while it lasts. Android drops it when the app leaves the
    // screen, and refuses a new one, or silently forgets it, while the previous one is still ending.

    private fun register() {
        val device = hid
        if (!running || registered || device == null || !adapter.isEnabled) return
        attempts++
        val settings = BluetoothHidDeviceAppSdpSettings(
            "I/O Pad", "Phone gamepad", "I/O Pad",
            BluetoothHidDevice.SUBCLASS2_GAMEPAD, PadState.HID_DESCRIPTOR,
        )
        val accepted = device.registerApp(settings, null, null, context.mainExecutor, Callback())
        report(LinkStatus(false, when {
            attempts < 5 -> "Getting the gamepad ready"
            accepted -> "Android's Bluetooth is stuck. Restart this phone, then open I/O again."
            else -> "Another app may be using Bluetooth input"
        }))
        main.postDelayed(registerAgain, if (accepted) 2000 else 0) // unless confirmed before that
    }

    private fun registerAgain() {
        if (!running || registered) return
        hid?.unregisterApp()
        main.removeCallbacks(register)
        main.postDelayed(register, 1000)
    }

    private inner class Profile : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            hid = proxy as BluetoothHidDevice
            if (running) register() else release()
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            host = null
            registered = false
            report(LinkStatus(false, "Bluetooth is off"))
        }
    }

    private inner class Callback : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (!running) return
            this@BluetoothLink.registered = registered
            main.removeCallbacks(registerAgain)
            if (registered) {
                attempts = 0
                call()
            } else {
                host = null
                registerAgain()
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (!running) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    address = device.address
                    calls = 0
                    main.removeCallbacks(call)
                    report(LinkStatus(true, "Connected"))
                    onConnected(device.address)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == null || host == device) {
                        host = null
                        if (registered) waiting()
                        callIn(5000)
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            hid?.replyReport(device, type, id, if (id.toInt() == PadState.HID_MOUSE) PadState().mouseReport(PadState()) else PadState().hidReport())
        }
    }

    private fun waiting() = report(LinkStatus(false, when {
        address == null -> "Ready to pair"
        // A PC keeps what it learned while pairing, and refuses a gamepad it didn't see then.
        calls > 2 -> "The PC doesn't answer. In its Bluetooth settings, disconnect this phone and connect it again."
        else -> "Calling the PC"
    }))

    private fun call() {
        if (!running || !registered || host != null) return
        val pc = address
        if (pc != null) calls++
        waiting()
        if (pc != null) {
            hid?.connect(adapter.getRemoteDevice(pc))
            callIn(10_000) // in case there is no answer at all
        }
    }

    private fun callIn(delay: Long) {
        main.removeCallbacks(call)
        main.postDelayed(call, delay)
    }

    private fun release() {
        hid?.let {
            it.unregisterApp()
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
        }
        hid = null
    }

    override fun stop() {
        super.stop()
        main.removeCallbacksAndMessages(null)
        context.unregisterReceiver(changes)
        host?.let { hid?.disconnect(it) }
        release()
    }
}
