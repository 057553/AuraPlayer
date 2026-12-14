package btm.m.auraplayer.feature.kugou

import android.net.Uri
import btm.m.auraplayer.data.CloudApiException
import btm.m.auraplayer.data.CloudHttpClient
import btm.m.auraplayer.data.CloudPlaylist
import btm.m.auraplayer.data.CloudVipInfo
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.playback.PlaybackStreams
import btm.m.auraplayer.playback.StreamInfo
import btm.m.auraplayer.playback.StreamQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** One page of anything KuGou paginates. */
data class KugouPage<T>(val items: List<T>, val hasMore: Boolean, val nextOffset: Int = 0)

data class KugouArtist(val id: Long, val name: String, val avatar: String = "")

data class KugouQrCode(val key: String, val url: String)

sealed interface KugouQrState {
    data object Waiting : KugouQrState
    data object Scanned : KugouQrState
    data object Expired : KugouQrState
    data class Authorized(
        val token: String,
        val userId: Long,
        val nickname: String,
        val avatar: String,
        /** Whole `kugou.com` cookie jar captured by the web login; sent along on every request. */
        val cookie: String = "",
    ) : KugouQrState
}

internal class KugouReply(val json: JSONObject, val risk: Boolean)

/**
 * KuGou Concept Edition client.
 *
 * Every call is signed the way the Lite app signs it (appid 3116 + the Lite salt) and carries the
 * persisted device identity. Playback links are only handed out to a logged-in token: anonymous
 * tracker URLs stopped working, so [resolveBlocking] fails with `LOGIN_REQUIRED` without one and the
 * UI offers the QR login instead.
 */
class KugouApi(
    private val token: () -> String,
    private val account: () -> KugouAccount?,
    private val device: () -> KugouDevice,
    private val client: OkHttpClient = CloudHttpClient.api,
) {
    companion object {
        const val GATEWAY = "https://gateway.kugou.com"
        const val LOGIN_HOST = "https://login-user.kugou.com"
        const val LOGIN_TOKEN_HOST = "https://login.user.kugou.com"
        const val LYRICS_HOST = "https://lyrics.kugou.com"
        private const val UA = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
        /** QQ open-platform client that the Concept Edition app is registered as. */
        const val QQ_LITE_APPID = "101706348"
        private const val QQ_APK_SIG_MD5 = "fe4a24d80fcf253a00676a808f62c2c6"
        private const val QQ_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131 Mobile Safari/537.36"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val FORM_TYPE = "application/x-www-form-urlencoded".toMediaType()
        private val resolved = ConcurrentHashMap<String, Pair<String, Long>>()
        private const val URL_TTL_MS = 6 * 60 * 1000L
    }

    // ---------------------------------------------------------------- transport

    private fun baseParams(): MutableMap<String, String> {
        val identity = device()
        val params = mutableMapOf(
            "dfid" to identity.dfid,
            "mid" to identity.mid,
            "uuid" to "-",
            "appid" to KugouSignature.LITE_APPID.toString(),
            "clientver" to KugouSignature.LITE_CLIENTVER,
            "clienttime" to (System.currentTimeMillis() / 1000).toString(),
        )
        val currentToken = token().trim()
        val userId = account()?.userId ?: 0L
        if (currentToken.isNotEmpty()) params["token"] = currentToken
        if (userId > 0L) params["userid"] = userId.toString()
        return params
    }

    /**
     * Web (H5) endpoints share the app's parameter contract: without `dfid`/`mid`/`uuid`/`clienttime`
     * the signature is rejected with `error_code=20010`. The official H5 client injects exactly these
     * defaults before signing, so every web-signed call goes through here.
     */
    private fun webParams(): LinkedHashMap<String, String> {
        val identity = device()
        return linkedMapOf(
            "dfid" to identity.dfid,
            "mid" to identity.mid,
            "uuid" to "-",
            "appid" to KugouSignature.LITE_APPID.toString(),
            "clientver" to KugouSignature.LITE_CLIENTVER,
            "clienttime" to (System.currentTimeMillis() / 1000).toString(),
        )
    }

    private fun Request.Builder.kugouHeaders(identity: KugouDevice, clienttime: String): Request.Builder {
        header("User-Agent", UA)
        header("dfid", identity.dfid)
        header("mid", identity.mid)
        header("clienttime", clienttime)
        account()?.cookie?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
        return this
    }

    private suspend fun request(
        path: String,
        baseUrl: String = GATEWAY,
        method: String = "GET",
        params: Map<String, String> = emptyMap(),
        body: JSONObject? = null,
        xRouter: String? = null,
        appid: Int = KugouSignature.LITE_APPID,
        clientver: String = KugouSignature.LITE_CLIENTVER,
        form: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        userAgent: String? = null,
        /** Login endpoints must not carry a stale session token: KuGou answers 20017 if they do. */
        includeIdentity: Boolean = true,
    ): KugouReply = withContext(Dispatchers.IO) {
        val identity = device()
        val merged = if (includeIdentity) baseParams() else baseParams().apply {
            remove("token")
            remove("userid")
        }
        merged["appid"] = appid.toString()
        merged["clientver"] = clientver
        merged.putAll(params)
        val bodyText = body?.toString().orEmpty()
        merged["signature"] = KugouSignature.android(merged, bodyText)
        val url = (baseUrl + path).toHttpUrl().newBuilder().apply {
            merged.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent ?: UA)
            .header("dfid", identity.dfid)
            .header("mid", identity.mid)
            .header("clienttime", merged["clienttime"].orEmpty())
        account()?.cookie?.takeIf { it.isNotBlank() }?.let { builder.header("Cookie", it) }
        headers.forEach { (name, value) -> builder.header(name, value) }
        xRouter?.let { builder.header("x-router", it) }
        if (method == "GET") {
            builder.get()
        } else {
            val media = if (form) FORM_TYPE else JSON_TYPE
            builder.method(method, bodyText.toRequestBody(media))
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val risk = !response.header("ssa-code").isNullOrBlank()
            if (!response.isSuccessful) throw CloudApiException(response.code, "HTTP ${response.code}")
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw CloudApiException(response.code, "INVALID_RESPONSE")
            }
            val status = if (json.has("status")) json.optInt("status", -1) else 1
            val errorCode = json.optInt("error_code", 0)
            if (status == 0 || errorCode != 0) {
                val code = if (errorCode != 0) errorCode else status
                val raw = json.optString(
                    "error",
                    json.optString("msg", json.optString("error_msg", "")),
                ).trim()
                // KuGou often answers with an empty message, so name the code where we can; the daily
                // flow keys its "use an app token" hint off 51002 staying visible in the text.
                val message = raw.ifBlank {
                    when (code) {
                        51002 -> "KUGOU_API_51002（令牌被奖励接口拒绝）"
                        20028 -> "KUGOU_API_20028（酷狗要求先通过滑动验证，短信/接口被风控拦截）"
                        20018 -> "KUGOU_API_20018（请求被拒，换个号码或稍后再试）"
                        else -> "KUGOU_API_$code"
                    }
                }
                throw CloudApiException(if (isSessionExpired(code, message)) 301 else code, message)
            }
            KugouReply(json, risk)
        }
    }

    private fun isSessionExpired(code: Int, message: String): Boolean {
        val lower = message.lowercase()
        if (code == 20010 || code == 20017 || code == 20018) return true
        if (lower.contains("token") && (lower.contains("expire") || lower.contains("invalid"))) return true
        return lower.contains("登录") && (lower.contains("失效") || lower.contains("过期"))
    }

    // ---------------------------------------------------------------- QR login

    /** Step 1: ask for a QR key. The QR encodes the official H5 page the KuGou app scans. */
    suspend fun qrCreate(): KugouQrCode = withContext(Dispatchers.IO) {
        val identity = device()
        val params = webParams().apply {
            put("appid", "1001")
            put("type", "1")
            put("plat", "4")
            put("qrcode_txt", "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=${KugouSignature.LITE_APPID}&")
            put("srcappid", KugouSignature.SRC_APPID.toString())
            put("signature", KugouSignature.web(this))
        }
        val url = (LOGIN_HOST + "/v2/qrcode").toHttpUrl().newBuilder().apply {
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val request = Request.Builder().url(url)
            .kugouHeaders(identity, params["clienttime"].orEmpty())
            .get().build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw CloudApiException(response.code, "HTTP ${response.code}")
            val json = runCatching { JSONObject(text) }.getOrElse { throw CloudApiException(0, "INVALID_QR_RESPONSE") }
            val data = json.optJSONObject("data")
            val key = data?.optString("qrcode").orEmpty()
                .ifBlank { data?.optString("key").orEmpty() }
                .ifBlank { json.optString("qrcode") }
            if (key.isBlank()) throw CloudApiException(json.optInt("error_code", 0), json.optString("error", "QR_KEY_MISSING"))
            KugouQrCode(key, "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=$key")
        }
    }

    /** Step 2: poll. 0 expired, 1 waiting, 2 scanned, 4 authorised (token present). */
    suspend fun qrCheck(key: String): KugouQrState = withContext(Dispatchers.IO) {
        val identity = device()
        val params = webParams().apply {
            put("plat", "4")
            put("appid", "1005")
            put("srcappid", KugouSignature.SRC_APPID.toString())
            put("qrcode", key)
            put("dev", identity.dev)
            put("signature", KugouSignature.web(this))
        }
        val url = (LOGIN_HOST + "/v2/get_userinfo_qrcode").toHttpUrl().newBuilder().apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url)
            .kugouHeaders(identity, params["clienttime"].orEmpty())
            .get().build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw CloudApiException(response.code, "HTTP ${response.code}")
            val json = runCatching { JSONObject(text) }.getOrElse { throw CloudApiException(0, "INVALID_QR_RESPONSE") }
            val data = json.optJSONObject("data")
            when (data?.optInt("status", 0) ?: json.optInt("status", 0)) {
                4 -> {
                    val token = data?.optString("token").orEmpty()
                    val userId = data?.optLong("userid", 0L) ?: 0L
                    if (token.isBlank() || userId <= 0L) throw CloudApiException(0, "QR_TOKEN_MISSING")
                    KugouQrState.Authorized(
                        token = token,
                        userId = userId,
                        nickname = data?.optString("nickname", data?.optString("username")).orEmpty(),
                        avatar = KugouJson.cover(data?.optString("pic", data?.optString("user_pic")).orEmpty()),
                    )
                }
                2 -> KugouQrState.Scanned
                0 -> KugouQrState.Expired
                else -> KugouQrState.Waiting
            }
        }
    }

    // ---------------------------------------------------------------- QQ login (app token)

    /** One pending QQ QR session. KuGou's third-party login trades the QQ ticket for an app token. */
    data class KugouQqLogin(
        val imageBase64: String,
        val cookie: String,
        val qrsig: String,
        val ptqrtoken: String,
        val ptLoginSig: String,
        val ptOpenloginData: String,
        val xloginUrl: String,
    )

    private fun qqCookieString(jar: Map<String, String>): String =
        jar.entries.joinToString("; ") { (key, value) -> "$key=$value" }

    private fun qqMerge(into: MutableMap<String, String>, from: Map<String, String>) {
        from.forEach { (key, value) -> into[key] = value }
    }

    private fun qqHeaders(response: okhttp3.Response): Map<String, String> {
        val jar = LinkedHashMap<String, String>()
        response.headers("Set-Cookie").forEach { header ->
            val pair = header.substringBefore(';')
            val name = pair.substringBefore('=', "").trim()
            val value = pair.substringAfter('=', "").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) jar[name] = value
        }
        return jar
    }

    private fun qqRequest(url: String, cookie: String?, referer: String?, follow: Boolean = true): Triple<ByteArray, Map<String, String>, String> {
        val http = if (follow) client else client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val builder = Request.Builder().url(url).header("User-Agent", QQ_UA)
        cookie?.takeIf { it.isNotBlank() }?.let { builder.header("Cookie", it) }
        referer?.let { builder.header("Referer", it) }
        http.newCall(builder.get().build()).execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            return Triple(bytes, qqHeaders(response), response.header("Location").orEmpty())
        }
    }

    /** QQ's login pages embed the next hop with `\xNN` escapes. */
    private fun unescapeJsHex(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 3 < value.length && value[i + 1] == 'x') {
                val code = value.substring(i + 2, i + 4).toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    i += 4
                    continue
                }
            }
            out.append(value[i])
            i++
        }
        return out.toString()
    }

    private fun hash33(text: String): String {
        var value = 0L
        for (char in text) value = (value + ((value shl 5) + char.code)) and 0xFFFFFFFFL
        return (value and 0x7FFFFFFF).toString()
    }

    suspend fun qqQrCreate(): KugouQqLogin = withContext(Dispatchers.IO) {
        val seconds = System.currentTimeMillis() / 1000
        val sign = KugouCrypto.md5Hex("${QQ_APK_SIG_MD5}_$seconds")
        val authorize = "https://openmobile.qq.com/oauth2.0/m_authorize".toHttpUrl().newBuilder()
            .addQueryParameter("cancel_display", "1")
            .addQueryParameter("sdkp", "a")
            .addQueryParameter("display", "mobile")
            .addQueryParameter("format", "json")
            .addQueryParameter("sign", sign)
            .addQueryParameter("sdkv", "3.5.11.lite")
            .addQueryParameter("response_type", "token")
            .addQueryParameter("status_os", "11")
            .addQueryParameter("client_id", QQ_LITE_APPID)
            .addQueryParameter("switch", "1")
            .addQueryParameter("status_version", "30")
            .addQueryParameter("show_download_ui", "true")
            .addQueryParameter("pf", "openmobile_android")
            .addQueryParameter("scope", "all")
            .addQueryParameter("compat_v", "1")
            .addQueryParameter("status_machine", "MEIZU+18+Pro")
            .addQueryParameter("style", "qr")
            .addQueryParameter("time", seconds.toString())
            .addQueryParameter("redirect_uri", "auth://tauth.qq.com/")
            .build()
        val (page, _, _) = qqRequest(authorize.toString(), null, "https://xui.ptlogin2.qq.com/")
        val html = String(page, Charsets.UTF_8)
        val src = Regex("src = \"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)
            ?: throw CloudApiException(0, "QQ_AUTHORIZE_FAILED")
        val xlogin = unescapeJsHex(src)
        val jar = LinkedHashMap<String, String>()
        val (_, stepCookies, _) = qqRequest(xlogin, null, "https://xui.ptlogin2.qq.com/")
        qqMerge(jar, stepCookies)
        val ptLoginSig = jar["pt_login_sig"].orEmpty()
        val ptOpenloginData = Uri.encode(xlogin.substringAfter('?', ""))
        val imageUrl = "https://xui.ptlogin2.qq.com/ssl/ptqrshow".toHttpUrl().newBuilder()
            .addQueryParameter("s", "8")
            .addQueryParameter("e", "0")
            .addQueryParameter("appid", "716027609")
            .addQueryParameter("type", "0")
            .addQueryParameter("t", Math.random().toString())
            .addQueryParameter("daid", "381")
            .addQueryParameter("pt_3rd_aid", QQ_LITE_APPID)
            .build()
        val (image, imageCookies, _) = qqRequest(imageUrl.toString(), qqCookieString(jar), xlogin)
        qqMerge(jar, imageCookies)
        val qrsig = jar["qrsig"].orEmpty()
        if (qrsig.isBlank()) throw CloudApiException(0, "QQ_QRSIG_MISSING")
        KugouQqLogin(
            imageBase64 = Base64.getEncoder().encodeToString(image),
            cookie = qqCookieString(jar),
            qrsig = qrsig,
            ptqrtoken = hash33(qrsig),
            ptLoginSig = ptLoginSig,
            ptOpenloginData = ptOpenloginData,
            xloginUrl = xlogin,
        )
    }

    suspend fun qqQrCheck(login: KugouQqLogin): KugouQrState = withContext(Dispatchers.IO) {
        val pollUrl = "https://xui.ptlogin2.qq.com/ssl/ptqrlogin".toHttpUrl().newBuilder()
            .addQueryParameter("u1", "http://connect.qq.com")
            .addQueryParameter("from_ui", "1")
            .addQueryParameter("type", "1")
            .addQueryParameter("ptlang", "2052")
            .addQueryParameter("ptqrtoken", login.ptqrtoken)
            .addQueryParameter("daid", "381")
            .addQueryParameter("aid", "716027609")
            .addQueryParameter("pt_3rd_aid", QQ_LITE_APPID)
            .addQueryParameter("pt_openlogin_data", login.ptOpenloginData)
            .addQueryParameter("device", "2")
            .addQueryParameter("ptopt", "1")
            .addQueryParameter("pt_uistyle", "35")
            .addQueryParameter("jsver", "v1.36.0")
            .addQueryParameter("login_sig", login.ptLoginSig)
            .addQueryParameter("r", Math.random().toString())
            .build()
        var cookie = login.cookie
        if (!cookie.contains("qrsig=")) cookie = "$cookie; qrsig=${login.qrsig}"
        val (bytes, pollCookies, _) = qqRequest(pollUrl.toString(), cookie, login.xloginUrl)
        qqMerge(LinkedHashMap<String, String>().also { map ->
            cookie.split(';').forEach { part ->
                val name = part.substringBefore('=', "").trim()
                val value = part.substringAfter('=', "").trim()
                if (name.isNotEmpty() && value.isNotEmpty()) map[name] = value
            }
        }, pollCookies)
        cookie = cookieCookieString(cookie, pollCookies)
        val pollText = String(bytes, Charsets.UTF_8)
        val parts = Regex("ptuiCB\\((.+)\\)").find(pollText)?.groupValues?.getOrNull(1)
            ?.let { inner -> Regex("'([^']*)'").findAll(inner).map { it.groupValues[1] }.toList() }
            ?: throw CloudApiException(0, "QQ_POLL_UNREADABLE")
        when (parts.getOrNull(0)) {
            "0" -> Unit
            "1" -> return@withContext KugouQrState.Scanned
            "65", "67" -> return@withContext KugouQrState.Expired
            else -> return@withContext KugouQrState.Waiting
        }
        var landing = parts.getOrNull(2).orEmpty()
        var openid = Regex("openid=([^&#]+)").find(landing)?.groupValues?.getOrNull(1).orEmpty()
        var accessToken = Regex("access_token=([^&#]+)").find(landing)?.groupValues?.getOrNull(1).orEmpty()
        var next = if (landing.startsWith("http")) landing else "https://u.y.qq.com/$landing"
        var hops = 0
        while ((openid.isBlank() || accessToken.isBlank()) && hops < 10) {
            val (hopBytes, hopCookies, location) = runCatching {
                qqRequest(next, cookie, login.xloginUrl, follow = false)
            }.getOrElse { break }
            cookie = cookieCookieString(cookie, hopCookies)
            val text = String(hopBytes, Charsets.UTF_8)
            Regex("openid=([^&#]+)").find(next)?.groupValues?.getOrNull(1)?.let { openid = it }
            Regex("access_token=([^&#]+)").find(next)?.groupValues?.getOrNull(1)?.let { accessToken = it }
            if (openid.isNotBlank() && accessToken.isNotBlank()) break
            Regex("openid[\"']?[:=][\"']?([^&\"'\\s]+)").find(text)?.groupValues?.getOrNull(1)?.let { openid = it }
            Regex("access_token[\"']?[:=][\"']?([^&\"'\\s]+)").find(text)?.groupValues?.getOrNull(1)?.let { accessToken = it }
            if (openid.isNotBlank() && accessToken.isNotBlank()) break
            if (location.isBlank()) break
            // The final hop of QQ's chain is the custom scheme `auth://tauth.qq.com/#openid=..&access_token=..`,
            // so the ticket has to be read out of Location itself, before we try to fetch it.
            Regex("openid=([^&#]+)").find(location)?.groupValues?.getOrNull(1)?.let { openid = it }
            Regex("access_token=([^&#]+)").find(location)?.groupValues?.getOrNull(1)?.let { accessToken = it }
            if (openid.isNotBlank() && accessToken.isNotBlank()) break
            next = runCatching { java.net.URI(next).resolve(location).toString() }
                .getOrElse { if (location.startsWith("http")) location else next }
            hops++
        }
        if (openid.isBlank() || accessToken.isBlank()) {
            val host = runCatching { java.net.URI(landing).host.orEmpty() }.getOrDefault("")
            throw CloudApiException(0, "QQ_TICKET_MISSING($host, hops=$hops)")
        }
        val now = System.currentTimeMillis()
        val tempKey = buildString(16) {
            val random = java.security.SecureRandom()
            repeat(16) { append("0123456789abcdef"[random.nextInt(16)]) }
        }
        val key = KugouCrypto.md5Hex(tempKey).take(32)
        val iv = key.takeLast(16)
        val encryptedToken = KugouCrypto.aesCbcEncryptHex(
            JSONObject().put("access_token", accessToken).toString(),
            key,
            iv,
        )
        val identity = device()
        val t2 = KugouCrypto.aesCbcEncryptHex(
            listOf(identity.guid, "0f607264fc6318a92b9e13c65db7cd3c", identity.mac, identity.dev, now).joinToString("|"),
            KugouCrypto.LOGIN_T2_KEY,
            KugouCrypto.LOGIN_T2_IV,
        )
        val t1 = KugouCrypto.aesCbcEncryptHex("|$now", KugouCrypto.LOGIN_T1_KEY, KugouCrypto.LOGIN_T1_IV)
        val loginBody = JSONObject()
            .put("dev", identity.dev)
            .put("force_login", 1)
            .put("partnerid", 1)
            .put("clienttime_ms", now)
            .put("t1", t1)
            .put("t2", t2)
            .put("t3", KugouCrypto.LOGIN_T3)
            .put("third_appid", QQ_LITE_APPID)
            .put("openid", openid)
            .put("params", encryptedToken)
            .put(
                "pk",
                KugouCrypto.rsaRawEncryptHex(
                    KugouCrypto.LITE_RSA_PUBLIC_KEY,
                    JSONObject().put("clienttime_ms", now).put("key", tempKey).toString(),
                ).uppercase(),
            )
        val reply = request(
            path = "/v6/login_by_openplat",
            method = "POST",
            body = loginBody,
            headers = mapOf("x-router" to "login.user.kugou.com"),
            includeIdentity = false,
        )
        val data = reply.json.optJSONObject("data") ?: throw CloudApiException(0, "QQ_LOGIN_NO_DATA")
        var token = data.optString("token").orEmpty()
        var userId = data.optLong("userid", 0L)
        data.optString("secu_params").takeIf { it.isNotBlank() }?.let { secured ->
            KugouCrypto.aesCbcDecryptHexToObject(secured, key, iv)?.let { decoded ->
                if (token.isBlank()) token = decoded.optString("token").orEmpty()
                if (userId <= 0L) userId = decoded.optLong("userid", 0L)
            }
        }
        if (token.isBlank() || userId <= 0L) throw CloudApiException(0, "QQ_LOGIN_INCOMPLETE")
        KugouQrState.Authorized(
            token = token,
            userId = userId,
            nickname = KugouJson.name(data, "nickname", "username"),
            avatar = KugouJson.cover(KugouJson.str(data, "pic")),
            cookie = cookie,
        )
    }

    private fun cookieCookieString(base: String, extra: Map<String, String>): String {
        val merged = LinkedHashMap<String, String>()
        base.split(';').forEach { part ->
            val name = part.substringBefore('=', "").trim()
            val value = part.substringAfter('=', "").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) merged[name] = value
        }
        qqMerge(merged, extra)
        return qqCookieString(merged)
    }

    // ---------------------------------------------------------------- app login (SMS)

    /**
     * Step 1 of the app-owned login: ask KuGou to text a code to [mobile].
     *
     * This is the client's own endpoint (`/v7/send_mobile_code`), not a web form, so the session it
     * leads to is the same one the Concept Edition app holds — which is what the reward endpoints
     * (`youth/...`) actually accept. A token minted by the website is rejected by them with 51002.
     */
    suspend fun sendLoginCode(mobile: String): Unit = withContext(Dispatchers.IO) {
        request(
            path = "/v7/send_mobile_code",
            baseUrl = "http://login.user.kugou.com",
            method = "POST",
            body = JSONObject().put("businessid", 5).put("mobile", mobile).put("plat", 3),
            includeIdentity = false,
        )
        Unit
    }

    /**
     * Step 2: exchange the SMS code for an app token.
     *
     * The envelope is the client's: `params` is the AES blob holding `{mobile, code}`, `pk` is that
     * blob's key raw-RSA'd, `t1`/`t2` are the device attestation, and `key` is the endpoint's
     * params signature. The answer carries the token either in clear or inside `secu_params`,
     * encrypted under the same one-time key.
     */
    suspend fun loginByCode(mobile: String, code: String): KugouAccount = withContext(Dispatchers.IO) {
        val identity = device()
        val now = System.currentTimeMillis()
        val tempKey = buildString(16) {
            val random = java.security.SecureRandom()
            repeat(16) { append("0123456789abcdef"[random.nextInt(16)]) }
        }
        val key = KugouCrypto.md5Hex(tempKey).take(32)
        val iv = key.takeLast(16)
        val paramsHex = KugouCrypto.aesCbcEncryptHex(
            JSONObject().put("mobile", mobile).put("code", code).toString(),
            key,
            iv,
        )
        val t1 = KugouCrypto.aesCbcEncryptHex("|$now", KugouCrypto.LOGIN_T1_KEY, KugouCrypto.LOGIN_T1_IV)
        val t2 = KugouCrypto.aesCbcEncryptHex(
            listOf(identity.guid, "0f607264fc6318a92b9e13c65db7cd3c", identity.mac, identity.dev, now).joinToString("|"),
            KugouCrypto.LOGIN_T2_KEY,
            KugouCrypto.LOGIN_T2_IV,
        )
        val pk = KugouCrypto.rsaRawEncryptHex(
            KugouCrypto.LITE_RSA_PUBLIC_KEY,
            JSONObject().put("clienttime_ms", now).put("key", tempKey).toString(),
        ).uppercase()
        val masked = if (mobile.length >= 11) mobile.take(2) + "*****" + mobile.substring(10, 11) else mobile
        val body = JSONObject()
            .put("plat", 1)
            .put("support_multi", 1)
            .put("t1", t1)
            .put("t2", t2)
            .put("clienttime_ms", now)
            .put("mobile", masked)
            .put("key", KugouSignature.paramsKey(now.toString(), KugouSignature.LITE_APPID, KugouSignature.LITE_CLIENTVER))
            .put("pk", pk)
            .put("params", paramsHex)
            .put("dfid", identity.dfid)
            .put("dev", identity.dev)
            .put("gitversion", "5f0b7c4")
        val reply = request(
            path = "/v7/login_by_verifycode",
            baseUrl = "https://loginserviceretry.kugou.com",
            method = "POST",
            body = body,
            headers = mapOf("support-calm" to "1"),
            userAgent = "Android16-1070-11440-130-0-LOGIN-wifi",
            includeIdentity = false,
        )
        val data = reply.json.optJSONObject("data") ?: throw CloudApiException(0, "LOGIN_NO_DATA")
        var token = data.optString("token").orEmpty()
        var userId = data.optLong("userid", 0L)
        var vipType = data.optInt("vip_type", 0)
        var vipToken = data.optString("vip_token").orEmpty()
        data.optString("secu_params").takeIf { it.isNotBlank() }?.let { secured ->
            KugouCrypto.aesCbcDecryptHexToObject(secured, key, iv)?.let { decoded ->
                if (token.isBlank()) token = decoded.optString("token").orEmpty()
                if (userId <= 0L) userId = decoded.optLong("userid", 0L)
                if (vipType <= 0) vipType = decoded.optInt("vip_type", 0)
                if (vipToken.isBlank()) vipToken = decoded.optString("vip_token").orEmpty()
            }
        }
        if (token.isBlank() || userId <= 0L) throw CloudApiException(0, "LOGIN_INCOMPLETE")
        KugouAccount(
            userId = userId,
            nickname = "酷狗 $userId",
            token = token,
            vipType = vipType,
            vipToken = vipToken,
        )
    }


    /**
     * Trades a QQ `openid`/`access_token` pair for a KuGou app session.
     *
     * Used by the WebView login: QQ's own page produces the pair (and the redirect to
     * `auth://tauth.qq.com/#access_token=…&openid=…`), so we never have to reproduce its polling.
     */
    suspend fun loginByQqTicket(openid: String, accessToken: String, cookie: String = ""): KugouAccount =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val tempKey = buildString(16) {
                val random = java.security.SecureRandom()
                repeat(16) { append("0123456789abcdef"[random.nextInt(16)]) }
            }
            val key = KugouCrypto.md5Hex(tempKey).take(32)
            val iv = key.takeLast(16)
            val sealedToken = KugouCrypto.aesCbcEncryptHex(
                JSONObject().put("access_token", accessToken).toString(),
                key,
                iv,
            )
            val identity = device()
            val t2 = KugouCrypto.aesCbcEncryptHex(
                listOf(identity.guid, "0f607264fc6318a92b9e13c65db7cd3c", identity.mac, identity.dev, now).joinToString("|"),
                KugouCrypto.LOGIN_T2_KEY,
                KugouCrypto.LOGIN_T2_IV,
            )
            val t1 = KugouCrypto.aesCbcEncryptHex("|$now", KugouCrypto.LOGIN_T1_KEY, KugouCrypto.LOGIN_T1_IV)
            val body = JSONObject()
                .put("dev", identity.dev)
                .put("force_login", 1)
                .put("partnerid", 1)
                .put("clienttime_ms", now)
                .put("t1", t1)
                .put("t2", t2)
                .put("t3", KugouCrypto.LOGIN_T3)
                .put("third_appid", QQ_LITE_APPID)
                .put("openid", openid)
                .put("params", sealedToken)
                .put(
                    "pk",
                    KugouCrypto.rsaRawEncryptHex(
                        KugouCrypto.LITE_RSA_PUBLIC_KEY,
                        JSONObject().put("clienttime_ms", now).put("key", tempKey).toString(),
                    ).uppercase(),
                )
            val reply = request(
                path = "/v6/login_by_openplat",
                method = "POST",
                body = body,
                headers = buildMap {
                    put("x-router", "login.user.kugou.com")
                    if (cookie.isNotBlank()) put("Cookie", cookie)
                },
                includeIdentity = false,
            )
            val data = reply.json.optJSONObject("data") ?: throw CloudApiException(0, "QQ_LOGIN_NO_DATA")
            var token = data.optString("token").orEmpty()
            var userId = data.optLong("userid", 0L)
            var vipType = data.optInt("vip_type", 0)
            var vipToken = data.optString("vip_token").orEmpty()
            data.optString("secu_params").takeIf { it.isNotBlank() }?.let { secured ->
                KugouCrypto.aesCbcDecryptHexToObject(secured, key, iv)?.let { decoded ->
                    if (token.isBlank()) token = decoded.optString("token").orEmpty()
                    if (userId <= 0L) userId = decoded.optLong("userid", 0L)
                    if (vipType <= 0) vipType = decoded.optInt("vip_type", 0)
                    if (vipToken.isBlank()) vipToken = decoded.optString("vip_token").orEmpty()
                }
            }
            if (token.isBlank() || userId <= 0L) throw CloudApiException(0, "QQ_LOGIN_INCOMPLETE")
            KugouAccount(
                userId = userId,
                nickname = KugouJson.name(data, "nickname", "username").ifBlank { "酷狗 $userId" },
                avatar = KugouJson.cover(KugouJson.str(data, "pic")),
                token = token,
                vipType = vipType,
                vipToken = vipToken,
            )
        }

    // ---------------------------------------------------------------- account

    /** Signed-in profile plus the VIP state the tracker cares about. */
    suspend fun accountInfo(): KugouAccount {
        val token = token()
        if (token.isBlank()) throw CloudApiException(301, "LOGIN_REQUIRED")
        val userId = account()?.userId ?: 0L
        val seconds = System.currentTimeMillis() / 1000
        val p = KugouCrypto.rsaRawEncryptHex(
            KugouCrypto.LITE_RSA_PUBLIC_KEY,
            JSONObject().put("clienttime", seconds).put("token", token).toString(),
        ).uppercase()
        val body = JSONObject()
            .put("visit_time", seconds)
            .put("usertype", 1)
            .put("p", p)
            .put("userid", userId)
        return runCatching {
            val reply = request(
                path = "/v3/get_my_info",
                method = "POST",
                params = mapOf("plat" to "1"),
                body = body,
                xRouter = "usercenter.kugou.com",
            )
            parseAccount(reply.json, token, userId)
        }.getOrElse { error ->
            if (error is CloudApiException && error.status == 301) throw error
            val fallback = request(
                path = "/v1/get_my_userinfo",
                baseUrl = "https://relation.user.kugou.com",
                method = "POST",
                body = JSONObject()
                    .put("p", p)
                    .put("appid", KugouSignature.LITE_APPID)
                    .put("mid", device().mid)
                    .put("clientver", KugouSignature.LITE_CLIENTVER)
                    .put("source", 0)
                    .put("clienttime", seconds * 1000)
                    .put("uuid", "-")
                    .put("userid", userId)
                    .put("key", KugouSignature.paramsKey((seconds * 1000).toString())),
            )
            parseAccount(fallback.json, token, userId)
        }
    }

    private fun parseAccount(json: JSONObject, token: String, fallbackUserId: Long): KugouAccount {
        val data = json.optJSONObject("data") ?: json
        val profile = data.optJSONObject("user_info")
            ?: data.optJSONObject("userinfo")
            ?: data.optJSONObject("info")
            ?: data
        val userId = profile.optLong("userid", 0L).takeIf { it > 0L }
            ?: data.optLong("userid", 0L).takeIf { it > 0L }
            ?: fallbackUserId
        val nickname = KugouJson.name(profile, "nickname", "username", "user_name", "nick_name")
        val avatar = KugouJson.cover(KugouJson.str(profile, "pic", "user_pic", "avatar", "img"))
        val vipType = KugouJson.long(profile, "vip_type", "viptype", "vipType").toInt()
        val vipToken = KugouJson.str(profile, "vip_token", "viptoken", "vipToken")
        val expire = KugouJson.long(profile, "vip_end_time", "vip_expire", "vipendtime")
            .let { if (it in 1..9_999_999_999L) it * 1000L else it }
        return KugouAccount(userId, nickname.ifBlank { "酷狗 $userId" }, avatar, token, vipType, vipToken, expire)
    }

    fun vipInfo(account: KugouAccount): CloudVipInfo {
        if (!account.vipActive) return CloudVipInfo()
        val tier = when {
            account.vipType >= 6 -> "SVIP"
            account.vipType >= 2 -> "VIP"
            else -> "概念版 VIP"
        }
        return CloudVipInfo(label = tier, level = account.vipType, tier = tier, active = true)
    }

    /**
     * Extends the session with `POST /v5/login_by_token`.
     *
     * Run at most once every 24 h. The answer carries a fresh token (and often a fresh `vip_token`)
     * encrypted under a one-time AES key whose key half is itself RSA'd into `pk`. A rejection
     * returns null and leaves the stored token untouched; only an explicit logout clears it.
     */
    suspend fun refreshSession(): KugouAccount? = withContext(Dispatchers.IO) {
        val current = account() ?: return@withContext null
        val token = token()
        if (token.isBlank()) return@withContext null
        val identity = device()
        val now = System.currentTimeMillis()
        val seconds = now / 1000
        val p3 = KugouCrypto.aesCbcEncryptHex(
            JSONObject().put("clienttime", seconds).put("token", token).toString(),
            KugouCrypto.LOGIN_TOKEN_KEY,
            KugouCrypto.LOGIN_TOKEN_IV,
        )
        val sessionKey = (0 until 16).map { "0123456789abcdef"[java.util.concurrent.ThreadLocalRandom.current().nextInt(16)] }.joinToString("")
        val md5Key = KugouCrypto.md5Hex(sessionKey)
        val aesKey = md5Key.take(32)
        val aesIv = md5Key.takeLast(16)
        val paramsCipher = KugouCrypto.aesCbcEncryptHex("{}", aesKey, aesIv)
        val pk = KugouCrypto.rsaRawEncryptHex(
            KugouCrypto.LITE_RSA_PUBLIC_KEY,
            JSONObject().put("clienttime_ms", now).put("key", sessionKey).toString(),
        )
        val t2 = KugouCrypto.aesCbcEncryptHex(
            listOf(identity.guid, "0f607264fc6318a92b9e13c65db7cd3c", identity.mac, identity.dev, now).joinToString("|"),
            KugouCrypto.LOGIN_T2_KEY,
            KugouCrypto.LOGIN_T2_IV,
        )
        val t1 = KugouCrypto.aesCbcEncryptHex("|$now", KugouCrypto.LOGIN_T1_KEY, KugouCrypto.LOGIN_T1_IV)
        val body = JSONObject()
            .put("dfid", identity.dfid)
            .put("p3", p3)
            .put("plat", 1)
            .put("t1", t1)
            .put("t2", t2)
            .put("t3", KugouCrypto.LOGIN_T3)
            .put("pk", pk)
            .put("params", paramsCipher)
            .put("userid", current.userId)
            .put("clienttime_ms", now)
            .put("dev", identity.dev)
        val reply = request(path = "/v5/login_by_token", baseUrl = LOGIN_TOKEN_HOST, method = "POST", body = body)
        val data = reply.json.optJSONObject("data") ?: return@withContext null
        var newToken = data.optString("token").orEmpty()
        val secu = data.optString("secu_params").orEmpty()
        if (secu.isNotBlank()) {
            KugouCrypto.aesCbcDecryptHexToObject(secu, aesKey, aesIv)?.let { decoded ->
                if (newToken.isBlank()) newToken = decoded.optString("token").orEmpty()
            }
        }
        if (newToken.isBlank()) return@withContext null
        current.copy(
            token = newToken,
            vipType = data.optInt("vip_type", current.vipType),
            vipToken = data.optString("vip_token").ifBlank { current.vipToken },
        )
    }

    // ---------------------------------------------------------------- browse

    suspend fun userPlaylists(page: Int = 1, pageSize: Int = 30): KugouPage<CloudPlaylist> {
        val userId = account()?.userId ?: 0L
        if (userId <= 0L) throw CloudApiException(301, "LOGIN_REQUIRED")
        val body = JSONObject()
            .put("userid", userId)
            .put("token", token())
            .put("total_ver", 979)
            .put("type", 2)
            .put("page", page)
            .put("pagesize", pageSize)
        val reply = request(
            path = "/v7/get_all_list",
            method = "POST",
            params = mapOf("plat" to "1", "userid" to userId.toString(), "token" to token()),
            body = body,
            xRouter = "cloudlist.service.kugou.com",
        )
        val data = reply.json.optJSONObject("data")
        val array = KugouJson.array(reply.json, "info", "lists", "list")
            ?: data?.optJSONArray("info")
            ?: data?.optJSONArray("lists")
        val items = parseKugouPlaylists(array)
        val total = data?.optInt("total", 0) ?: 0
        return KugouPage(items, total > page * pageSize || items.size >= pageSize, page * pageSize)
    }

    suspend fun playlistSongs(remoteId: String, page: Int = 1, pageSize: Int = 30): KugouPage<Song> {
        if (remoteId.isBlank()) return KugouPage(emptyList(), false)
        val reply = request(
            path = "/pubsongs/v2/get_other_list_file_nofilt",
            params = mapOf(
                "area_code" to "1",
                "begin_idx" to ((page - 1) * pageSize).toString(),
                "plat" to "1",
                "type" to "1",
                "mode" to "1",
                "personal_switch" to "1",
                "extend_fields" to "abtags,hot_cmt,popularization",
                "pagesize" to pageSize.toString(),
                "global_collection_id" to remoteId,
            ),
        )
        val data = reply.json.optJSONObject("data")
        val array = KugouJson.array(reply.json, "songs", "info", "lists")
            ?: data?.optJSONArray("songs")
            ?: data?.optJSONArray("info")
        val songs = parseKugouSongs(array)
        val total = data?.optInt("count", 0)?.takeIf { it > 0 } ?: data?.optInt("total", 0) ?: 0
        return KugouPage(songs, songs.size >= pageSize || total > page * pageSize, page * pageSize)
    }

    suspend fun albumSongs(albumId: Long, page: Int = 1, pageSize: Int = 30): KugouPage<Song> {
        val reply = request(
            path = "/v1/album_audio/lite",
            method = "POST",
            body = JSONObject().put("album_id", albumId).put("page", page).put("pagesize", pageSize),
            xRouter = "openapi.kugou.com",
        )
        val array = reply.json.optJSONArray("data")
            ?: reply.json.optJSONObject("data")?.optJSONArray("songs")
            ?: reply.json.optJSONObject("data")?.optJSONArray("info")
        val songs = parseKugouSongs(array)
        val total = reply.json.optJSONObject("data")?.optInt("total", 0) ?: 0
        return KugouPage(songs, songs.size >= pageSize || total > page * pageSize, page * pageSize)
    }

    suspend fun artistSongs(authorId: Long, page: Int = 1, pageSize: Int = 30): KugouPage<Song> {
        val seconds = System.currentTimeMillis() / 1000
        val body = JSONObject()
            .put("appid", KugouSignature.LITE_APPID)
            .put("clientver", KugouSignature.LITE_CLIENTVER)
            .put("mid", device().mid)
            .put("clienttime", seconds)
            .put("key", KugouSignature.paramsKey(seconds.toString()))
            .put("author_id", authorId)
            .put("pagesize", pageSize)
            .put("page", page)
            .put("sort", 1)
            .put("area_code", "all")
        val reply = request(
            path = "/kmr/v1/audio_group/author",
            baseUrl = "https://openapi.kugou.com",
            method = "POST",
            body = body,
            xRouter = "openapi.kugou.com",
        )
        val array = reply.json.optJSONArray("data")
            ?: reply.json.optJSONObject("data")?.optJSONArray("audios")
            ?: reply.json.optJSONObject("data")?.optJSONArray("songs")
        val songs = parseKugouSongs(array)
        return KugouPage(songs, songs.size >= pageSize, page * pageSize)
    }

    suspend fun searchSongs(keyword: String, page: Int = 1, pageSize: Int = 30): KugouPage<Song> {
        val reply = request(
            path = "/v2/search/song",
            params = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "AndroidFilter",
                "iscorrection" to "1",
                "privilegefilter" to "0",
                "area_code" to "1",
                "dopicfull" to "1",
                "clientver" to "201",
            ),
            xRouter = "complexsearch.kugou.com",
        )
        val data = reply.json.optJSONObject("data")
        val array = data?.optJSONArray("lists") ?: data?.optJSONArray("info") ?: KugouJson.array(reply.json, "lists", "info")
        val songs = parseKugouSongs(array)
        val total = data?.optInt("total", 0) ?: 0
        return KugouPage(songs, songs.size >= pageSize || total > page * pageSize, page * pageSize)
    }

    suspend fun searchAlbums(keyword: String, page: Int = 1, pageSize: Int = 20): KugouPage<CloudPlaylist> {
        val reply = request(
            path = "/v1/search/album",
            params = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "AndroidFilter",
                "iscorrection" to "1",
                "category" to "1",
                "sorttype" to "0",
                "searchsong" to "0",
                "clientver" to "201",
            ),
            xRouter = "complexsearch.kugou.com",
        )
        val data = reply.json.optJSONObject("data")
        val albums = parseKugouPlaylists(data?.optJSONArray("lists") ?: data?.optJSONArray("info"))
        return KugouPage(albums, albums.size >= pageSize, page * pageSize)
    }

    suspend fun searchArtists(keyword: String, page: Int = 1, pageSize: Int = 20): KugouPage<KugouArtist> {
        val reply = request(
            path = "/v1/search/author",
            params = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "AndroidFilter",
                "iscorrection" to "1",
                "clientver" to "201",
            ),
            xRouter = "complexsearch.kugou.com",
        )
        val data = reply.json.optJSONObject("data")
        val array = data?.optJSONArray("lists") ?: data?.optJSONArray("info")
        val artists = buildList {
            if (array != null) for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = KugouJson.long(item, "author_id", "authorid", "id", "singerid")
                val name = KugouJson.str(item, "author_name", "singername", "name", "nickname")
                if (id <= 0L || name.isBlank()) continue
                add(KugouArtist(id, name, KugouJson.cover(KugouJson.str(item, "avatar", "img", "pic", "singer_img"))))
            }
        }
        return KugouPage(artists, artists.size >= pageSize, page * pageSize)
    }

    suspend fun dailyRecommendations(): List<Song> {
        val reply = request(
            path = "/everyday_song_recommend",
            method = "POST",
            params = mapOf("platform" to "ios"),
            xRouter = "everydayrec.service.kugou.com",
        )
        val data = reply.json.optJSONObject("data")
        val array = data?.optJSONArray("song_list")
            ?: data?.optJSONArray("songs")
            ?: data?.optJSONArray("info")
            ?: KugouJson.array(reply.json, "songs", "info", "lists")
        return parseKugouSongs(array)
    }

    suspend fun recommendedPlaylists(page: Int = 1, pageSize: Int = 20): List<CloudPlaylist> {
        val seconds = (System.currentTimeMillis() / 1000).toString()
        val body = JSONObject()
            .put("appid", KugouSignature.LITE_APPID)
            .put("mid", device().mid)
            .put("clientver", KugouSignature.LITE_CLIENTVER)
            .put("platform", "android")
            .put("clienttime", seconds)
            .put("userid", account()?.userId ?: 0L)
            .put("module_id", 1)
            .put("page", page)
            .put("pagesize", pageSize)
            .put("key", KugouSignature.paramsKey(seconds))
            .put(
                "special_recommend",
                JSONObject()
                    .put("withtag", 1).put("withsong", 1).put("sort", 1).put("ugc", 1)
                    .put("is_selected", 0).put("withrecommend", 1).put("area_code", 1).put("categoryid", 0),
            )
            .put("req_multi", 1).put("retrun_min", 5).put("return_special_falg", 1)
        val reply = request(
            path = "/v2/special_recommend",
            method = "POST",
            body = body,
            xRouter = "specialrec.service.kugou.com",
        )
        val data = reply.json.optJSONObject("data")
        val array = data?.optJSONArray("special_list")
            ?: data?.optJSONArray("lists")
            ?: data?.optJSONArray("info")
            ?: data?.optJSONArray("recommend")
        return parseKugouPlaylists(array)
    }

    suspend fun rankList(): List<CloudPlaylist> {
        val reply = request(path = "/ocean/v6/rank/list", params = mapOf("plat" to "2", "withsong" to "1", "parentid" to "0"))
        val data = reply.json.optJSONObject("data")
        val array = data?.optJSONArray("list") ?: data?.optJSONArray("info") ?: data?.optJSONArray("rank_list")
        return parseKugouPlaylists(array)
    }

    // ---------------------------------------------------------------- playback

    /**
     * Resolves one song to a CDN URL through the tracker gateway.
     *
     * Called from Media3's data-source thread, hence blocking. The request asks for the whole tier
     * ladder at once and the tracker answers only with what the account's VIP state allows, so a
     * non-VIP day degrades to the free tiers instead of failing.
     */
    fun resolveBlocking(hash: String, level: String, albumAudioId: Long): String {
        if (hash.isBlank()) throw java.io.IOException("INVALID_SONG")
        val active = account()
        val currentToken = token()
        if (currentToken.isBlank() || active == null) throw CloudApiException(301, "LOGIN_REQUIRED")
        val cacheKey = "${active.userId}:$hash:$albumAudioId:$level"
        resolved[cacheKey]?.let { (url, at) ->
            if (System.currentTimeMillis() - at < URL_TTL_MS) return url
        }
        return runBlocking { resolveRemote(hash, level, albumAudioId, active, currentToken) }
            .also { url -> resolved[cacheKey] = url to System.currentTimeMillis() }
    }

    private suspend fun resolveRemote(
        hash: String,
        level: String,
        albumAudioId: Long,
        active: KugouAccount,
        currentToken: String,
    ): String {
        val identity = device()
        val qualities = JSONArray().apply { KugouQuality.REQUEST.forEach(::put) }
        val body = JSONObject()
            .put("area_code", "1")
            .put("behavior", "play")
            .put("qualities", qualities)
            .put(
                "resource",
                JSONObject()
                    .put("album_audio_id", albumAudioId)
                    .put("collect_list_id", "3")
                    .put("collect_time", System.currentTimeMillis())
                    .put("hash", hash)
                    .put("id", 0)
                    .put("page_id", 1)
                    .put("type", "audio"),
            )
            .put("token", currentToken)
            .put(
                "tracker_param",
                JSONObject()
                    .put("all_m", 1).put("auth", "").put("is_free_part", 0)
                    .put("key", KugouSignature.trackerKey(hash, identity.mid, active.userId))
                    .put("module_id", 0).put("need_climax", 1).put("need_xcdn", 1)
                    .put("open_time", "").put("pid", "411").put("pidversion", "3001")
                    .put("priv_vip_type", "6").put("viptoken", active.vipToken),
            )
            .put("userid", active.userId.toString())
            .put("vip", active.vipType)
        val reply = request(path = "/v6/priv_url", method = "POST", body = body, xRouter = "tracker.kugou.com")
        val entries = collectUrls(reply.json)
        val chosen = KugouQuality.best(entries) ?: throw java.io.IOException("UNAVAILABLE_SONG")
        val quality = KugouQuality.qualityFor(chosen.first)
        PlaybackStreams.kugouRecords[hash] = StreamInfo(
            level = level,
            codec = KugouQuality.codecFor(quality),
            bitrate = KugouQuality.bitrateFor(quality),
            sampleRate = if (quality.ordinal >= StreamQuality.LOSSLESS.ordinal) 96_000 else 44_100,
            isTrial = chosen.first.contains("free", ignoreCase = true),
        )
        PlaybackStreams.kugouQualities[hash] = KugouQuality.cloudQualities(entries.map { it.first })
        return chosen.second.let { url -> if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url }
    }

    private fun collectUrls(root: JSONObject): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        fun addObject(item: JSONObject) {
            val url = KugouJson.str(item, "url", "play_url")
            if (url.isBlank()) return
            val quality = KugouJson.str(item, "quality", "quality_type", "level").ifBlank { "128" }
            out += quality to url
            item.optJSONArray("backupUrl")?.let { backups ->
                for (i in 0 until backups.length()) {
                    val backup = backups.optString(i).orEmpty()
                    if (backup.isNotBlank()) out += quality to backup
                }
            }
            item.optJSONArray("backup_url")?.let { backups ->
                for (i in 0 until backups.length()) {
                    val backup = backups.optString(i).orEmpty()
                    if (backup.isNotBlank()) out += quality to backup
                }
            }
        }
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    addObject(node)
                    node.optJSONArray("url")?.let { array -> if (array.opt(0) !is String) walk(array) }
                    node.optJSONArray("data")?.let(::walk)
                    node.optJSONArray("list")?.let(::walk)
                    node.optJSONArray("urls")?.let(::walk)
                    node.optJSONObject("data")?.let(::walk)
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(root)
        return out.distinctBy { it.second }
    }

    // ---------------------------------------------------------------- lyrics

    /**
     * The official KRC for a song: lyric search by hash → download → decrypt.
     * Falls back to the plain LRC candidate when no KRC is published for the recording.
     */
    suspend fun lyrics(hash: String): String? = withContext(Dispatchers.IO) {
        if (hash.isBlank()) return@withContext null
        val searchUrl = (LYRICS_HOST + "/search").toHttpUrl().newBuilder().apply {
            addQueryParameter("ver", "1")
            addQueryParameter("man", "yes")
            addQueryParameter("client", "pc")
            addQueryParameter("hash", hash)
        }.build()
        val searchBody = runCatching {
            client.newCall(Request.Builder().url(searchUrl).header("User-Agent", UA).get().build()).execute().use {
                it.body?.string().orEmpty()
            }
        }.getOrNull() ?: return@withContext null
        val candidates = runCatching { JSONObject(searchBody).optJSONArray("candidates") }.getOrNull()
            ?: return@withContext null
        for (i in 0 until candidates.length()) {
            val candidate = candidates.optJSONObject(i) ?: continue
            val id = candidate.optLong("id", 0L)
            val accessKey = candidate.optString("accesskey").orEmpty()
            if (id <= 0L || accessKey.isBlank()) continue
            KugouKrc.decodeBase64(downloadLyric(id, accessKey, "krc"))?.let { return@withContext it }
            val lrc = downloadLyric(id, accessKey, "lrc")
            if (!lrc.isNullOrBlank()) {
                val text = KugouCrypto.base64Decode(lrc)?.toString(Charsets.UTF_8)
                if (!text.isNullOrBlank() && text.contains("[")) return@withContext text
            }
        }
        null
    }

    private fun downloadLyric(id: Long, accessKey: String, format: String): String? {
        val url = (LYRICS_HOST + "/download").toHttpUrl().newBuilder().apply {
            addQueryParameter("ver", "1")
            addQueryParameter("client", "pc")
            addQueryParameter("fmt", format)
            addQueryParameter("charset", "utf8")
            addQueryParameter("id", id.toString())
            addQueryParameter("accesskey", accessKey)
        }.build()
        return runCatching {
            client.newCall(Request.Builder().url(url).header("User-Agent", UA).get().build()).execute().use { response ->
                if (!response.isSuccessful) return null
                JSONObject(response.body?.string().orEmpty()).optString("content").ifBlank { null }
            }
        }.getOrNull()
    }

    // ---------------------------------------------------------------- daily reward

    suspend fun signDaily(day: String): KugouDailyApiResult = runCatching {
        val reply = request(
            path = "/youth/v1/recharge/receive_vip_listen_song",
            method = "POST",
            params = mapOf("source_id" to "90139", "receive_day" to day),
            appid = KugouSignature.LITE_APPID,
            clientver = KugouSignature.LITE_CLIENTVER,
            form = true,
        )
        rewardResult(reply.json, reply.risk)
    }.getOrElse { it.toDailyResult() }

    suspend fun claimVip(userId: Long): KugouDailyApiResult = runCatching {
        val reply = request(
            path = "/youth/v1/listen_song/upgrade_vip_reward",
            method = "POST",
            params = mapOf("kugouid" to userId.toString(), "ad_type" to "1"),
            appid = KugouSignature.LITE_APPID,
            clientver = KugouSignature.LITE_CLIENTVER,
        )
        rewardResult(reply.json, reply.risk)
    }.getOrElse { it.toDailyResult() }

    private fun rewardResult(json: JSONObject, risk: Boolean): KugouDailyApiResult {
        val message = KugouJson.str(json, "error", "msg", "message")
        val lower = message.lowercase()
        if (risk || lower.contains("captcha") || lower.contains("验证") || lower.contains("频繁") || lower.contains("风控")) {
            return KugouDailyApiResult(false, message, risk = true)
        }
        if (lower.contains("已领取") || lower.contains("已经领取") || lower.contains("already")) {
            return KugouDailyApiResult(true, message, already = true)
        }
        val ok = json.optInt("status", 0) == 1 || json.optInt("error_code", -1) == 0
        return KugouDailyApiResult(ok, message)
    }

    private fun Throwable.toDailyResult(): KugouDailyApiResult = when (this) {
        is CloudApiException -> KugouDailyApiResult(
            false,
            if (rejectedToken) "令牌不被奖励接口接受（51002）：请用「手机号验证码登录」换成 App 令牌" else message.orEmpty(),
            sessionExpired = status == 301,
        )
        else -> KugouDailyApiResult(false, message.orEmpty())
    }

    /** 51002 means the caller authenticated with a token the reward endpoints do not accept. */
    private val Throwable.rejectedToken: Boolean
        get() = message?.contains("51002") == true
}
