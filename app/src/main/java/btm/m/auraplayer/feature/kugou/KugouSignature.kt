package btm.m.auraplayer.feature.kugou

import java.math.BigInteger

/**
 * KuGou request signing, as implemented by the official Android client.
 *
 * `signature = md5(salt + sorted("k=v") + body + salt)` where the keys are sorted lexicographically
 * and values are stringified exactly as they go on the wire (the caller does that, so a JSON object
 * and a number are both just their wire text here).
 *
 * The Lite ("概念版") client uses its own appid, clientver and salt. The youth endpoints (the daily
 * check-in and the VIP reward) are fixed to the Lite identity regardless of which client calls them,
 * which is why [youthAndroid] pins appid 3116 / clientver 11621.
 */
internal object KugouSignature {

    const val LITE_APPID = 3116
    const val LITE_CLIENTVER = "11440"
    const val YOUTH_CLIENTVER = "11621"
    const val SRC_APPID = 2919

    const val SALT_LITE = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    const val SALT_WEB = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"

    /** Salt inside the tracker `key` field: md5(hash + keySalt + appid + mid + userid). */
    const val TRACKER_KEY_SALT = "185672dd44712f60bb1736df5a377e82"

    private fun canonical(params: Map<String, String>): String =
        params.keys.sorted().joinToString("") { key -> "$key=${params[key]}" }

    fun android(params: Map<String, String>, body: String = "", salt: String = SALT_LITE): String =
        KugouCrypto.md5Hex(salt + canonical(params) + body + salt)

    fun youthAndroid(params: Map<String, String>, body: String = ""): String =
        android(params, body, SALT_LITE)

    fun web(params: Map<String, String>, body: String = ""): String =
        KugouCrypto.md5Hex(SALT_WEB + canonical(params) + body + SALT_WEB)

    /** `key` handed to the tracker together with a hash. */
    fun trackerKey(hash: String, mid: String, userId: Long, appid: Int = LITE_APPID): String =
        KugouCrypto.md5Hex("$hash$TRACKER_KEY_SALT$appid$mid$userId")

    /**
     * Device MID: the hex MD5 of the GUID read as a base-16 integer, printed in decimal.
     * KuGou's risk control correlates sessions by this value, so it must be generated once and then
     * persisted rather than recomputed per launch.
     */
    fun midFor(guid: String): String = BigInteger(KugouCrypto.md5Hex(guid), 16).toString()

    /** The `key` used by endpoints that authenticate with md5(appid + salt + clientver + data). */
    fun paramsKey(data: String, appid: Int = LITE_APPID, clientver: String = LITE_CLIENTVER): String =
        KugouCrypto.md5Hex("$appid$SALT_LITE$clientver$data")
}
