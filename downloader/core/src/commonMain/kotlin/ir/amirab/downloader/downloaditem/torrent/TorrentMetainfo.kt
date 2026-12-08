package ir.amirab.downloader.downloaditem.torrent

import java.net.URLDecoder
import java.security.MessageDigest

/** one file of a torrent; [path] is relative to the torrent's root folder, [index] counts from 0 */
data class TorrentFile(val index: Int, val path: List<String>, val length: Long) {
    val pathString get() = path.joinToString("/")
}

/**
 * MyIDM: what the app needs from a `.torrent` file. [isMultiFile]: the files are inside a folder called [name],
 * otherwise [name] is the only file.
 */
class TorrentMetainfo(
    val infoHash: String,
    val name: String,
    val files: List<TorrentFile>,
    val isMultiFile: Boolean,
    val pieceLength: Long,
    val isPrivate: Boolean,
) {
    val totalLength get() = files.sumOf { it.length }

    fun lengthOf(selected: List<Int>?): Long =
        if (selected == null) totalLength else files.filter { it.index in selected }.sumOf { it.length }

    companion object {
        fun parse(data: ByteArray): TorrentMetainfo {
            val root = Bencode.decode(data) as? BValue.BDict ?: throw BencodeException("not a torrent file")
            val info = root["info"] as? BValue.BDict ?: throw BencodeException("the torrent has no info")
            if (info["pieces"] == null && info["file tree"] != null) {
                throw BencodeException("BitTorrent v2 only torrents are not supported")
            }
            val digest = MessageDigest.getInstance("SHA-1").digest(data.copyOfRange(info.start, info.end))
            val name = info.text("name.utf-8") ?: info.text("name") ?: throw BencodeException("the torrent has no name")
            val list = info["files"] as? BValue.BList
            val files = if (list == null) {
                val length = (info["length"] as? BValue.BInt)?.value ?: throw BencodeException("the torrent has no length")
                listOf(TorrentFile(0, listOf(name), length))
            } else {
                list.items.mapIndexed { index, item ->
                    val file = item as? BValue.BDict ?: throw BencodeException("bad file entry")
                    val path = (file["path.utf-8"] ?: file["path"]) as? BValue.BList
                        ?: throw BencodeException("a file has no path")
                    val length = (file["length"] as? BValue.BInt)?.value ?: throw BencodeException("a file has no length")
                    TorrentFile(index, path.items.map { (it as BValue.BBytes).text }, length)
                }
            }
            if (files.isEmpty() || files.any { it.length < 0 }) throw BencodeException("bad file list")
            // the files are written and deleted by these names: nothing may point outside of the torrent's folder
            if ((files.flatMap { it.path } + name).any { !isSafeSegment(it) }) {
                throw BencodeException("the torrent has an unsafe file name")
            }
            return TorrentMetainfo(
                infoHash = digest.toHex(),
                name = name,
                files = files,
                isMultiFile = list != null,
                pieceLength = (info["piece length"] as? BValue.BInt)?.value ?: 0,
                isPrivate = (info["private"] as? BValue.BInt)?.value == 1L,
            )
        }

        fun isSafeSegment(segment: String) =
            segment.isNotBlank() && segment != "." && segment != ".." &&
                    segment.none { it == '/' || it == '\\' || it == ':' || it.code < 32 }

        private fun BValue.BDict.text(key: String) = (this[key] as? BValue.BBytes)?.text?.takeIf { it.isNotBlank() }
    }
}

/** MyIDM: the parts of a magnet link that the app uses; trackers stay in the link and are read by aria2 */
data class MagnetLink(val infoHash: String, val displayName: String?) {
    companion object {
        private val base32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

        fun isMagnet(link: String) = link.trim().startsWith("magnet:?", ignoreCase = true)

        fun parse(link: String): MagnetLink? {
            if (!isMagnet(link)) return null
            val params = link.trim().substringAfter('?').split('&').mapNotNull {
                val key = it.substringBefore('=', "")
                if (key.isEmpty()) null else key.lowercase() to runCatching {
                    URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
                }.getOrElse { _ -> it.substringAfter('=') }
            }
            val hash = params.filter { it.first == "xt" }.firstNotNullOfOrNull { (_, value) ->
                val id = value.takeIf { it.startsWith("urn:btih:", ignoreCase = true) }?.substring(9)
                when {
                    id == null -> null
                    Regex("[0-9a-fA-F]{40}").matches(id) -> id.lowercase()
                    Regex("[A-Za-z2-7]{32}").matches(id) -> fromBase32(id.uppercase())
                    else -> null
                }
            } ?: return null
            val name = params.firstOrNull { it.first == "dn" }?.second?.takeIf { it.isNotBlank() }
            return MagnetLink(hash, name)
        }

        private fun fromBase32(text: String): String {
            val out = ByteArray(20)
            var buffer = 0
            var bits = 0
            var index = 0
            for (c in text) {
                buffer = (buffer shl 5) or base32.indexOf(c)
                bits += 5
                if (bits >= 8) {
                    bits -= 8
                    out[index++] = (buffer shr bits).toByte()
                }
            }
            return out.toHex()
        }
    }
}

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
