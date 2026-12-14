package btm.m.auraplayer.feature.kugou

/**
 * KRC (KuGou's word-timed lyric format) decoding.
 *
 * A KRC payload is `"krc1"` followed by the file XOR-ed with a 16-byte key and then zlib-compressed.
 * The plain text is a line-timed LRC with one `<offset,duration,0>` tag per syllable, plus a
 * `[language:<base64>]` header carrying the translation. LyricParse already understands both the
 * tags and that header, so the decoded text is handed over unchanged.
 */
object KugouKrc {

    private const val HEADER = 4
    private val KEY = byteArrayOf(
        64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206.toByte(), 210.toByte(), 110, 105,
    )

    /** Decrypts the base64 payload returned by `lyrics.kugou.com/download`; null when it is not a KRC. */
    fun decodeBase64(base64: String?): String? {
        if (base64.isNullOrBlank()) return null
        val raw = KugouCrypto.base64Decode(base64) ?: return null
        return decode(raw)
    }

    fun decode(raw: ByteArray): String? {
        if (raw.size <= HEADER) return null
        if (raw[0] != 'k'.code.toByte() || raw[1] != 'r'.code.toByte() || raw[2] != 'c'.code.toByte()) return null
        val xored = ByteArray(raw.size - HEADER)
        for (i in xored.indices) {
            xored[i] = (raw[i + HEADER].toInt() xor KEY[i % KEY.size].toInt()).toByte()
        }
        return KugouCrypto.inflate(xored)?.takeIf { it.isNotBlank() }
    }

    /** The `[language:…]` header, base64 JSON, decoded; null when the file has no translation. */
    fun translation(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val line = text.lineSequence().firstOrNull { it.startsWith("[language:") } ?: return null
        val payload = line.removePrefix("[language:").substringBefore(']').trim()
        val json = KugouCrypto.base64Decode(payload)?.toString(Charsets.UTF_8) ?: return null
        return runCatching {
            val root = org.json.JSONObject(json)
            val content = root.optJSONArray("content")
            if (content == null) return@runCatching null
            buildList {
                for (i in 0 until content.length()) {
                    val item = content.optJSONObject(i) ?: continue
                    val lyric = item.optString("lyric").orEmpty()
                    if (lyric.isNotBlank()) add("[${item.optString("time")}]$lyric")
                }
            }.joinToString("\n").takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}
