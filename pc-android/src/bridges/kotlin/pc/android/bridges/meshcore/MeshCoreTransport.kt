package pc.android.bridges.meshcore

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

fun interface MeshCoreFrameListener {
    fun onFrame(payload: ByteArray)
}

/**
 * Transport abstraction for MeshCore companion radios (BLE Nordic UART, USB serial, or TCP).
 */
interface MeshCoreTransport {
    fun open(endpoint: String, listener: MeshCoreFrameListener)
    fun sendFrame(payload: ByteArray)
    fun close()
}

fun interface MeshCoreTransportFactory {
    fun create(): MeshCoreTransport
}

/** Parsed MeshCore radio endpoint (ble:<MAC>, usb:<device-or-auto>, or tcp:<host>:<port> / <host>:<port>). */
sealed class MeshCoreEndpoint {
    data class Ble(val macAddress: String) : MeshCoreEndpoint()
    data class Usb(val deviceSelector: String) : MeshCoreEndpoint()
    data class Tcp(val host: String, val port: Int) : MeshCoreEndpoint()

    companion object {
        private val MAC_REGEX = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")

        fun parse(raw: String): MeshCoreEndpoint? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            if (s.startsWith("ble:", ignoreCase = true)) {
                val mac = s.substring(4).trim().uppercase()
                return if (MAC_REGEX.matches(mac)) Ble(mac) else null
            }
            if (s.equals("usb", ignoreCase = true)) return Usb("auto")
            if (s.startsWith("usb:", ignoreCase = true)) {
                val sel = s.substring(4).trim().ifEmpty { "auto" }
                return Usb(sel)
            }
            val tcpRaw = if (s.startsWith("tcp:", ignoreCase = true)) s.substring(4).trim() else s
            val idx = tcpRaw.lastIndexOf(':')
            if (idx <= 0 || idx >= tcpRaw.length - 1) return null
            val host = tcpRaw.substring(0, idx).trim()
            val port = tcpRaw.substring(idx + 1).trim().toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            return Tcp(host, port)
        }
    }
}

/**
 * Incremental decoder for MeshCore USB/TCP stream frames ('>' + LE16 length + payload).
 * Safely handles arbitrary chunk boundaries, multi-frame packets, and leading noise bytes.
 */
class MeshCoreStreamFrameDecoder {
    private val buf = ByteArrayOutputStream()

    fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<ByteArray> {
        if (length <= 0) return emptyList()
        buf.write(chunk, offset, length)
        val out = mutableListOf<ByteArray>()
        var data = buf.toByteArray()
        var pos = 0
        while (pos < data.size) {
            if (data[pos] != MeshCoreProtocol.FRAME_RADIO_TO_APP) {
                pos++
                continue
            }
            if (pos + 3 > data.size) break
            val frameLen = (data[pos + 1].toInt() and 0xFF) or ((data[pos + 2].toInt() and 0xFF) shl 8)
            if (pos + 3 + frameLen > data.size) break
            out += data.copyOfRange(pos + 3, pos + 3 + frameLen)
            pos += 3 + frameLen
        }
        buf.reset()
        if (pos < data.size) {
            buf.write(data, pos, data.size - pos)
        }
        return out
    }
}

/**
 * Routes MeshCore endpoints across Android BLE, Android USB Serial, and TCP without touching
 * Bluetooth or USB hardware until [open] is explicitly called.
 */
class RoutingMeshCoreTransport(private val appContext: Context) : MeshCoreTransport {
    @Volatile private var active: MeshCoreTransport? = null

    override fun open(endpoint: String, listener: MeshCoreFrameListener) {
        val parsed = MeshCoreEndpoint.parse(endpoint)
            ?: error("Use ble:AA:BB:CC:DD:EE:FF, usb:auto, or host:port for MeshCore radio.")
        close()
        val impl: MeshCoreTransport = when (parsed) {
            is MeshCoreEndpoint.Ble -> AndroidBleMeshCoreTransport(appContext)
            is MeshCoreEndpoint.Usb -> AndroidUsbMeshCoreTransport(appContext)
            is MeshCoreEndpoint.Tcp -> TcpMeshCoreTransport()
        }
        active = impl
        impl.open(endpoint, listener)
    }

    override fun sendFrame(payload: ByteArray) {
        val t = active ?: error("MeshCore radio is not connected.")
        t.sendFrame(payload)
    }

    override fun close() {
        runCatching { active?.close() }
        active = null
    }
}

/**
 * TCP transport for MeshCore companion radios (e.g. Wi-Fi companion firmware or local bridge).
 * Endpoint format: "host:port" or "tcp:host:port".
 */
class TcpMeshCoreTransport : MeshCoreTransport {
    @Volatile private var socket: Socket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var closed = false
    private var readerThread: Thread? = null

    override fun open(endpoint: String, listener: MeshCoreFrameListener) {
        val parsed = MeshCoreEndpoint.parse(endpoint) as? MeshCoreEndpoint.Tcp
            ?: error("Use host:port for MeshCore TCP radio.")
        val sock = Socket()
        sock.connect(InetSocketAddress(parsed.host, parsed.port), 5_000)
        socket = sock
        out = sock.getOutputStream()
        closed = false

        val input = DataInputStream(sock.getInputStream())
        readerThread = Thread({
            try {
                while (!closed && !sock.isClosed) {
                    val marker = input.read()
                    if (marker < 0) break
                    if (marker.toByte() != MeshCoreProtocol.FRAME_RADIO_TO_APP) continue
                    val lo = input.read()
                    val hi = input.read()
                    if (lo < 0 || hi < 0) break
                    val len = (lo and 0xFF) or ((hi and 0xFF) shl 8)
                    val buf = ByteArray(len)
                    input.readFully(buf)
                    listener.onFrame(buf)
                }
            } catch (_: Exception) {
                // Socket closed cleanly on disconnect
            }
        }, "kl-meshcore-rx").apply {
            isDaemon = true
            start()
        }
    }

    override fun sendFrame(payload: ByteArray) {
        val stream = out ?: error("MeshCore radio is not connected.")
        val framed = MeshCoreProtocol.encodeStreamFrame(payload)
        synchronized(stream) {
            stream.write(framed)
            stream.flush()
        }
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
        socket = null
        out = null
        readerThread = null
    }
}

/**
 * Native Android BLE GATT transport for MeshCore companion radios using Nordic UART Service (NUS).
 *
 * Security & privacy invariants:
 * - Zero Bluetooth adapter access on construction; touches BLE only when [open] is called.
 * - Never logs radio frames, keys, or message text.
 * - Serializes GATT writes cleanly across Android 8 (API 26) through Android 16 (API 36).
 */
class AndroidBleMeshCoreTransport(private val appContext: Context) : MeshCoreTransport {
    private val closed = AtomicBoolean(false)
    private val writeQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var rxChar: BluetoothGattCharacteristic? = null
    @Volatile private var writerThread: Thread? = null
    private val writeDoneLatchLock = Any()
    @Volatile private var pendingWriteLatch: CountDownLatch? = null

    @SuppressLint("MissingPermission")
    override fun open(endpoint: String, listener: MeshCoreFrameListener) {
        val parsed = MeshCoreEndpoint.parse(endpoint) as? MeshCoreEndpoint.Ble
            ?: error("Use ble:AA:BB:CC:DD:EE:FF for MeshCore Bluetooth radio.")
        val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: error("Bluetooth is not available on this phone.")
        val adapter: BluetoothAdapter = bm.adapter
            ?: error("Bluetooth is off.")
        if (!adapter.isEnabled) error("Turn on Bluetooth to connect your MeshCore radio.")

        closed.set(false)
        val device = adapter.getRemoteDevice(parsed.macAddress)
        val readyLatch = CountDownLatch(1)
        val connectError = AtomicReference<String?>(null)

        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectError.set("Could not connect to MeshCore Bluetooth radio.")
                    readyLatch.countDown()
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.discoverServices()
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    connectError.set("Could not find MeshCore radio service.")
                    readyLatch.countDown()
                    return
                }
                val svc = g.getService(NUS_SERVICE_UUID)
                val rx = svc?.getCharacteristic(NUS_RX_CHAR_UUID)
                val tx = svc?.getCharacteristic(NUS_TX_CHAR_UUID)
                if (rx == null || tx == null) {
                    connectError.set("This Bluetooth device does not support MeshCore.")
                    readyLatch.countDown()
                    return
                }
                rxChar = rx
                g.setCharacteristicNotification(tx, true)
                val cccd = tx.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        g.writeDescriptor(cccd)
                    }
                } else {
                    readyLatch.countDown()
                }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    connectError.set("Could not enable MeshCore notifications.")
                }
                readyLatch.countDown()
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                synchronized(writeDoneLatchLock) { pendingWriteLatch?.countDown() }
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                c: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (c.uuid == NUS_TX_CHAR_UUID && value.isNotEmpty()) {
                    listener.onFrame(value.copyOf())
                }
            }

            @Deprecated("API < 33 callback")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && c.uuid == NUS_TX_CHAR_UUID) {
                    @Suppress("DEPRECATION")
                    val v = c.value
                    if (v != null && v.isNotEmpty()) listener.onFrame(v.copyOf())
                }
            }
        }

        val g = device.connectGatt(appContext, false, cb, BluetoothDeviceTransport.TRANSPORT_LE)
            ?: error("Could not start Bluetooth connection.")
        gatt = g

        if (!readyLatch.await(12, TimeUnit.SECONDS)) {
            close()
            error("Timed out connecting to MeshCore Bluetooth radio.")
        }
        connectError.get()?.let {
            close()
            error(it)
        }

        writerThread = Thread({
            while (!closed.get()) {
                val frame = runCatching { writeQueue.poll(500, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                val activeGatt = gatt ?: break
                val ch = rxChar ?: break
                val latch = CountDownLatch(1)
                synchronized(writeDoneLatchLock) { pendingWriteLatch = latch }
                val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    activeGatt.writeCharacteristic(ch, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                        android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    ch.value = frame
                    @Suppress("DEPRECATION")
                    ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    @Suppress("DEPRECATION")
                    activeGatt.writeCharacteristic(ch)
                }
                if (ok) latch.await(3, TimeUnit.SECONDS)
            }
        }, "kl-meshcore-ble-tx").apply {
            isDaemon = true
            start()
        }
    }

    override fun sendFrame(payload: ByteArray) {
        if (closed.get() || gatt == null || rxChar == null) error("MeshCore Bluetooth radio is not connected.")
        writeQueue.offer(payload.copyOf())
    }

    @SuppressLint("MissingPermission")
    override fun close() {
        closed.set(true)
        synchronized(writeDoneLatchLock) { pendingWriteLatch?.countDown() }
        writeQueue.clear()
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        rxChar = null
        writerThread = null
    }

    companion object {
        val NUS_SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val NUS_RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        val NUS_TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}

private object BluetoothDeviceTransport {
    const val TRANSPORT_LE = 2 // BluetoothDevice.TRANSPORT_LE
}

/**
 * Native Android USB Host bulk-transfer transport for USB-connected MeshCore companion radios.
 * Supports standard CDC-ACM / serial bulk IN+OUT endpoints with '<' / '>' framing.
 */
class AndroidUsbMeshCoreTransport(private val appContext: Context) : MeshCoreTransport {
    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    @Volatile private var connection: UsbDeviceConnection? = null
    @Volatile private var usbInterface: UsbInterface? = null
    @Volatile private var epOut: UsbEndpoint? = null
    @Volatile private var epIn: UsbEndpoint? = null
    @Volatile private var readerThread: Thread? = null

    override fun open(endpoint: String, listener: MeshCoreFrameListener) {
        val parsed = MeshCoreEndpoint.parse(endpoint) as? MeshCoreEndpoint.Usb
            ?: error("Use usb:auto or usb:<device> for MeshCore USB radio.")
        val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: error("USB host is not available on this phone.")

        val devices = usbManager.deviceList.values
        val target: UsbDevice = if (parsed.deviceSelector.equals("auto", ignoreCase = true)) {
            devices.firstOrNull { findSerialEndpoints(it) != null }
                ?: error("No MeshCore USB radio found. Plug it in and try again.")
        } else {
            devices.firstOrNull {
                it.deviceName.equals(parsed.deviceSelector, ignoreCase = true) ||
                    it.productName?.contains(parsed.deviceSelector, ignoreCase = true) == true
            } ?: error("USB radio not found.")
        }

        if (!usbManager.hasPermission(target)) {
            error("Allow USB access for your MeshCore radio and try again.")
        }

        val (iface, inEp, outEp) = findSerialEndpoints(target)
            ?: error("USB device does not expose serial bulk endpoints.")

        val conn = usbManager.openDevice(target)
            ?: error("Could not open MeshCore USB radio.")
        if (!conn.claimInterface(iface, true)) {
            conn.close()
            error("Could not claim MeshCore USB interface.")
        }

        // Standard CDC-ACM 115200 8N1 line coding + DTR/RTS (ignored harmlessly by non-CDC adapters)
        val lineCoding = byteArrayOf(
            0x00, 0xC2.toByte(), 0x01, 0x00, // 115200 LE
            0x00, // 1 stop bit
            0x00, // no parity
            0x08, // 8 data bits
        )
        conn.controlTransfer(0x21, 0x20, 0, iface.id, lineCoding, lineCoding.size, 500)
        conn.controlTransfer(0x21, 0x22, 0x03, iface.id, null, 0, 500)

        closed.set(false)
        connection = conn
        usbInterface = iface
        epIn = inEp
        epOut = outEp

        val decoder = MeshCoreStreamFrameDecoder()
        readerThread = Thread({
            val buf = ByteArray(maxOf(inEp.maxPacketSize, 512))
            while (!closed.get()) {
                val n = conn.bulkTransfer(inEp, buf, buf.size, 500)
                if (n > 0) {
                    for (frame in decoder.feed(buf, 0, n)) {
                        listener.onFrame(frame)
                    }
                }
            }
        }, "kl-meshcore-usb-rx").apply {
            isDaemon = true
            start()
        }
    }

    override fun sendFrame(payload: ByteArray) {
        val conn = connection ?: error("MeshCore USB radio is not connected.")
        val out = epOut ?: error("MeshCore USB radio is not connected.")
        val framed = MeshCoreProtocol.encodeStreamFrame(payload)
        synchronized(writeLock) {
            val wrote = conn.bulkTransfer(out, framed, framed.size, 2_000)
            if (wrote < framed.size) error("Could not send frame to MeshCore USB radio.")
        }
    }

    override fun close() {
        closed.set(true)
        val iface = usbInterface
        runCatching { if (iface != null) connection?.releaseInterface(iface) }
        runCatching { connection?.close() }
        connection = null
        usbInterface = null
        epIn = null
        epOut = null
        readerThread = null
    }

    private fun findSerialEndpoints(device: UsbDevice): Triple<UsbInterface, UsbEndpoint, UsbEndpoint>? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            var inEp: UsbEndpoint? = null
            var outEp: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep
                    else if (ep.direction == UsbConstants.USB_DIR_OUT) outEp = ep
                }
            }
            if (inEp != null && outEp != null) return Triple(iface, inEp, outEp)
        }
        return null
    }
}
