package com.navtasks.app

import java.io.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Versioned authenticated password backup. Each chunk has a unique GCM nonce;
 * authenticated empty end record prevents truncation. No plaintext exported. */
internal object CertBackupCipher {
    private val magic = "NAVCERT1".toByteArray(Charsets.US_ASCII)
    private const val CHUNK = 65536
    private const val LIMIT = 540L * 1024 * 1024
    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        require(password.size in 10..256)
        val spec = PBEKeySpec(password, salt, 310000, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES").also { bytes.fill(0) }
        } finally { spec.clearPassword() }
    }
    private fun cipher(mode: Int, key: SecretKeySpec, header: ByteArray, prefix: ByteArray, index: Int): Cipher {
        val nonce = ByteBuffer.allocate(12).put(prefix).putInt(index).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, nonce))
            updateAAD(header)
            updateAAD(ByteBuffer.allocate(4).putInt(index).array())
        }
    }
    fun encrypt(input: InputStream, output: OutputStream, password: CharArray) {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val prefix = ByteArray(8).also(random::nextBytes)
        val header = magic + salt + prefix
        val key = key(password, salt)
        val out = DataOutputStream(BufferedOutputStream(output))
        out.write(header)
        val buf = ByteArray(CHUNK)
        var index = 0
        var total = 0L
        while (true) {
            var n = 0
            while (n < buf.size) {
                val count = input.read(buf, n, buf.size - n)
                if (count < 0) break
                if (count > 0) n += count
            }
            total += n
            require(total <= LIMIT)
            val sealed = cipher(Cipher.ENCRYPT_MODE, key, header, prefix, index++).doFinal(buf, 0, n)
            out.writeInt(sealed.size)
            out.write(sealed)
            if (n == 0) break
        }
        out.flush()
        buf.fill(0)
    }
    fun decrypt(input: InputStream, output: OutputStream, password: CharArray) {
        val stream = DataInputStream(BufferedInputStream(input))
        val header = ByteArray(magic.size + 24).also(stream::readFully)
        require(header.copyOfRange(0, magic.size).contentEquals(magic))
        val salt = header.copyOfRange(magic.size, magic.size + 16)
        val prefix = header.copyOfRange(magic.size + 16, header.size)
        val key = key(password, salt)
        var index = 0
        var total = 0L
        while (true) {
            val n = stream.readInt()
            require(n in 16..(CHUNK + 16))
            val sealed = ByteArray(n).also(stream::readFully)
            val clear = cipher(Cipher.DECRYPT_MODE, key, header, prefix, index++).doFinal(sealed)
            if (clear.isEmpty()) {
                require(stream.read() == -1)
                break
            }
            total += clear.size
            require(total <= LIMIT)
            output.write(clear)
            clear.fill(0)
        }
        output.flush()
    }
}
