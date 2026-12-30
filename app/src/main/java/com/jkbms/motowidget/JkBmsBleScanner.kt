package com.jkbms.motowidget

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid

data class ScannedBmsDevice(
    val name: String,
    val macAddress: String,
    val rssi: Int
)

/**
 * Escáner BLE automático para encontrar dispositivos JK BMS cercanos.
 * Filtra primero por servicio FFE0 o nombres típicos de JK BMS,
 * y también incluye cualquier otro dispositivo BLE si se desactiva el filtro estricto.
 */
class JkBmsBleScanner(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var activeCallback: ScanCallback? = null
    private var scanning = false

    fun isBluetoothEnabled(): Boolean {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter?.isEnabled == true
    }

    fun isLocationEnabled(): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        return lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true ||
            lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
    }

    @SuppressLint("MissingPermission")
    fun scan(
        durationMs: Long = 8_000L,
        onDeviceFound: (List<ScannedBmsDevice>) -> Unit,
        onFinished: (Result<List<ScannedBmsDevice>>) -> Unit
    ) {
        if (scanning) return

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onFinished(Result.failure(IllegalStateException("Activa el Bluetooth para escanear.")))
            return
        }

        val bleScanner = adapter.bluetoothLeScanner
        if (bleScanner == null) {
            onFinished(Result.failure(IllegalStateException("El escáner BLE no está disponible.")))
            return
        }

        scanner = bleScanner
        scanning = true
        val found = LinkedHashMap<String, ScannedBmsDevice>()
        val targetServiceUuid = ParcelUuid(JkBmsProtocol.SERVICE_UUID)

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val address = device.address ?: return
                val rawName = result.scanRecord?.deviceName ?: device.name ?: "Sin nombre"
                val hasJkService = result.scanRecord?.serviceUuids?.contains(targetServiceUuid) == true
                val looksLikeJk = hasJkService ||
                    rawName.contains("JK", ignoreCase = true) ||
                    rawName.contains("BMS", ignoreCase = true)

                // Guardamos todos los dispositivos encontrados, pero priorizamos los JK BMS al ordenar
                val label = if (looksLikeJk && !rawName.contains("JK", ignoreCase = true)) {
                    "$rawName (JK BMS)"
                } else {
                    rawName
                }
                found[address] = ScannedBmsDevice(name = label, macAddress = address, rssi = result.rssi)
                val sorted = found.values.sortedWith(
                    compareByDescending<ScannedBmsDevice> {
                        it.name.contains("JK", ignoreCase = true) || it.name.contains("BMS", ignoreCase = true)
                    }.thenByDescending { it.rssi }
                )
                handler.post { onDeviceFound(sorted) }
            }

            override fun onScanFailed(errorCode: Int) {
                stopScan()
                handler.post {
                    onFinished(Result.failure(IllegalStateException("Error al escanear BLE (código $errorCode)")))
                }
            }
        }

        activeCallback = callback
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        bleScanner.startScan(null, settings, callback)

        handler.postDelayed({
            if (!scanning) return@postDelayed
            stopScan()
            val sorted = found.values.sortedWith(
                compareByDescending<ScannedBmsDevice> {
                    it.name.contains("JK", ignoreCase = true) || it.name.contains("BMS", ignoreCase = true)
                }.thenByDescending { it.rssi }
            )
            onFinished(Result.success(sorted))
        }, durationMs)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!scanning) return
        scanning = false
        try {
            activeCallback?.let { scanner?.stopScan(it) }
        } catch (_: Exception) {
        }
        activeCallback = null
        scanner = null
    }
}
