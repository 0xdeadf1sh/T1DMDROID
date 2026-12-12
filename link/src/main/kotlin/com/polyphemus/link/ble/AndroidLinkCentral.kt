package com.polyphemus.link.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import com.polyphemus.core.model.UiText
import com.polyphemus.link.R
import android.content.Context
import com.polyphemus.core.ble.GattCallbackCompat
import com.polyphemus.core.ble.writeCharacteristicCompat
import com.polyphemus.core.ble.writeDescriptorCompat
import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.link.LinkGatt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** CONNECTED session needs BLUETOOTH_CONNECT (CGM scan is passive); GATT callbacks hop off main. */
@SuppressLint("MissingPermission")
class AndroidLinkCentral(
    private val context: Context,
    private val dispatchers: PolyphemusDispatchers,
    private val scanner: LinkScanner,
) : LinkCentral {

    private val _events = MutableSharedFlow<LinkCentralEvent>(replay = 0, extraBufferCapacity = 64)
    override val events = _events.asSharedFlow()

    private val opLock = Mutex()
    private var gatt: BluetoothGatt? = null

    // Single-flight completions resolved by the GATT callback.
    private var connectDone: CompletableDeferred<Boolean>? = null
    private var mtuDone: CompletableDeferred<Int>? = null
    private var discoverDone: CompletableDeferred<Boolean>? = null
    private var writeDone: CompletableDeferred<Boolean>? = null
    private var readDone: CompletableDeferred<ByteArray?>? = null
    private var cccdDone: CompletableDeferred<Boolean>? = null
    private var rssiDone: CompletableDeferred<Int?>? = null

    @Volatile
    override var isReady: Boolean = false
        private set

    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    override suspend fun connect(target: LinkTarget, timeoutMs: Long): LinkConnection =
        withContext(dispatchers.io) {
            withTimeout(timeoutMs) {
                // A direct connect needs no scan, so it still works while HyperOS suspends scans.
                val known = target as? LinkTarget.Known
                val direct = known?.address
                    ?.let { addr -> runCatching { adapter?.getRemoteDevice(addr) }.getOrNull() }
                    ?.let { withTimeoutOrNull(timeoutMs / 2) { bringUp(it, known.name) } }
                direct ?: run {
                    disconnect()
                    val found = scanner.find(target.matcher(), timeoutMs)
                    bringUp(found.device, found.name)
                        ?: throw IllegalStateException("GATT connection failed before bring-up")
                }
            }
        }

    private fun LinkTarget.matcher(): (String) -> Boolean = when (this) {
        is LinkTarget.Known -> { n -> n == name }
        is LinkTarget.New -> { n -> n.startsWith(prefix) && n !in exclude }
    }

    /** Null when the GATT connection itself fails; throws on a non-link peer. */
    private suspend fun bringUp(device: BluetoothDevice, name: String): LinkConnection? {
        // Armed before connectGatt: requestMtu/discoverServices before STATE_CONNECTED are dropped.
        connectDone = CompletableDeferred()
        val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IllegalStateException("connectGatt returned null (adapter off?)")
        gatt = g
        if (!connectDone!!.await()) {
            disconnect()
            return null
        }

        mtuDone = CompletableDeferred()
        g.requestMtu(LinkGatt.MTU_TARGET)
        val mtu = mtuDone!!.await()

        discoverDone = CompletableDeferred()
        check(g.discoverServices()) { "discoverServices() rejected by the stack" }
        check(discoverDone!!.await()) { "service discovery failed" }

        val service = g.getService(LinkGatt.SERVICE)
            ?: throw IllegalStateException("link service ${LinkGatt.SERVICE} not present")
        listOf(LinkGatt.KEX, LinkGatt.CONTROL, LinkGatt.PUSH, LinkGatt.STATUS).forEach {
            checkNotNull(service.getCharacteristic(it)) { "missing characteristic $it" }
        }
        subscribeControl(g, service.getCharacteristic(LinkGatt.CONTROL))

        isReady = true
        return LinkConnection(deviceName = name, mtu = mtu, address = device.address)
    }

    override suspend fun readStatus(): ByteArray? = opLock.withLock {
        val ch = gatt?.getService(LinkGatt.SERVICE)?.getCharacteristic(LinkGatt.STATUS) ?: return null
        readDone = CompletableDeferred()
        if (gatt?.readCharacteristic(ch) != true) return null
        withTimeout(OP_TIMEOUT_MS) { readDone!!.await() }
    }

    override suspend fun readRssi(): Int? = opLock.withLock {
        val g = gatt ?: return null
        if (!isReady) return null
        rssiDone = CompletableDeferred()
        if (!g.readRemoteRssi()) return null
        runCatching { withTimeout(OP_TIMEOUT_MS) { rssiDone!!.await() } }.getOrNull()
    }

    override suspend fun writeKex(bytes: ByteArray) = writeChar(LinkGatt.KEX, bytes, withResponse = true)

    override suspend fun writePush(bytes: ByteArray) = writeChar(LinkGatt.PUSH, bytes, withResponse = false)

    private suspend fun writeChar(uuid: java.util.UUID, bytes: ByteArray, withResponse: Boolean) =
        opLock.withLock {
            val g = gatt ?: throw IllegalStateException("no GATT connection")
            val ch = g.getService(LinkGatt.SERVICE)?.getCharacteristic(uuid)
                ?: throw IllegalStateException("characteristic $uuid not found")
            val type = if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            writeDone = CompletableDeferred()
            val status = g.writeCharacteristicCompat(ch, bytes, type)
            check(status == BluetoothGatt.GATT_SUCCESS) { "writeCharacteristic($uuid) rejected: $status" }
            check(withTimeout(OP_TIMEOUT_MS) { writeDone!!.await() }) { "write to $uuid failed" }
        }

    override fun disconnect() {
        isReady = false
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
    }

    private suspend fun subscribeControl(g: BluetoothGatt, control: BluetoothGattCharacteristic) {
        check(g.setCharacteristicNotification(control, true)) { "enable CONTROL notify failed" }
        val cccd = control.getDescriptor(LinkGatt.CCCD)
            ?: throw IllegalStateException("CONTROL characteristic has no CCCD")
        cccdDone = CompletableDeferred()
        val status = g.writeDescriptorCompat(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        check(status == BluetoothGatt.GATT_SUCCESS) { "CCCD write rejected: $status" }
        check(withTimeout(OP_TIMEOUT_MS) { cccdDone!!.await() }) { "CCCD write failed" }
    }

    private val callback = object : GattCallbackCompat() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            // A closed attempt's late callback must not fail or drop the live one.
            if (gatt != null && g != gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectDone?.complete(status == BluetoothGatt.GATT_SUCCESS)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val wasReady = isReady
                isReady = false
                connectDone?.complete(false)
                if (wasReady) {
                    emit(LinkCentralEvent.Disconnected(UiText.res(R.string.link_gatt_disconnected, status)))
                }
            }
        }

        // The cached handles are gone, so the link starts over.
        override fun onServiceChanged(g: BluetoothGatt) {
            if (g != gatt || !isReady) return
            isReady = false
            emit(LinkCentralEvent.Disconnected(UiText.res(R.string.link_gatt_service_changed)))
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            mtuDone?.complete(mtu)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            discoverDone?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            writeDone?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            cccdDone?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            readDone?.complete(if (status == BluetoothGatt.GATT_SUCCESS) value else null)
        }

        override fun onNotify(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == LinkGatt.CONTROL) emit(LinkCentralEvent.Notified(value.copyOf()))
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            rssiDone?.complete(if (status == BluetoothGatt.GATT_SUCCESS) rssi else null)
        }
    }

    private fun emit(event: LinkCentralEvent) {
        if (!_events.tryEmit(event)) Timber.tag(TAG).w("dropped link central event (buffer full): %s", event)
    }

    companion object {
        private const val TAG = "DeviceLink"
        private const val OP_TIMEOUT_MS = 10_000L
    }
}
