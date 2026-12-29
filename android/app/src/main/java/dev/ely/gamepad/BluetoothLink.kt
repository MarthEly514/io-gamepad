package dev.ely.gamepad

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/**
 * The phone as a standard Bluetooth gamepad, so the PC needs no extra software. [address] is the
 * paired PC to call; without one, any PC that pairs can connect. Needs BLUETOOTH_CONNECT.
 */
@SuppressLint("MissingPermission")
class BluetoothLink(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val address: String?,
    initial: PadState,
    onStatus: (LinkStatus) -> Unit,
) : Link(initial, onStatus) {
    private val main = Handler(Looper.getMainLooper())
    private var hid: BluetoothHidDevice? = null
    private var calls = 0 // since the last connection

    @Volatile
    private var host: BluetoothDevice? = null

    init {
        report(LinkStatus(false, "Starting Bluetooth"))
        if (!adapter.getProfileProxy(context, Profile(), BluetoothProfile.HID_DEVICE)) unsupported()
        thread(name = "bluetooth-link", block = ::run)
    }

    private fun unsupported() = report(LinkStatus(false, "This phone can't be a Bluetooth gamepad"))

    private fun run() {
        var last = PadState()
        while (running) {
            val state = next(1000)
            val host = host
            if (host != null) {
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

    private inner class Profile : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            val device = proxy as BluetoothHidDevice
            hid = device
            if (!running) return release()
            val settings = BluetoothHidDeviceAppSdpSettings(
                "I/O Pad", "Phone gamepad", "I/O Pad",
                BluetoothHidDevice.SUBCLASS2_GAMEPAD, PadState.HID_DESCRIPTOR,
            )
            if (!device.registerApp(settings, null, null, context.mainExecutor, Callback())) unsupported()
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            host = null
            report(LinkStatus(false, "Bluetooth is off"))
        }
    }

    private inner class Callback : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) call() else report(LinkStatus(false, "Another app is using Bluetooth input"))
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    calls = 0
                    report(LinkStatus(true, "Connected"))
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == null || host == device) {
                        host = null
                        waiting()
                        main.postDelayed(::call, 5000)
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            hid?.replyReport(device, type, id, if (id.toInt() == PadState.HID_MOUSE) PadState().mouseReport(PadState()) else PadState().hidReport())
        }
    }

    private fun waiting() = report(LinkStatus(false, when {
        address == null -> "Waiting for a PC to pair"
        // A PC that was paired before this app existed refuses the controller until paired again.
        calls > 2 -> "The PC doesn't answer. Is its Bluetooth on? If so, unpair on both sides and pair again."
        else -> "Calling the PC"
    }))

    private fun call() {
        if (!running || host != null) return
        if (address != null) calls++
        waiting()
        if (address != null) hid?.connect(adapter.getRemoteDevice(address))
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
        host?.let { hid?.disconnect(it) }
        release()
    }
}
