package pc.android.mesh

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Events emitted by a Meshtastic radio transport (BLE or test double). */
sealed class MeshTransportEvent {
    data class RadioFound(val radio: MeshDiscoveredRadio) : MeshTransportEvent()
    data object Connected : MeshTransportEvent()
    data class Disconnected(val reason: String? = null) : MeshTransportEvent()
    data class FromRadioPacket(val bytes: ByteArray) : MeshTransportEvent()
    data class Error(val message: String) : MeshTransportEvent()
}

/** Abstract radio transport so [MeshChatController] can be unit-tested without Bluetooth hardware. */
interface MeshRadioTransport {
    val events: Flow<MeshTransportEvent>
    fun startScan()
    fun stopScan()
    fun connect(address: String, deviceName: String)
    fun disconnect()
    fun sendToRadio(bytes: ByteArray): Boolean
}

/**
 * Android 8 (API 26) through Android 16 (API 36) Bluetooth permission helpers.
 * Nothing is requested until the user explicitly chooses to scan or connect.
 */
object MeshBluetoothPermissions {
    fun requiredPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.S -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
        else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun hasScanAndConnectPermissions(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        requiredPermissions(sdkInt).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    fun permissionHelpText(sdkInt: Int = Build.VERSION.SDK_INT): String = if (sdkInt >= Build.VERSION_CODES.S) {
        "Allow Nearby devices to find your radio."
    } else {
        "Android 8–11 requires location permission to scan Bluetooth. KeyLine never reads or shares your location."
    }
}

/**
 * Native Android BLE GATT transport for Meshtastic radios.
 *
 * Privacy & safety guarantees:
 * - Zero Bluetooth adapter access, scanning, or GATT calls on construction.
 * - Never connects or scans until [startScan] or [connect] is explicitly called by user action.
 * - Never logs message bodies, node keys, or radio payloads.
 * - Serializes all GATT operations (Android BLE allows only one in-flight read/write/descriptor op).
 * - Supports Android 8 (API 26) through Android 16 (API 36) GATT APIs cleanly.
 */
class AndroidBleMeshTransport(private val appContext: Context) : MeshRadioTransport {
    private val _events = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 128)
    override val events: Flow<MeshTransportEvent> = _events.asSharedFlow()

    private val serviceUuid = UUID.fromString(MeshtasticProtocol.BLE_SERVICE_UUID)
    private val toRadioUuid = UUID.fromString(MeshtasticProtocol.BLE_TORADIO_UUID)
    private val fromRadioUuid = UUID.fromString(MeshtasticProtocol.BLE_FROMRADIO_UUID)
    private val fromNumUuid = UUID.fromString(MeshtasticProtocol.BLE_FROMNUM_UUID)
    private val cccdUuid = UUID.fromString(MeshtasticProtocol.BLE_CCCD_UUID)

    private var scanner: BluetoothLeScanner? = null
    private var activeScanCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var toRadioChar: BluetoothGattCharacteristic? = null
    private var fromRadioChar: BluetoothGattCharacteristic? = null
    private var fromNumChar: BluetoothGattCharacteristic? = null

    private sealed class GattOp {
        data class WriteToRadio(val bytes: ByteArray) : GattOp()
        data object ReadFromRadio : GattOp()
        data class EnableNotify(val descriptor: BluetoothGattDescriptor) : GattOp()
    }

    private val opQueue = ConcurrentLinkedQueue<GattOp>()
    private val opInFlight = AtomicBoolean(false)
    private val readyEmitted = AtomicBoolean(false)
    private val userInitiatedDisconnect = AtomicBoolean(false)

    private fun bluetoothAdapter(): BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @SuppressLint("MissingPermission")
    override fun startScan() {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            _events.tryEmit(MeshTransportEvent.Error("Bluetooth is not available on this phone."))
            return
        }
        if (!adapter.isEnabled) {
            _events.tryEmit(MeshTransportEvent.Error("Turn on Bluetooth to find your radio."))
            return
        }
        if (!MeshBluetoothPermissions.hasScanAndConnectPermissions(appContext)) {
            _events.tryEmit(MeshTransportEvent.Error(MeshBluetoothPermissions.permissionHelpText()))
            return
        }
        stopScan()

        // Surface already-paired Bluetooth devices first so bonded radios show up right away.
        try {
            adapter.bondedDevices?.forEach { dev ->
                val addr = dev.address ?: return@forEach
                val name = dev.name?.takeIf { it.isNotBlank() } ?: "Radio $addr"
                _events.tryEmit(MeshTransportEvent.RadioFound(MeshDiscoveredRadio(name, addr, rssi = 0, isBonded = true)))
            }
        } catch (_: SecurityException) {
            // Ignore if OS restricts bonded list.
        }

        val leScanner = adapter.bluetoothLeScanner
        if (leScanner == null) {
            _events.tryEmit(MeshTransportEvent.Error("Bluetooth LE scan is not available."))
            return
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val addr = dev.address ?: return
                val name = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                    ?: dev.name?.takeIf { it.isNotBlank() }
                    ?: "Meshtastic ${addr.takeLast(5)}"
                val bonded = try { dev.bondState == BluetoothDevice.BOND_BONDED } catch (_: SecurityException) { false }
                _events.tryEmit(MeshTransportEvent.RadioFound(MeshDiscoveredRadio(name, addr, result.rssi, bonded)))
            }

            override fun onScanFailed(errorCode: Int) {
                _events.tryEmit(MeshTransportEvent.Error("Bluetooth scan failed (code $errorCode)."))
            }
        }
        scanner = leScanner
        activeScanCallback = cb
        try {
            leScanner.startScan(listOf(filter), settings, cb)
        } catch (_: SecurityException) {
            _events.tryEmit(MeshTransportEvent.Error(MeshBluetoothPermissions.permissionHelpText()))
        } catch (_: Exception) {
            _events.tryEmit(MeshTransportEvent.Error("Could not start Bluetooth scan."))
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopScan() {
        val cb = activeScanCallback ?: return
        activeScanCallback = null
        try {
            scanner?.stopScan(cb)
        } catch (_: Exception) {
            // Ignore scan stop errors when Bluetooth turned off.
        }
    }

    @SuppressLint("MissingPermission")
    override fun connect(address: String, deviceName: String) {
        stopScan()
        val adapter = bluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            _events.tryEmit(MeshTransportEvent.Error("Turn on Bluetooth to connect."))
            return
        }
        if (!MeshBluetoothPermissions.hasScanAndConnectPermissions(appContext)) {
            _events.tryEmit(MeshTransportEvent.Error(MeshBluetoothPermissions.permissionHelpText()))
            return
        }
        closeGattInternal()
        userInitiatedDisconnect.set(false)
        readyEmitted.set(false)

        val device = try {
            adapter.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            _events.tryEmit(MeshTransportEvent.Error("Invalid radio address."))
            return
        }
        try {
            gatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (_: SecurityException) {
            _events.tryEmit(MeshTransportEvent.Error(MeshBluetoothPermissions.permissionHelpText()))
        } catch (_: Exception) {
            _events.tryEmit(MeshTransportEvent.Error("Could not connect to radio."))
        }
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        stopScan()
        userInitiatedDisconnect.set(true)
        closeGattInternal()
        _events.tryEmit(MeshTransportEvent.Disconnected(null))
    }

    override fun sendToRadio(bytes: ByteArray): Boolean {
        if (gatt == null || toRadioChar == null) return false
        opQueue.add(GattOp.WriteToRadio(bytes.copyOf()))
        drainQueue()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun closeGattInternal() {
        opQueue.clear()
        opInFlight.set(false)
        toRadioChar = null
        fromRadioChar = null
        fromNumChar = null
        val g = gatt
        gatt = null
        try { g?.disconnect() } catch (_: Exception) {}
        try { g?.close() } catch (_: Exception) {}
    }

    private fun enqueueDrainFromRadio() {
        if (fromRadioChar == null) return
        opQueue.add(GattOp.ReadFromRadio)
        drainQueue()
    }

    @SuppressLint("MissingPermission")
    private fun drainQueue() {
        val g = gatt ?: return
        if (!opInFlight.compareAndSet(false, true)) return
        val op = opQueue.poll()
        if (op == null) {
            opInFlight.set(false)
            return
        }
        val started = try {
            when (op) {
                is GattOp.WriteToRadio -> {
                    val c = toRadioChar
                    if (c == null) false else writeCharCompat(g, c, op.bytes)
                }
                is GattOp.ReadFromRadio -> {
                    val c = fromRadioChar
                    if (c == null) false else g.readCharacteristic(c)
                }
                is GattOp.EnableNotify -> writeDescriptorCompat(g, op.descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            }
        } catch (_: Exception) {
            false
        }
        if (!started) {
            opInFlight.set(false)
            drainQueue()
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeCharCompat(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodesCompat.SUCCESS
        } else {
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.value = value
            g.writeCharacteristic(c)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(g: BluetoothGatt, d: BluetoothGattDescriptor, value: ByteArray): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(d, value) == BluetoothStatusCodesCompat.SUCCESS
        } else {
            d.value = value
            g.writeDescriptor(d)
        }
    }

    private object BluetoothStatusCodesCompat {
        const val SUCCESS = 0
    }

    private fun handleFromRadioBytes(value: ByteArray?) {
        opInFlight.set(false)
        if (value != null && value.isNotEmpty()) {
            _events.tryEmit(MeshTransportEvent.FromRadioPacket(value.copyOf()))
            // Radio FIFO still has packets: keep draining until it returns 0 bytes.
            opQueue.add(GattOp.ReadFromRadio)
        }
        drainQueue()
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.requestMtu(512)) {
                    g.discoverServices()
                }
            } else {
                val wasUser = userInitiatedDisconnect.getAndSet(false)
                closeGattInternal()
                val reason = if (wasUser) null else "Radio disconnected"
                _events.tryEmit(MeshTransportEvent.Disconnected(reason))
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                closeGattInternal()
                _events.tryEmit(MeshTransportEvent.Error("Could not read radio services."))
                return
            }
            val svc = g.getService(serviceUuid)
            val toC = svc?.getCharacteristic(toRadioUuid)
            val fromC = svc?.getCharacteristic(fromRadioUuid)
            val numC = svc?.getCharacteristic(fromNumUuid)
            if (svc == null || toC == null || fromC == null || numC == null) {
                closeGattInternal()
                _events.tryEmit(MeshTransportEvent.Error("This device is not a Meshtastic radio."))
                return
            }
            toRadioChar = toC
            fromRadioChar = fromC
            fromNumChar = numC
            g.setCharacteristicNotification(numC, true)
            val cccd = numC.getDescriptor(cccdUuid)
            if (cccd != null) {
                opQueue.add(GattOp.EnableNotify(cccd))
                drainQueue()
            } else if (readyEmitted.compareAndSet(false, true)) {
                _events.tryEmit(MeshTransportEvent.Connected)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            opInFlight.set(false)
            if (readyEmitted.compareAndSet(false, true)) {
                _events.tryEmit(MeshTransportEvent.Connected)
            }
            drainQueue()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            opInFlight.set(false)
            if (status == BluetoothGatt.GATT_SUCCESS) {
                // After writing ToRadio (e.g. want_config_id or packet), drain FromRadio.
                opQueue.add(GattOp.ReadFromRadio)
            }
            drainQueue()
        }

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == fromRadioUuid) {
                handleFromRadioBytes(value)
            } else {
                opInFlight.set(false)
                drainQueue()
            }
        }

        @Deprecated("API < 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == fromRadioUuid) {
                    handleFromRadioBytes(characteristic.value)
                } else {
                    opInFlight.set(false)
                    drainQueue()
                }
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == fromNumUuid) {
                enqueueDrainFromRadio()
            }
        }

        @Deprecated("API < 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && characteristic.uuid == fromNumUuid) {
                enqueueDrainFromRadio()
            }
        }
    }
}
