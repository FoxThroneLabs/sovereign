package com.sovereign.app

import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

object BootImageParser {
    data class BootImageInfo(
        val magic: String,
        val kernelSize: Int,
        val ramdiskSize: Int,
        val osVersion: String,
        val headerSize: Int,
        val isValid: Boolean
    )

    fun parse(headerBytes: ByteArray): BootImageInfo {
        if (headerBytes.size < 24) {
            return BootImageInfo("", 0, 0, "0.0.0 (2000-0)", 0, false)
        }

        val buffer = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)

        // Read 8 bytes magic
        val magicBytes = ByteArray(8)
        buffer.get(magicBytes)
        val magic = String(magicBytes, StandardCharsets.UTF_8).trimEnd('\u0000')

        val kernelSize = buffer.int
        val ramdiskSize = buffer.int
        val osVersionInt = buffer.int
        val headerSize = buffer.int

        // Decode os_version
        val v = osVersionInt
        val major = (v ushr 25) and 0x7f
        val minor = (v ushr 18) and 0x7f
        val patch = (v ushr 11) and 0x7f
        val year = ((v ushr 4) and 0x7f) + 2000
        val month = v and 0xf

        val osVersionStr = "$major.$minor.$patch ($year-$month)"
        val isValid = (magic == "ANDROID!")

        return BootImageInfo(
            magic = magic,
            kernelSize = kernelSize,
            ramdiskSize = ramdiskSize,
            osVersion = osVersionStr,
            headerSize = headerSize,
            isValid = isValid
        )
    }

    fun testBootParser() {
        val fakeHeader = ByteArray(64)
        val buffer = ByteBuffer.wrap(fakeHeader).order(ByteOrder.LITTLE_ENDIAN)
        val magicBytes = "ANDROID!".toByteArray(StandardCharsets.UTF_8)
        buffer.put(magicBytes)
        buffer.position(8)
        buffer.putInt(1024 * 1024) // kernel_size
        buffer.putInt(512 * 1024)  // ramdisk_size
        buffer.putInt(0x12345678)  // os_version
        buffer.putInt(2048)        // header_size

        val result = parse(fakeHeader)
        Log.d("BootImageParser", "Parser test: $result")
    }
}
