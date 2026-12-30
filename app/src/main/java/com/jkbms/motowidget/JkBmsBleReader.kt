package com.jkbms.motowidget

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Cliente BLE de una sola lectura:
 * se conecta al JK BMS, solicita una trama de estado, la parsea y se desconecta de inmediato
 * para no bloquear el uso de la app oficial de JK BMS.
 */
class JkBmsBleReader(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private val frameBuffer = ByteArrayOutputStream()
    private var finished = false

    private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    @SuppressLint("MissingPermission")
    fun readOnce(
        macAddress: String,
        timeoutMs: Long = 12_000L,
        onResult: (Result<JkBmsData>) -> Unit
    ) {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onResult(Result.failure(IllegalStateException("Bluetooth apagado o no disponible")))
            return
        }

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(macAddress)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(IllegalArgumentException("Dirección MAC inválida: $macAddress")))
            return
        }

        finished = false
        frameBuffer.reset()

        val timeoutRunnable = Runnable {
            finishWith(Result.failure(IllegalStateException("Tiempo de espera agotado con el JK BMS")), onResult)
        }
        handler.postDelayed(timeoutRunnable, timeoutMs)

        gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!finished) {
                        handler.removeCallbacks(timeoutRunnable)
                        finishWith(Result.failure(IllegalStateException("Desconectado del JK BMS (status=$status)")), onResult)
                    }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    handler.removeCallbacks(timeoutRunnable)
                    finishWith(Result.failure(IllegalStateException("No se pudieron descubrir servicios BLE")), onResult)
                    return
                }
                val service = g.getService(JkBmsProtocol.SERVICE_UUID)
                val characteristic = service?.getCharacteristic(JkBmsProtocol.CHARACTERISTIC_UUID)
                if (characteristic == null) {
                    handler.removeCallbacks(timeoutRunnable)
                    finishWith(Result.failure(IllegalStateException("Servicio FFE0/FFE1 de JK BMS no encontrado")), onResult)
                    return
                }

                g.setCharacteristicNotification(characteristic, true)
                val descriptor = characteristic.getDescriptor(CCCD_UUID)
                if (descriptor != null) {
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    g.writeDescriptor(descriptor)
                } else {
                    requestCellInfo(g, characteristic)
                }
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                val characteristic = g.getService(JkBmsProtocol.SERVICE_UUID)
                    ?.getCharacteristic(JkBmsProtocol.CHARACTERISTIC_UUID)
                if (characteristic != null) {
                    requestCellInfo(g, characteristic)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                handleChunk(characteristic.value ?: return, timeoutRunnable, onResult)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleChunk(value, timeoutRunnable, onResult)
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    private fun requestCellInfo(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        characteristic.value = JkBmsProtocol.CMD_GET_CELL_INFO
        g.writeCharacteristic(characteristic)
    }

    private fun handleChunk(
        chunk: ByteArray,
        timeoutRunnable: Runnable,
        onResult: (Result<JkBmsData>) -> Unit
    ) {
        if (finished) return

        if (JkBmsProtocol.isFrameStart(chunk)) {
            frameBuffer.reset()
        }
        frameBuffer.write(chunk)

        val current = frameBuffer.toByteArray()
        if (current.size >= JkBmsProtocol.FRAME_MIN_LENGTH) {
            val parsed = JkBmsProtocol.parseCellInfoFrame(current)
            if (parsed != null) {
                handler.removeCallbacks(timeoutRunnable)
                finishWith(Result.success(parsed), onResult)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun finishWith(result: Result<JkBmsData>, onResult: (Result<JkBmsData>) -> Unit) {
        if (finished) return
        finished = true
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
        handler.post { onResult(result) }
    }
}
