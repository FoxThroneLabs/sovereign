package com.sovereign.app

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.system.exitProcess

const val SOVEREIGN_DAEMON_VERSION = "0.2.0"

class SovereignDaemonClient {

    companion object {

        // Repointed to the Attempt 60+ systemless daemon: it listens on the
        // ABSTRACT socket @sovereignd (a filesystem sock_file is denied under
        // the daemon's SELinux domain) and drops the per-boot token at
        // /dev/sovereign/token (system_file, 0444). Legacy /data/adb paths
        // kept only as read fallbacks for older on-device setups.
        private const val SOCKET_NAME = "sovereignd"
        private const val TOKEN_PATH = "/dev/sovereign/token"
        private const val TOKEN_PATH_LEGACY = "/vendor/etc/sovereign/token"
        private const val TOKEN_PATH_LEGACY2 = "/data/adb/sovereign/token"

        @JvmStatic
        fun main(args: Array<String>) {
            val command = if (args.isNotEmpty()) args.joinToString(" ") else "status"
            try {
                val tokenFile = sequenceOf(TOKEN_PATH, TOKEN_PATH_LEGACY, TOKEN_PATH_LEGACY2)
                    .map { File(it) }
                    .firstOrNull { it.canRead() }
                if (tokenFile == null) {
                    println("err Token file not found")
                    exitProcess(1)
                }
                val tokenHex = tokenFile.readText().trim()
                val tokenBytes = hexDecode(tokenHex)

                val socket = LocalSocket()
                val address = LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT)
                socket.connect(address)
                socket.soTimeout = 5000

                val inputStream = DataInputStream(socket.inputStream)
                val outputStream = DataOutputStream(socket.outputStream)

                // 1. Read nonce frame
                val nonceLen = inputStream.readInt()
                val nonceBuf = ByteArray(nonceLen)
                inputStream.readFully(nonceBuf)
                val nonceStr = String(nonceBuf, Charsets.UTF_8).trim()

                if (!nonceStr.startsWith("nonce ")) {
                    println("err Invalid nonce frame from daemon: $nonceStr")
                    exitProcess(1)
                }

                val nonceHex = nonceStr.substringAfter("nonce ").trim()
                val nonceBytes = hexDecode(nonceHex)

                // 2. Compute HMAC-SHA256
                val hmacHex = computeHmacSha256(tokenBytes, nonceBytes)

                // 3. Send auth frame
                val authMsg = "auth $hmacHex"
                val authBytes = authMsg.toByteArray(Charsets.UTF_8)
                outputStream.writeInt(authBytes.size)
                outputStream.write(authBytes)
                outputStream.flush()

                // 4. Send command frame
                val cmdBytes = command.toByteArray(Charsets.UTF_8)
                outputStream.writeInt(cmdBytes.size)
                outputStream.write(cmdBytes)
                outputStream.flush()

                // 5. Read response frame
                val respLen = inputStream.readInt()
                val respBuf = ByteArray(respLen)
                inputStream.readFully(respBuf)
                val respStr = String(respBuf, Charsets.UTF_8).trim()

                socket.close()

                println(respStr)

                if (respStr.startsWith("ok")) {
                    exitProcess(0)
                } else {
                    exitProcess(1)
                }
            } catch (e: Exception) {
                println("err ${e.message ?: "Unknown client error"}")
                exitProcess(1)
            }
        }

        private fun computeHmacSha256(key: ByteArray, data: ByteArray): String {
            val mac = Mac.getInstance("HmacSHA256")
            val secretKey = SecretKeySpec(key, "HmacSHA256")
            mac.init(secretKey)
            val hmacBytes = mac.doFinal(data)
            return hexEncode(hmacBytes)
        }

        private fun hexDecode(hex: String): ByteArray {
            val cleanHex = hex.replace(" ", "").lowercase()
            val len = cleanHex.length
            val result = ByteArray(len / 2)
            for (i in 0 until len step 2) {
                val first = Character.digit(cleanHex[i], 16)
                val second = Character.digit(cleanHex[i + 1], 16)
                result[i / 2] = ((first shl 4) + second).toByte()
            }
            return result
        }

        private fun hexEncode(bytes: ByteArray): String {
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                sb.append(String.format("%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }
    }
}
