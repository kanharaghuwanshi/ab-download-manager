package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.exception.DownloadValidationException
import ir.amirab.downloader.part.MediaSegment
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.cipherSource
import java.io.File
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class HLSDecryptException(message: String, cause: Throwable? = null) : DownloadValidationException(message, cause) {
    override fun isCritical() = true
}

/**
 * MyIDM: AES-128 keys of one stream. Every key is fetched once, before the segments, and kept in the download's
 * temp folder: a paused download can be decrypted later even when the key link has expired by then.
 */
class HLSKeyStore(
    private val client: HttpDownloaderClient,
    private val folder: () -> File,
) {
    private val keys = ConcurrentHashMap<String, ByteArray>()

    suspend fun prepare(credentials: IHLSCredentials, parts: List<MediaSegment>) {
        parts.filter { !it.isCompleted }.mapNotNull { it.keyLink }.distinct().forEach { link ->
            if (keys.containsKey(link)) return@forEach
            val file = fileOf(link)
            val key = file.takeIf { it.length() == KEY_SIZE }?.readBytes() ?: fetch(credentials, link).also {
                file.parentFile.mkdirs()
                file.writeBytes(it)
            }
            keys[link] = key
        }
    }

    private suspend fun fetch(credentials: IHLSCredentials, link: String): ByteArray {
        return client.connect(HLSRequests.forLink(credentials, link), null, null).use { connection ->
            connection.responseInfo.expectSuccess()
            val buffer = Buffer()
            while (buffer.size <= KEY_SIZE) {
                if (connection.source.read(buffer, 1024) == -1L) break
            }
            if (buffer.size != KEY_SIZE) {
                throw HLSDecryptException("the server did not return a valid AES-128 key")
            }
            buffer.readByteArray()
        }
    }

    private fun fileOf(link: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(link.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(folder(), "$name.key")
    }

    fun decrypt(part: MediaSegment, source: Source): Source {
        val link = part.keyLink ?: return source
        val key = keys[link] ?: throw HLSDecryptException("no key for this segment")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivBytes(part.iv)))
        return object : ForwardingSource(source.cipherSource(cipher)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                try {
                    return super.read(sink, byteCount)
                } catch (e: GeneralSecurityException) {
                    throw HLSDecryptException("a segment can't be decrypted (wrong key or damaged data)", e)
                }
            }
        }
    }

    companion object {
        private const val KEY_SIZE = 16L

        /** hex number, with or without 0x, to 16 big-endian bytes */
        fun ivBytes(iv: String?): ByteArray {
            val hex = iv.orEmpty().removePrefix("0x").removePrefix("0X").ifEmpty { "0" }.padStart(32, '0')
            if (hex.length != 32) throw HLSDecryptException("invalid IV: $iv")
            return try {
                ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            } catch (e: NumberFormatException) {
                throw HLSDecryptException("invalid IV: $iv", e)
            }
        }
    }
}
