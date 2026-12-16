package dev.apkcontainer.format

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

object Sha256 {
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun of(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun of(file: File): String = file.inputStream().use { of(it) }

    fun of(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        return hex(md.digest())
    }

    /** Copies [input] to [output] and returns (bytesCopied, sha256 of the copied bytes). */
    fun copyAndHash(input: InputStream, output: OutputStream, onProgress: (Long) -> Unit = {}): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
            output.write(buf, 0, n)
            total += n
            onProgress(total)
        }
        return total to hex(md.digest())
    }

    /** Pretty-prints a fingerprint as AA:BB:CC... */
    fun colonize(hex: String): String = hex.uppercase().chunked(2).joinToString(":")
}
