package btm.m.auraplayer.feature.kugou

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One endpoint's answer, reduced to the only three things the flow branches on. */
data class KugouDailyApiResult(
    val ok: Boolean,
    val message: String = "",
    /** The server asked for a captcha / device verification, or answered with its risk-control code. */
    val risk: Boolean = false,
    /** Token rejected: the account must sign in again before anything else is attempted. */
    val sessionExpired: Boolean = false,
    /** The reward was already taken today (server-side idempotency), which is a success for us. */
    val already: Boolean = false,
)

enum class KugouDailyStatus { PENDING, DONE, ALREADY, FAILED, BLOCKED, SKIPPED }

data class KugouDailyRecord(
    val accountId: Long,
    val day: String,
    val sign: KugouDailyStatus = KugouDailyStatus.PENDING,
    val vip: KugouDailyStatus = KugouDailyStatus.PENDING,
    val message: String = "",
    val updatedAt: Long = 0L,
) {
    val riskBlocked: Boolean get() = sign == KugouDailyStatus.BLOCKED || vip == KugouDailyStatus.BLOCKED
    val needsManual: Boolean get() = riskBlocked || sign == KugouDailyStatus.FAILED || vip == KugouDailyStatus.FAILED
    val settled: Boolean get() = sign.settled && vip.settled
    val anyAttempted: Boolean
        get() = sign != KugouDailyStatus.PENDING || vip != KugouDailyStatus.PENDING
}

private val KugouDailyStatus.settled: Boolean
    get() = this == KugouDailyStatus.DONE || this == KugouDailyStatus.ALREADY || this == KugouDailyStatus.SKIPPED

/**
 * Day arithmetic and the auto-run gate.
 *
 * The reward is granted per Beijing calendar day, so the key is computed in Asia/Shanghai no matter
 * where the phone is. A day is attempted once automatically; a failed or blocked day is only retried
 * when the user asks for it.
 */
object KugouDailyPolicy {
    val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun dayKey(nowMs: Long): String = FORMAT.format(Instant.ofEpochMilli(nowMs).atZone(ZONE))

    fun dayKeyNow(): String = dayKey(System.currentTimeMillis())

    /** True when the automatic pass must stay silent: already settled, already tried, or risk-blocked. */
    fun shouldSkipAuto(record: KugouDailyRecord?, today: String): Boolean {
        if (record == null || record.day != today) return false
        if (record.riskBlocked) return true
        return record.anyAttempted
    }

    /** Manual retry is allowed for anything that did not settle, including a risk block the user re-asks for. */
    fun shouldSkipManual(record: KugouDailyRecord?, today: String): Boolean =
        record != null && record.day == today && record.settled
}

fun interface KugouDailyClock { fun nowMs(): Long }

/**
 * The daily flow: sign in for the listening reward, then claim the Concept Edition VIP day.
 *
 * The two calls are independent by design — the sign-in frequently fails on accounts that never
 * played today while the VIP claim still succeeds, and vice versa. A risk-control answer from either
 * stops the pass immediately and is persisted as BLOCKED so the automatic path never retries it.
 */
class KugouDailyBountyRunner(
    private val gateway: KugouDailyGateway,
    private val store: KugouDailyRecordStore,
    private val clock: KugouDailyClock = KugouDailyClock { System.currentTimeMillis() },
) {
    suspend fun run(account: KugouAccount, manual: Boolean = false): KugouDailyRecord {
        val today = KugouDailyPolicy.dayKey(clock.nowMs())
        val previous = store.read(account.userId)
        val skip = if (manual) KugouDailyPolicy.shouldSkipManual(previous, today)
        else KugouDailyPolicy.shouldSkipAuto(previous, today)
        if (skip && previous != null) return previous

        var record = KugouDailyRecord(accountId = account.userId, day = today, updatedAt = clock.nowMs())
        var message = ""

        if (!account.hasToken) {
            return record.copy(
                sign = KugouDailyStatus.SKIPPED,
                vip = KugouDailyStatus.SKIPPED,
                message = "未登录",
                updatedAt = clock.nowMs(),
            )
        }

        // 1) Daily check-in.
        val previousSign = previous?.takeIf { it.day == today }?.sign ?: KugouDailyStatus.PENDING
        if (previousSign.settled) {
            record = record.copy(sign = previousSign)
        } else {
            val result = gateway.sign(today)
            record = record.copy(sign = result.toStatus())
            if (result.sessionExpired) {
                return record.copy(
                    sign = KugouDailyStatus.FAILED,
                    vip = KugouDailyStatus.SKIPPED,
                    message = result.message.ifBlank { "登录已过期" },
                    updatedAt = clock.nowMs(),
                ).also(store::write)
            }
            if (result.risk) {
                return record.copy(
                    vip = KugouDailyStatus.BLOCKED,
                    message = result.message.ifBlank { "需要手动验证" },
                    updatedAt = clock.nowMs(),
                ).also(store::write)
            }
            if (!result.ok && result.message.isNotBlank()) message = result.message
        }

        // 2) VIP reward, attempted even when the check-in failed.
        val previousVip = previous?.takeIf { it.day == today }?.vip ?: KugouDailyStatus.PENDING
        if (previousVip.settled) {
            record = record.copy(vip = previousVip)
        } else {
            val result = gateway.claimVip(account.userId)
            record = record.copy(vip = result.toStatus())
            if (result.sessionExpired) {
                return record.copy(
                    vip = KugouDailyStatus.FAILED,
                    message = result.message.ifBlank { "登录已过期" },
                    updatedAt = clock.nowMs(),
                ).also(store::write)
            }
            if (result.risk) {
                record = record.copy(sign = if (record.sign.settled) record.sign else KugouDailyStatus.BLOCKED)
                message = result.message.ifBlank { "需要手动验证" }
            } else if (!result.ok && result.message.isNotBlank()) {
                message = result.message
            }
        }

        return record.copy(message = message, updatedAt = clock.nowMs()).also(store::write)
    }

    private fun KugouDailyApiResult.toStatus(): KugouDailyStatus = when {
        already -> KugouDailyStatus.ALREADY
        risk -> KugouDailyStatus.BLOCKED
        ok -> KugouDailyStatus.DONE
        else -> KugouDailyStatus.FAILED
    }
}

/** The storage the runner needs; the Android implementation lives in KugouDailyStore.kt. */
interface KugouDailyRecordStore {
    fun read(accountId: Long): KugouDailyRecord?
    fun write(record: KugouDailyRecord)
}
/** The two reward endpoints, as the runner needs them. */
interface KugouDailyGateway {
    suspend fun sign(day: String): KugouDailyApiResult
    suspend fun claimVip(userId: Long): KugouDailyApiResult
}
