package com.jkbms.motowidget

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var etMac: EditText
    private lateinit var etVoltage: EditText
    private lateinit var etCapacity: EditText
    private lateinit var etWeight: EditText
    private lateinit var etWhKm: EditText
    private lateinit var etReserve: EditText
    private lateinit var tvResult: TextView
    private lateinit var bleScanner: JkBmsBleScanner

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allOk = grants.values.all { it }
        tvResult.text = if (allOk) {
            "Permisos Bluetooth y GPS concedidos."
        } else {
            "Faltan permisos de Bluetooth o GPS para escanear el JK BMS."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bleScanner = JkBmsBleScanner(this)

        etMac = findViewById(R.id.et_mac)
        etVoltage = findViewById(R.id.et_voltage)
        etCapacity = findViewById(R.id.et_capacity)
        etWeight = findViewById(R.id.et_weight)
        etWhKm = findViewById(R.id.et_wh_km)
        etReserve = findViewById(R.id.et_reserve)
        tvResult = findViewById(R.id.tv_result)

        val config = MotoPrefs.loadConfig(this)
        etMac.setText(config.macAddress)
        etVoltage.setText(config.nominalVoltageV.toString())
        etCapacity.setText(config.nominalCapacityAh.toString())
        etWeight.setText(config.riderWeightKg.toString())
        etWhKm.setText(config.baseWhPerKm.toString())
        etReserve.setText(config.reservePercent.toString())

        findViewById<Button>(R.id.btn_scan).setOnClickListener {
            startAutoScan()
        }

        findViewById<Button>(R.id.btn_save).setOnClickListener {
            saveCurrentConfig()
            JkBmsWidgetProvider.updateAllWidgets(this)
            val est100 = RangeCalculator.estimateKm(100, MotoPrefs.loadConfig(this))
            tvResult.text = String.format(
                Locale.getDefault(),
                "Guardado. Con 100%% de batería tendrías ~%.0f km estimados.",
                est100
            )
        }

        findViewById<Button>(R.id.btn_test_read).setOnClickListener {
            val saved = saveCurrentConfig()
            if (saved.macAddress.isBlank()) {
                tvResult.text = "Primero ingresa la dirección MAC del JK BMS."
                return@setOnClickListener
            }
            if (!hasBlePermissions()) {
                requestBlePermissions()
                return@setOnClickListener
            }

            tvResult.text = "Conectando al JK BMS..."
            JkBmsBleReader(applicationContext).readOnce(saved.macAddress) { result ->
                result.onSuccess { data ->
                    MotoPrefs.saveLastReading(this, data, "OK")
                    JkBmsWidgetProvider.updateAllWidgets(this)
                    val km = RangeCalculator.estimateKm(data.socPercent, saved)
                    tvResult.text = String.format(
                        Locale.getDefault(),
                        "Lectura OK: %d%% | %.1f °C | %.1f V | ~%.0f km",
                        data.socPercent,
                        data.displayTempC,
                        data.voltageV,
                        km
                    )
                }.onFailure { err ->
                    tvResult.text = "Error: ${err.message}"
                }
            }
        }

        if (!hasBlePermissions()) {
            requestBlePermissions()
        }
    }

    private fun saveCurrentConfig(): MotoConfig {
        val config = MotoConfig(
            macAddress = etMac.text.toString().trim(),
            nominalVoltageV = etVoltage.text.toString().toDoubleOrNull() ?: 72.0,
            nominalCapacityAh = etCapacity.text.toString().toDoubleOrNull() ?: 40.0,
            riderWeightKg = etWeight.text.toString().toDoubleOrNull() ?: 100.0,
            baseWhPerKm = etWhKm.text.toString().toDoubleOrNull() ?: 30.0,
            reservePercent = etReserve.text.toString().toDoubleOrNull() ?: 10.0
        )
        MotoPrefs.saveConfig(this, config)
        return config
    }

    private fun startAutoScan() {
        if (!hasBlePermissions()) {
            requestBlePermissions()
            return
        }
        if (!bleScanner.isBluetoothEnabled()) {
            tvResult.text = "Activa el Bluetooth para buscar tu JK BMS."
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        if (!bleScanner.isLocationEnabled()) {
            tvResult.text = "Activa el GPS/Ubicación para que Android muestre dispositivos BLE."
            AlertDialog.Builder(this)
                .setTitle("GPS requerido")
                .setMessage("Para encontrar el JK BMS por Bluetooth, Android necesita que actives la Ubicación (GPS).")
                .setPositiveButton("Activar GPS") { _, _ ->
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }

        tvResult.text = "Buscando JK BMS cercanos (8 segundos)..."
        bleScanner.scan(
            durationMs = 8_000L,
            onDeviceFound = { list ->
                tvResult.text = "Buscando... ${list.size} dispositivo(s) encontrado(s)."
            },
            onFinished = { result ->
                result.onSuccess { devices ->
                    if (devices.isEmpty()) {
                        tvResult.text = "No se encontraron dispositivos BLE. Acércate a la moto y verifica que la app oficial no esté conectada."
                    } else {
                        showDevicePicker(devices)
                    }
                }.onFailure { err ->
                    tvResult.text = "Error de escaneo: ${err.message}"
                }
            }
        )
    }

    private fun showDevicePicker(devices: List<ScannedBmsDevice>) {
        val labels = devices.map { "${it.name}\n${it.macAddress} (${it.rssi} dBm)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Selecciona tu JK BMS")
            .setItems(labels) { _, which ->
                val selected = devices[which]
                etMac.setText(selected.macAddress)
                val saved = saveCurrentConfig()
                tvResult.text = "Seleccionado ${selected.name}. Leyendo datos..."
                JkBmsBleReader(applicationContext).readOnce(saved.macAddress) { readResult ->
                    readResult.onSuccess { data ->
                        MotoPrefs.saveLastReading(this, data, "OK")
                        JkBmsWidgetProvider.updateAllWidgets(this)
                        val km = RangeCalculator.estimateKm(data.socPercent, saved)
                        tvResult.text = String.format(
                            Locale.getDefault(),
                            "Lectura OK: %d%% | %.1f °C | %.1f V | ~%.0f km",
                            data.socPercent,
                            data.displayTempC,
                            data.voltageV,
                            km
                        )
                    }.onFailure { err ->
                        tvResult.text = "Guardado ${selected.macAddress}, pero falló la lectura: ${err.message}"
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun onDestroy() {
        bleScanner.stopScan()
        super.onDestroy()
    }

    private fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun hasBlePermissions(): Boolean {
        return requiredPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestBlePermissions() {
        permissionLauncher.launch(requiredPermissions())
    }
}
