package btm.m.auraplayer.feature.kugou

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Per-account, per-day outcome of the reward flow, stored in its own preferences file.
 *
 * One JSON object per account: a new day overwrites the previous record, so the file never grows and
 * a stale day can never be mistaken for today's attempt.
 */
class KugouDailyStore(private val prefs: SharedPreferences) : KugouDailyRecordStore {

    constructor(context: Context) :
        this(context.getSharedPreferences("aura.kugou.daily", Context.MODE_PRIVATE))

    override fun read(accountId: Long): KugouDailyRecord? {
        val raw = prefs.getString("record:$accountId", null) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return runCatching {
            KugouDailyRecord(
                accountId = accountId,
                day = json.getString("day"),
                sign = KugouDailyStatus.valueOf(json.optString("sign", KugouDailyStatus.PENDING.name)),
                vip = KugouDailyStatus.valueOf(json.optString("vip", KugouDailyStatus.PENDING.name)),
                message = json.optString("message").orEmpty(),
                updatedAt = json.optLong("updatedAt", 0L),
            )
        }.getOrNull()
    }

    override fun write(record: KugouDailyRecord) {
        prefs.edit().putString(
            "record:${record.accountId}",
            JSONObject().apply {
                put("day", record.day)
                put("sign", record.sign.name)
                put("vip", record.vip.name)
                put("message", record.message)
                put("updatedAt", record.updatedAt)
            }.toString(),
        ).apply()
    }
}
