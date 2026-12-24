package dev.shaaban.relay.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import dev.shaaban.relay.BleEvents
import dev.shaaban.relay.BleRadio
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.appEnvironment
import java.util.UUID

private val SERVICE_UUID = UUID.fromString(appEnvironment.bleServiceUuid)
private val MAC_TO_PHONE_UUID = UUID.fromString(appEnvironment.bleMacToPhoneUuid)
private val PHONE_TO_MAC_UUID = UUID.fromString(appEnvironment.blePhoneToMacUuid)
/** Client Characteristic Configuration descriptor, which the Mac writes to subscribe to PHONE_TO_MAC. */
private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
private const val DEFAULT_MTU = 23
private const val ATT_HEADER = 3
private const val ADVERTISE_RETRY_DELAY = 10_000L
private const val MAX_ADVERTISE_RETRIES = 6

/**
 * GATT peripheral for one Mac central: the Mac writes chunks to MAC_TO_PHONE and subscribes to PHONE_TO_MAC notifications.
 * Advertises only while active (the core activates it when the LAN is down). All state is main-thread confined.
 */
@SuppressLint("MissingPermission")
class AndroidBleRadio(private val context: Context, private val log: RelayLog) : BleRadio {
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val phoneToMac = BluetoothGattCharacteristic(PHONE_TO_MAC_UUID, BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ).apply {
        addDescriptor(BluetoothGattDescriptor(CCCD_UUID, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
    }

    private var events: BleEvents? = null
    private var active = false
    private var server: BluetoothGattServer? = null
    private var advertising = false
    private var advertiseRetries = 0
    private val retryAdvertising = Runnable { startAdvertising() }

    private val mtus = mutableMapOf<BluetoothDevice, Int>()
    private var central: BluetoothDevice? = null
    private var linkId: String? = null
    private var linkCount = 0

    override fun start(events: BleEvents) {
        this.events = events
        context.registerReceiver(adapterState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun stop() {
        setActive(false)
        runCatching { context.unregisterReceiver(adapterState) }
        events = null
    }

    override fun setActive(active: Boolean) {
        this.active = active
        if (active && canUseBluetooth()) open() else close()
    }

    fun refresh() = setActive(active)

    override fun send(linkId: String, chunk: ByteArray) {
        val device = central
        val gatt = server

        val sent = linkId == this.linkId && device != null && gatt != null &&
            gatt.notifyCharacteristicChanged(device, phoneToMac, false, chunk) == BluetoothStatusCodes.SUCCESS
        if (!sent) events?.onSent(linkId, false)
    }

    override fun disconnect(linkId: String) {
        if (linkId != this.linkId) return
        central?.let { server?.cancelConnection(it) }
        endLink()
    }

    private fun open() {
        if (server != null) {
            if (central == null) startAdvertising()
            return
        }

        val gatt = manager.openGattServer(context, callback) ?: return
        server = gatt

        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(BluetoothGattCharacteristic(MAC_TO_PHONE_UUID, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE))
            addCharacteristic(phoneToMac)
        }

        if (!gatt.addService(service)) close()
    }

    private fun close() {
        stopAdvertising()

        val gatt = server ?: return
        server = null

        central?.let { gatt.cancelConnection(it) }
        endLink()
        mtus.clear()
        gatt.close()
    }

    private fun startAdvertising() {
        if (advertising || server == null || !active) return

        val advertiser = manager.adapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder().addServiceUuid(ParcelUuid(SERVICE_UUID)).build()

        advertising = true
        advertiser.startAdvertising(settings, data, advertiseCallback)
    }

    private fun stopAdvertising() {
        main.removeCallbacks(retryAdvertising)
        advertiseRetries = 0
        if (!advertising) return
        advertising = false
        runCatching { manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
    }

    private fun subscribe(device: BluetoothDevice) {
        if (central != null) {
            if (device != central) server?.cancelConnection(device)
            return
        }

        val id = "ble-${++linkCount}"

        central = device
        linkId = id
        stopAdvertising()
        events?.onConnected(id, maxChunkSize(device))
    }

    private fun endLink() {
        val id = linkId ?: return
        linkId = null
        central = null

        events?.onDisconnected(id)
        startAdvertising()
    }

    private fun maxChunkSize(device: BluetoothDevice) = (mtus[device] ?: DEFAULT_MTU) - ATT_HEADER

    private fun canUseBluetooth(): Boolean {
        val permitted = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            .all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        return permitted && manager.adapter?.isEnabled == true
    }

    private val adapterState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    log.write("Bluetooth turned on")
                    refresh()
                }

                BluetoothAdapter.STATE_TURNING_OFF -> {
                    log.write("Bluetooth turned off")
                    close()
                }
            }
        }
    }

    private val advertiseCallback: AdvertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            main.post { advertiseRetries = 0 }
        }

        override fun onStartFailure(errorCode: Int) {
            main.post {
                advertising = false
                log.write("Bluetooth advertising failed (error $errorCode)")
                runCatching { manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
                if (advertiseRetries < MAX_ADVERTISE_RETRIES) main.postDelayed(retryAdvertising, ADVERTISE_RETRY_DELAY shl advertiseRetries++)
            }
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            main.post { if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising() else close() }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            main.post {
                if (newState != BluetoothProfile.STATE_DISCONNECTED) return@post

                mtus.remove(device)
                if (device == central) {
                    log.write("Bluetooth: Mac disconnected (status $status)")
                    endLink()
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            main.post {
                mtus[device] = mtu
                val id = linkId
                if (device == central && id != null) events?.onMaxChunkSize(id, maxChunkSize(device))
            }
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            main.post {
                val value = if (device == central) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            main.post {
                val valid = descriptor.uuid == CCCD_UUID && !preparedWrite && offset == 0
                if (responseNeeded) server?.sendResponse(device, requestId, status(valid), 0, null)
                if (!valid) return@post

                val subscribing = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (subscribing) subscribe(device) else if (device == central) disconnect(linkId.orEmpty())
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            main.post {
                val id = linkId
                val valid = device == central && id != null && characteristic.uuid == MAC_TO_PHONE_UUID && !preparedWrite && offset == 0

                if (responseNeeded) server?.sendResponse(device, requestId, status(valid), 0, null)
                if (valid) events?.onChunk(id, value)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            main.post {
                val id = linkId
                if (device == central && id != null) events?.onSent(id, status == BluetoothGatt.GATT_SUCCESS)
            }
        }
    }

    private fun status(valid: Boolean) = if (valid) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
}
