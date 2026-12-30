package com.jkbms.motowidget

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Datos principales leídos del JK BMS.
 */
data class JkBmsData(
    val socPercent: Int,
    val voltageV: Double,
    val currentA: Double,
    val tempMosC: Double,
    val tempBattery1C: Double,
    val tempBattery2C: Double,
    val remainingAh: Double,
    val nominalAh: Double,
    val timestampMs: Long = System.currentTimeMillis()
) {
    /**
     * Temperatura máxima relevante para mostrar en el widget (batería o MOS).
     */
    val displayTempC: Double
        get() = listOf(tempBattery1C, tempBattery2C).maxOrNull() ?: tempMosC
}

/**
 * Parser para la trama Cell Info (0x02, 300 bytes) del protocolo BLE JK02 de JK BMS.
 * Referencia de offsets basada en la especificación comunitaria de syssi/esphome-jk-bms.
 */
object JkBmsProtocol {
    val SERVICE_UUID: java.util.UUID = java.util.UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val CHARACTERISTIC_UUID: java.util.UUID = java.util.UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")

    // Comando de solicitud de información de celdas (JK02)
    val CMD_GET_CELL_INFO: ByteArray = byteArrayOf(
        0xAA.toByte(), 0x55.toByte(), 0x90.toByte(), 0xEB.toByte(),
        0x96.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x10
    )

    private val FRAME_HEADER = byteArrayOf(0x55, 0xAA.toByte(), 0xEB.toByte(), 0x90.toByte())
    const val FRAME_MIN_LENGTH = 300

    fun isFrameStart(chunk: ByteArray): Boolean {
        return chunk.size >= 4 &&
            chunk[0] == FRAME_HEADER[0] &&
            chunk[1] == FRAME_HEADER[1] &&
            chunk[2] == FRAME_HEADER[2] &&
            chunk[3] == FRAME_HEADER[3]
    }

    fun parseCellInfoFrame(frame: ByteArray): JkBmsData? {
        if (frame.size < FRAME_MIN_LENGTH) return null
        if (!isFrameStart(frame)) return null
        // Tipo de trama 0x02 = Cell Info
        if ((frame[4].toInt() and 0xFF) != 0x02) return null

        val buf = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)

        // Offsets estándar JK02 (24S/32S)
        val voltageRaw = buf.getInt(150).toLong() and 0xFFFFFFFFL
        val voltageV = voltageRaw * 0.001

        val currentRaw = buf.getInt(158)
        val currentA = currentRaw * 0.001

        val tempBat1Raw = buf.getShort(162).toInt()
        val tempBat2Raw = buf.getShort(164).toInt()
        val tempMosRaw = buf.getShort(144).toInt()

        val socPercent = frame[173].toInt() and 0xFF
        val remainingAhRaw = buf.getInt(174).toLong() and 0xFFFFFFFFL
        val nominalAhRaw = buf.getInt(178).toLong() and 0xFFFFFFFFL

        return JkBmsData(
            socPercent = socPercent.coerceIn(0, 100),
            voltageV = voltageV,
            currentA = currentA,
            tempMosC = tempMosRaw * 0.1,
            tempBattery1C = tempBat1Raw * 0.1,
            tempBattery2C = tempBat2Raw * 0.1,
            remainingAh = remainingAhRaw * 0.001,
            nominalAh = nominalAhRaw * 0.001
        )
    }
}
