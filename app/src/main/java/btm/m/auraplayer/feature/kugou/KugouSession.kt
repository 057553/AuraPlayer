package btm.m.auraplayer.feature.kugou

import org.json.JSONArray
import org.json.JSONObject

/**
 * One signed-in KuGou Concept Edition account.
 *
 * The token is what every authenticated request carries; `vipType` / `vipToken` are what the tracker
 * needs to hand back lossless links, so both live here and both are updated by the daily reward flow.
 */
data class KugouAccount(
    val userId: Long,
    val nickname: String,
    val avatar: String = "",
    val token: String,
    val vipType: Int = 0,
    val vipToken: String = "",
    val vipExpireAt: Long = 0L,
    /**
     * Cookie jar captured by the official web login (`KuGoo`, `token=…`, `userid=…`). Sent with
     * every request so a web-issued session is treated the same as an app-issued one.
     */
    val cookie: String = "",
) {
    val hasToken: Boolean get() = token.isNotBlank()
    val vipActive: Boolean
        get() = vipType > 0 && (vipExpireAt <= 0L || vipExpireAt > System.currentTimeMillis())

    fun toCloudAccount() = btm.m.auraplayer.data.CloudAccount(userId, nickname, avatar)

    fun withVip(type: Int, token: String, expireAt: Long) =
        copy(vipType = type.coerceAtLeast(0), vipToken = token, vipExpireAt = expireAt)
}

data class KugouAccountsState(
    val activeUserId: Long = 0L,
    val accounts: List<KugouAccount> = emptyList(),
) {
    val activeAccount: KugouAccount? get() = accounts.firstOrNull { it.userId == activeUserId }
    val activeToken: String get() = activeAccount?.token.orEmpty()
}

/**
 * Versioned JSON codec for the multi-account blob. Kept separate from storage so rotating the token,
 * switching accounts and dropping one account are all testable without Android.
 */
object KugouSessionCodec {
    const val VERSION = 2

    fun encode(state: KugouAccountsState): String {
        val accounts = state.accounts.filter { it.userId > 0L && it.token.isNotBlank() }
        if (accounts.isEmpty()) return ""
        val json = JSONObject()
        json.put("version", VERSION)
        json.put("activeUserId", state.activeUserId.takeIf { id -> accounts.any { it.userId == id } } ?: 0L)
        val array = JSONArray()
        accounts.forEach { account ->
            array.put(JSONObject().apply {
                put("userId", account.userId)
                put("nickname", account.nickname)
                put("avatar", account.avatar)
                put("token", account.token)
                put("vipType", account.vipType)
                put("vipToken", account.vipToken)
                put("vipExpireAt", account.vipExpireAt)
                put("cookie", account.cookie)
            })
        }
        json.put("accounts", array)
        return json.toString()
    }

    fun decode(raw: String?): KugouAccountsState {
        if (raw.isNullOrBlank()) return KugouAccountsState()
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return KugouAccountsState()
        val array = json.optJSONArray("accounts") ?: return KugouAccountsState()
        val accounts = buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val userId = item.optLong("userId", 0L)
                val token = item.optString("token").orEmpty()
                if (userId <= 0L || token.isBlank()) continue
                add(
                    KugouAccount(
                        userId = userId,
                        nickname = item.optString("nickname").ifBlank { "酷狗 $userId" },
                        avatar = item.optString("avatar").orEmpty(),
                        token = token,
                        vipType = item.optInt("vipType", 0),
                        vipToken = item.optString("vipToken").orEmpty(),
                        vipExpireAt = item.optLong("vipExpireAt", 0L),
                        cookie = item.optString("cookie").orEmpty(),
                    ),
                )
            }
        }
        val active = json.optLong("activeUserId", 0L).takeIf { id -> accounts.any { it.userId == id } } ?: 0L
        return KugouAccountsState(active, accounts)
    }

    fun upsertAndActivate(state: KugouAccountsState, account: KugouAccount): KugouAccountsState {
        val existing = state.accounts.firstOrNull { it.userId == account.userId }
        val merged = if (existing == null) account else account.copy(
            // A re-login returns a fresh token but not always a nickname; never blank out the old one.
            nickname = account.nickname.ifBlank { existing.nickname },
            avatar = account.avatar.ifBlank { existing.avatar },
            vipType = if (account.vipType > 0) account.vipType else existing.vipType,
            vipToken = account.vipToken.ifBlank { existing.vipToken },
            vipExpireAt = if (account.vipExpireAt > 0L) account.vipExpireAt else existing.vipExpireAt,
        )
        val accounts = state.accounts.filterNot { it.userId == account.userId } + merged
        return KugouAccountsState(account.userId, accounts)
    }

    fun switchActive(state: KugouAccountsState, userId: Long): KugouAccountsState =
        if (state.accounts.none { it.userId == userId }) state else state.copy(activeUserId = userId)

    fun removeAccount(state: KugouAccountsState, userId: Long): KugouAccountsState {
        val accounts = state.accounts.filterNot { it.userId == userId }
        val active = if (state.activeUserId == userId) accounts.firstOrNull()?.userId ?: 0L else state.activeUserId
        return state.copy(activeUserId = active, accounts = accounts)
    }

    fun deactivateActive(state: KugouAccountsState): KugouAccountsState = state.copy(activeUserId = 0L)

    /** Update the token of one account in place (used by the 24 h refresh). */
    fun withToken(state: KugouAccountsState, userId: Long, token: String, vipType: Int, vipToken: String): KugouAccountsState =
        state.copy(accounts = state.accounts.map {
            if (it.userId != userId) it
            else it.copy(
                token = token.ifBlank { it.token },
                vipType = if (vipType > 0) vipType else it.vipType,
                vipToken = vipToken.ifBlank { it.vipToken },
            )
        })
}

/**
 * Turns a copied KuGou session into something we can log in with, so nobody has to install the
 * Concept Edition app or scan anything.
 *
 * Accepts the shapes you actually get from the site:
 *  - the whole `document.cookie` string (`KuGoo; token=…; userid=…`)
 *  - just the `KuGoo` value (`KugooID=…&t=…&a_id=…`)
 *  - `token=…&userid=…`
 *
 * `KuGoo` is itself a nested query string, hence the second unpacking pass.
 */
object KugouCookieLogin {
    data class Parsed(val token: String, val userId: Long, val nickname: String, val cookie: String)

    private fun decode(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun unpack(target: MutableMap<String, String>, raw: String) {
        raw.split(';', '&', '\n', ',').forEach { part ->
            val key = part.substringBefore('=', "").trim()
            val value = part.substringAfter('=', "").trim()
            if (key.isNotEmpty() && value.isNotEmpty()) target.putIfAbsent(key, value)
        }
    }

    fun parse(raw: String): Parsed? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val pairs = LinkedHashMap<String, String>()
        unpack(pairs, text)
        listOf("KuGoo", "kugoo", "KUGOU").forEach { name ->
            pairs[name]?.let { packed -> unpack(pairs, decode(packed)) }
        }
        val token = sequenceOf("token", "t", "Token")
            .mapNotNull { pairs[it] }
            .firstOrNull { it.length >= 16 }
            ?: return null
        val userId = sequenceOf("userid", "KugooID", "kugooID", "UserID", "userId", "user_id")
            .mapNotNull { pairs[it]?.toLongOrNull() }
            .firstOrNull { it > 0L }
            ?: return null
        val nickname = sequenceOf("UserName", "username", "nickname")
            .mapNotNull { pairs[it] }
            .firstOrNull()
            ?.let(::decode)
            .orEmpty()
        return Parsed(token = token, userId = userId, nickname = nickname, cookie = text)
    }
}
