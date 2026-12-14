package btm.m.auraplayer.feature.kugou

import android.content.Context

/**
 * The device identity KuGou risk control keys every request on.
 *
 * GUID → MID is computed exactly once and then persisted forever: re-deriving it per launch (or per
 * check-in) is what makes an account look like a new device every day and is the first thing the
 * reward endpoints reject. `dfid`, `dev` and `mac` are generated alongside and kept for the same
 * reason. None of it is secret — the encrypted session holds the token; this file only holds the
 * stable fingerprint.
 */
data class KugouDevice(
    val guid: String,
    val mid: String,
    val dfid: String,
    val dev: String,
    val mac: String,
)

class KugouDeviceStore(context: Context) {
    companion object {
        const val PREFS = "aura.kugou.device"
        private const val KEY_GUID = "guid"
        private const val KEY_MID = "mid"
        private const val KEY_DFID = "dfid"
        private const val KEY_DEV = "dev"
        private const val KEY_MAC = "mac"
        private val HEX = "0123456789abcdef"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var cached: KugouDevice? = null

    fun device(): KugouDevice {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: loadOrCreate().also { cached = it }
        }
    }

    private fun loadOrCreate(): KugouDevice {
        val existing = KugouDevice(
            guid = prefs.getString(KEY_GUID, "").orEmpty(),
            mid = prefs.getString(KEY_MID, "").orEmpty(),
            dfid = prefs.getString(KEY_DFID, "").orEmpty(),
            dev = prefs.getString(KEY_DEV, "").orEmpty(),
            mac = prefs.getString(KEY_MAC, "").orEmpty(),
        )
        if (existing.guid.isNotBlank() && existing.mid.isNotBlank() && existing.dfid.isNotBlank()) return existing

        val guid = existing.guid.ifBlank { uuid4() }
        val device = KugouDevice(
            guid = guid,
            mid = existing.mid.ifBlank { KugouSignature.midFor(guid) },
            dfid = existing.dfid.ifBlank { randomHex(24) },
            dev = existing.dev.ifBlank { randomHex(32) },
            mac = existing.mac.ifBlank { randomHex(12) },
        )
        prefs.edit()
            .putString(KEY_GUID, device.guid)
            .putString(KEY_MID, device.mid)
            .putString(KEY_DFID, device.dfid)
            .putString(KEY_DEV, device.dev)
            .putString(KEY_MAC, device.mac)
            .apply()
        return device
    }

    private fun randomHex(length: Int): String {
        val random = java.security.SecureRandom()
        return buildString(length) { repeat(length) { append(HEX[random.nextInt(HEX.length)]) } }
    }

    private fun uuid4(): String {
        val random = java.security.SecureRandom()
        val bytes = ByteArray(16).also(random::nextBytes)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = KugouCrypto.bytesToHex(bytes)
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}
