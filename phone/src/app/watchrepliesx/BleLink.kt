// GATT link to the watch, adapted from FMC Companion's BleLink.kt (MIT): https://github.com/fmctools/companion
// A second GATT client on the link Nothing X already holds (cmf-watch-sdk docs/abi-1.4.md, "Writing a host").
package app.watchrepliesx

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class BleError(message: String) : Exception(message)

@SuppressLint("MissingPermission") // MainActivity asks for BLUETOOTH_CONNECT/SCAN before it starts the service
class BleLink(private val context: Context) : Link {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var gatt: BluetoothGatt? = null
    private val chars = mutableMapOf<String, BluetoothGattCharacteristic>()
    private val handlers = CopyOnWriteArrayList<(String, ByteArray) -> Unit>()
    private val ops = Mutex()

    private class Step(val op: Op, val done: CompletableDeferred<Unit> = CompletableDeferred())
    private enum class Op { CONNECT, MTU, SERVICES, DESCRIPTOR, WRITE }

    @Volatile private var step: Step? = null
    @Volatile private var dropped = false
    @Volatile private var mtu = 23

    private fun err(key: String, vararg args: Any?): BleError = BleError(L.t(Settings.lang, key, *args))

    /** The watch Nothing X keeps connected, else the bonded one, else (scan) the one advertising "CMF Watch…". */
    suspend fun connect(scan: Boolean = true) {
        val adapter = manager?.adapter ?: throw err("ble_no_adapter")
        if (!adapter.isEnabled) throw err("ble_off")
        fun isWatch(d: BluetoothDevice) = d.name?.startsWith(WATCH_NAME) == true
        val device = manager.getConnectedDevices(BluetoothProfile.GATT).firstOrNull(::isWatch)
            // a watch with Bluetooth calls is bonded twice under one name, once as BR/EDR: that one has no GATT
            ?: adapter.bondedDevices.firstOrNull { isWatch(it) && it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }
            ?: (if (scan) scan() else null)
            ?: throw err("ble_not_found")
        dropped = false
        gattStep(Op.CONNECT) {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            true
        }
        val g = gatt ?: throw err("ble_connect_failed")
        gattStep(Op.MTU) { g.requestMtu(247) }
        gattStep(Op.SERVICES) { g.discoverServices() }
        for (s in g.services) for (c in s.characteristics) {
            val name = c.uuid.toString().uppercase()
            if (name in KNOWN) chars[name] = c
        }
        if (REQUIRED.any { it !in chars }) throw err("ble_no_answer_patch")
        for (name in NOTIFIES) {
            val c = chars[name] ?: continue
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD) ?: continue
            gattStep(Op.DESCRIPTOR) { writeDescriptor(g, d) }
        }
    }

    fun disconnect() {
        gatt?.run { disconnect(); close() }
        gatt = null
        step?.done?.completeExceptionally(err("ble_disconnected"))
    }

    override fun onNotify(handler: (String, ByteArray) -> Unit) {
        handlers += handler
    }

    /** A frame over MTU-3 goes as one write with response (abi-1.4.md, step 4); Android splits it. */
    override suspend fun write(uuid: String, data: ByteArray) = ops.withLock {
        val g = gatt?.takeUnless { dropped } ?: throw err("ble_disconnected")
        val c = chars[uuid] ?: throw err("ble_no_answer")
        val noResponse = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (data.size > mtu - 3 || !noResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        stepLocked(Op.WRITE) {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = data
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
    }

    private fun writeDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean {
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, on) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            d.value = on
            @Suppress("DEPRECATION")
            g.writeDescriptor(d)
        }
    }

    private suspend fun gattStep(op: Op, start: () -> Any?) = ops.withLock { stepLocked(op, start) }

    private suspend fun stepLocked(op: Op, start: () -> Any?) {
        val s = Step(op)
        step = s
        if (start() == false) throw err("ble_refused")
        withTimeout(STEP_MS) { s.done.await() }
    }

    private suspend fun scan(): BluetoothDevice? {
        val scanner = manager?.adapter?.bluetoothLeScanner ?: return null
        val found = CompletableDeferred<BluetoothDevice>()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                if ((result.scanRecord?.deviceName ?: result.device.name)?.startsWith(WATCH_NAME) == true) found.complete(result.device)
            }
        }
        scanner.startScan(cb)
        return try {
            withTimeoutOrNull(10_000) { found.await() }
        } finally {
            scanner.stopScan(cb)
        }
    }

    private fun finish(op: Op, status: Int) {
        val s = step?.takeIf { it.op == op } ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) s.done.complete(Unit) else s.done.completeExceptionally(err("ble_error", status))
    }

    private fun dispatch(c: BluetoothGattCharacteristic, value: ByteArray) {
        val name = c.uuid.toString().uppercase()
        handlers.forEach { it(name, value) }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> finish(Op.CONNECT, BluetoothGatt.GATT_SUCCESS)
                BluetoothProfile.STATE_DISCONNECTED -> {
                    dropped = true
                    g.close()
                    step?.done?.completeExceptionally(err("ble_disconnected"))
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) this@BleLink.mtu = mtu
            finish(Op.MTU, status) // Android also reports a refused MTU with an error: a refused MTU leaves 23
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(Op.SERVICES, status)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = finish(Op.DESCRIPTOR, status)

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = finish(Op.WRITE, status)

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = dispatch(c, value)

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) dispatch(c, c.value.copyOf())
        }
    }

    private companion object {
        const val WATCH_NAME = "CMF Watch"
        const val STEP_MS = 15_000L
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val REQUIRED = listOf(Uuid.CMD_WRITE, Uuid.CMD_NOTIFY, Uuid.SHELL_WRITE, Uuid.SHELL_NOTIFY)
        val KNOWN = REQUIRED
        val NOTIFIES = listOf(Uuid.CMD_NOTIFY, Uuid.SHELL_NOTIFY)
    }
}
