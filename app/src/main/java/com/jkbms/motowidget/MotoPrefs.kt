package com.jkbms.motowidget

import android.content.Context

data class MotoConfig(
    val macAddress: String = "",
    val nominalVoltageV: Double = 72.0,
    val nominalCapacityAh: Double = 40.0,
    val riderWeightKg: Double = 100.0,
    val baseWhPerKm: Double = 30.0,
    val reservePercent: Double = 10.0
)

object MotoPrefs {
    private const val PREF_NAME = "jkbms_moto_prefs"

    fun loadConfig(context: Context): MotoConfig {
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return MotoConfig(
            macAddress = p.getString("mac", "") ?: "",
            nominalVoltageV = p.getFloat("voltage_v", 72.0f).toDouble(),
            nominalCapacityAh = p.getFloat("capacity_ah", 40.0f).toDouble(),
            riderWeightKg = p.getFloat("weight_kg", 100.0f).toDouble(),
            baseWhPerKm = p.getFloat("base_wh_km", 30.0f).toDouble(),
            reservePercent = p.getFloat("reserve_pct", 10.0f).toDouble()
        )
    }

    fun saveConfig(context: Context, config: MotoConfig) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("mac", config.macAddress.trim())
            .putFloat("voltage_v", config.nominalVoltageV.toFloat())
            .putFloat("capacity_ah", config.nominalCapacityAh.toFloat())
            .putFloat("weight_kg", config.riderWeightKg.toFloat())
            .putFloat("base_wh_km", config.baseWhPerKm.toFloat())
            .putFloat("reserve_pct", config.reservePercent.toFloat())
            .apply()
    }

    fun saveLastReading(context: Context, data: JkBmsData, statusText: String = "OK") {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt("last_soc", data.socPercent)
            .putFloat("last_voltage", data.voltageV.toFloat())
            .putFloat("last_temp", data.displayTempC.toFloat())
            .putFloat("last_rem_ah", data.remainingAh.toFloat())
            .putFloat("last_nom_ah", data.nominalAh.toFloat())
            .putLong("last_ts", data.timestampMs)
            .putString("last_status", statusText)
            .apply()
    }

    fun saveStatus(context: Context, statusText: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("last_status", statusText)
            .apply()
    }

    fun loadLastReading(context: Context): JkBmsData? {
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (!p.contains("last_soc")) return null
        return JkBmsData(
            socPercent = p.getInt("last_soc", 0),
            voltageV = p.getFloat("last_voltage", 0f).toDouble(),
            currentA = 0.0,
            tempMosC = p.getFloat("last_temp", 0f).toDouble(),
            tempBattery1C = p.getFloat("last_temp", 0f).toDouble(),
            tempBattery2C = p.getFloat("last_temp", 0f).toDouble(),
            remainingAh = p.getFloat("last_rem_ah", 0f).toDouble(),
            nominalAh = p.getFloat("last_nom_ah", 0f).toDouble(),
            timestampMs = p.getLong("last_ts", 0L)
        )
    }

    fun loadLastStatus(context: Context): String {
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return p.getString("last_status", "Toca para actualizar") ?: "Toca para actualizar"
    }
}

object RangeCalculator {
    private const val REFERENCE_WEIGHT_KG = 75.0
    private const val WEIGHT_FACTOR_PER_KG = 0.004 // +0.4% consumo por cada kg extra (~+10% para 100 kg)

    /**
     * Calcula los km restantes estimados considerando el peso del conductor y la reserva de batería.
     */
    fun estimateKm(socPercent: Int, config: MotoConfig): Double {
        val usableSoc = (socPercent - config.reservePercent).coerceAtLeast(0.0)
        val totalWh = config.nominalVoltageV * config.nominalCapacityAh
        val remainingWh = totalWh * (usableSoc / 100.0)

        val weightMultiplier = (1.0 + (config.riderWeightKg - REFERENCE_WEIGHT_KG) * WEIGHT_FACTOR_PER_KG)
            .coerceIn(0.75, 1.8)
        val effectiveWhPerKm = (config.baseWhPerKm * weightMultiplier).coerceAtLeast(1.0)

        return (remainingWh / effectiveWhPerKm).coerceAtLeast(0.0)
    }
}
