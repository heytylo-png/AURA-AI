package com.example.apartment

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.DigestInputStream

/** Only the exact Star + Nova + Pip build may receive an app message port. */
internal object ApartmentPack {
    const val NAME = "Nova_V1_Home.html"
    const val LENGTH = 62_626_819L
    const val DIGEST = "4a5f9a278dfc3f95650135939b00d6a0afaa360f703d1958e21eecbe4066c051"

    fun file(context: Context) = File(context.noBackupFilesDir, "starpartment-v1.html")

    // Bounded streaming copy. A cancelled or invalid selection never overwrites the working room.
    fun install(input: InputStream, dest: File) {
        val pending = File.createTempFile("apartment", ".part", dest.parentFile)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            pending.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= LENGTH)
                    hash.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
                require(total == LENGTH && hex(hash.digest()) == DIGEST)
                out.fd.sync()
            }
            check(pending.renameTo(dest))
        } finally {
            pending.delete()
        }
    }

    // Verify and serve the same private file descriptor without putting 60 MB in a String.
    fun open(file: File): FileInputStream {
        val input = FileInputStream(file)
        try {
            require(input.channel.size() == LENGTH)
            val hash = MessageDigest.getInstance("SHA-256")
            val source = DigestInputStream(input, hash)
            val buffer = ByteArray(65536)
            while (source.read(buffer) != -1) { /* stream to digest */ }
            require(hex(hash.digest()) == DIGEST)
            input.channel.position(0)
            return input
        } catch (e: Exception) {
            input.close()
            throw e
        }
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
