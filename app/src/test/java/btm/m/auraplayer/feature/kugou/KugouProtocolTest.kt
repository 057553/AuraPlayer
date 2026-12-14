package btm.m.auraplayer.feature.kugou

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Vectors in this file were produced independently with Perl's Digest::MD5 / Math::BigInt /
 * Compress::Zlib, not with the Kotlin code under test, so a regression in the client breaks the
 * test rather than silently agreeing with itself.
 */
class KugouProtocolTest {

    // ---------------------------------------------------------------- signatures

    @Test
    fun liteSignatureMatchesIndependentVector() {
        val params = mapOf(
            "dfid" to "-",
            "mid" to "1234567890",
            "appid" to "3116",
            "clientver" to "11440",
        )
        assertEquals("0809d944c25d0484584efe53938b3835", KugouSignature.android(params))
    }

    @Test
    fun signatureSortsKeysAndAppendsBody() {
        // Same values, different insertion order: the canonical string is key-sorted.
        val a = linkedMapOf("b" to "2", "a" to "1")
        val b = linkedMapOf("a" to "1", "b" to "2")
        assertEquals(KugouSignature.android(a), KugouSignature.android(b))
        // The body participates in the digest.
        assertFalse(KugouSignature.android(a, "{}") == KugouSignature.android(a))
    }

    @Test
    fun midIsTheDecimalFormOfTheGuidMd5() {
        assertEquals(
            "308741372901437977228425563242293240765",
            KugouSignature.midFor("550e8400-e29b-41d4-a716-446655440000"),
        )
    }

    @Test
    fun trackerKeyUsesHashSaltAppIdMidAndUser() {
        val mid = KugouSignature.midFor("550e8400-e29b-41d4-a716-446655440000")
        assertEquals(
            "02fe654d850118994e19ed4caf01693b",
            KugouSignature.trackerKey("abc123", mid, 42L),
        )
    }

    // ---------------------------------------------------------------- KRC

    @Test
    fun krcBase64DecryptsToTheOriginalLyric() {
        val encoded = "a3JjMTjb6lmXhn4OfBi4yETkvlh0d1H/6wOkdmQG4Rx+ISak8UbQV+KuCGlRJvomjg=="
        val text = KugouKrc.decodeBase64(encoded)
        assertEquals("[ti:Test]\n[0,1000]<0,500,0>Hel<500,500,0>lo\n", text)
    }

    @Test
    fun krcRejectsPayloadWithoutTheHeader() {
        assertNull(KugouKrc.decodeBase64(KugouCrypto.base64("plain lrc".toByteArray())))
        assertNull(KugouKrc.decodeBase64(""))
        assertNull(KugouKrc.decodeBase64("not base64 !!"))
    }

    @Test
    fun krcTranslationReadsTheLanguageHeader() {
        val payload = KugouCrypto.base64(
            """{"content":[{"time":"0","lyric":"你好"},{"time":"500","lyric":"世界"}]}""".toByteArray(),
        )
        val body = "[language:$payload]\n[0,1000]<0,500,0>Hello\n"
        assertEquals("[0]你好\n[500]世界", KugouKrc.translation(body))
        assertNull(KugouKrc.translation("[0,1000]Hello"))
    }

    // ---------------------------------------------------------------- multi-account

    @Test
    fun sessionCodecRoundTripsAccountsAndKeepsVipState() {
        val first = KugouAccount(1L, "A", "a.png", "tok-a", vipType = 6, vipToken = "vip-a", vipExpireAt = 42L)
        val second = KugouAccount(2L, "B", "", "tok-b")
        val state = KugouSessionCodec.upsertAndActivate(
            KugouSessionCodec.upsertAndActivate(KugouAccountsState(), first),
            second,
        )
        val decoded = KugouSessionCodec.decode(KugouSessionCodec.encode(state))
        assertEquals(listOf(1L, 2L), decoded.accounts.map { it.userId })
        assertEquals(2L, decoded.activeUserId)
        assertEquals("vip-a", decoded.accounts.first { it.userId == 1L }.vipToken)
    }

    @Test
    fun reloginKeepsNicknameWhenTheNewAnswerIsBlank() {
        val original = KugouAccount(7L, "昵称", "a.png", "old")
        val again = KugouAccount(7L, "", "", "new")
        val merged = KugouSessionCodec.upsertAndActivate(
            KugouSessionCodec.upsertAndActivate(KugouAccountsState(), original),
            again,
        ).activeAccount!!
        assertEquals("new", merged.token)
        assertEquals("昵称", merged.nickname)
        assertEquals("a.png", merged.avatar)
    }

    @Test
    fun removingTheActiveAccountFallsBackToAnotherAccount() {
        var state = KugouSessionCodec.upsertAndActivate(KugouAccountsState(), KugouAccount(1L, "A", "", "a"))
        state = KugouSessionCodec.upsertAndActivate(state, KugouAccount(2L, "B", "", "b"))
        val next = KugouSessionCodec.removeAccount(state, 2L)
        assertEquals(1L, next.activeUserId)
        assertEquals("a", next.activeToken)
    }

    @Test
    fun encodeDropsIncompleteAccountsAndEmptyState() {
        assertEquals("", KugouSessionCodec.encode(KugouAccountsState()))
        assertEquals(
            "",
            KugouSessionCodec.encode(
                KugouAccountsState(activeUserId = 1L, accounts = listOf(KugouAccount(1L, "A", "", ""))),
            ),
        )
        assertEquals(KugouAccountsState(), KugouSessionCodec.decode("garbage"))
        assertNull(KugouSessionCodec.decode("").activeAccount)
    }

    // ---------------------------------------------------------------- daily policy

    @Test
    fun dayKeyUsesBeijingTime() {
        // 2025-06-01T16:00:00Z is 2025-06-02 00:00 in Asia/Shanghai.
        assertEquals("2025-06-02", KugouDailyPolicy.dayKey(1_748_793_600_000L))
        // One second earlier is still the previous Beijing day.
        assertEquals("2025-06-01", KugouDailyPolicy.dayKey(1_748_793_599_000L))
    }

    @Test
    fun automaticPassSkipsSettledTriedAndBlockedDays() {
        val today = "2025-06-01"
        val settled = KugouDailyRecord(1L, today, KugouDailyStatus.DONE, KugouDailyStatus.ALREADY)
        assertTrue(KugouDailyPolicy.shouldSkipAuto(settled, today))
        val failed = KugouDailyRecord(1L, today, KugouDailyStatus.FAILED, KugouDailyStatus.PENDING)
        assertTrue(KugouDailyPolicy.shouldSkipAuto(failed, today))
        val blocked = KugouDailyRecord(1L, today, KugouDailyStatus.BLOCKED, KugouDailyStatus.BLOCKED)
        assertTrue(KugouDailyPolicy.shouldSkipAuto(blocked, today))
        // A record from another day never blocks today.
        assertFalse(KugouDailyPolicy.shouldSkipAuto(settled.copy(day = "2025-05-31"), today))
        assertFalse(KugouDailyPolicy.shouldSkipAuto(null, today))
    }

    @Test
    fun manualRetryOnlySkipsSettledDays() {
        val today = "2025-06-01"
        val failed = KugouDailyRecord(1L, today, KugouDailyStatus.FAILED, KugouDailyStatus.FAILED)
        assertFalse(KugouDailyPolicy.shouldSkipManual(failed, today))
        val settled = KugouDailyRecord(1L, today, KugouDailyStatus.ALREADY, KugouDailyStatus.ALREADY)
        assertTrue(KugouDailyPolicy.shouldSkipManual(settled, today))
    }

    // ---------------------------------------------------------------- runner

    private class MemoryStore : KugouDailyRecordStore {
        var record: KugouDailyRecord? = null
        override fun read(accountId: Long): KugouDailyRecord? = record?.takeIf { it.accountId == accountId }
        override fun write(record: KugouDailyRecord) { this.record = record }
    }

    private class FakeGateway(
        var sign: KugouDailyApiResult = KugouDailyApiResult(true),
        var vip: KugouDailyApiResult = KugouDailyApiResult(true),
    ) : KugouDailyGateway {
        var signCalls = 0
        var vipCalls = 0
        override suspend fun sign(day: String): KugouDailyApiResult { signCalls++; return sign }
        override suspend fun claimVip(userId: Long): KugouDailyApiResult { vipCalls++; return vip }
    }

    private val clock = KugouDailyClock { 1_748_793_600_000L } // 2025-06-02 00:00 Beijing
    private val account = KugouAccount(9L, "A", "", "token")

    @Test
    fun firstRunSignsThenClaims() = runBlocking {
        val gateway = FakeGateway()
        val store = MemoryStore()
        val record = KugouDailyBountyRunner(gateway, store, clock).run(account)
        assertEquals(KugouDailyStatus.DONE, record.sign)
        assertEquals(KugouDailyStatus.DONE, record.vip)
        assertEquals(1, gateway.signCalls)
        assertEquals(1, gateway.vipCalls)
        assertEquals("2025-06-02", store.record?.day)
    }

    @Test
    fun sameDayAutomaticRunDoesNotTouchTheNetwork() = runBlocking {
        val gateway = FakeGateway()
        val store = MemoryStore()
        val runner = KugouDailyBountyRunner(gateway, store, clock)
        runner.run(account)
        runner.run(account)
        assertEquals(1, gateway.signCalls)
        assertEquals(1, gateway.vipCalls)
    }

    @Test
    fun manualRetryAfterSuccessIsAlsoIdempotent() = runBlocking {
        val gateway = FakeGateway()
        val store = MemoryStore()
        val runner = KugouDailyBountyRunner(gateway, store, clock)
        runner.run(account)
        val record = runner.run(account, manual = true)
        assertEquals(KugouDailyStatus.DONE, record.vip)
        assertEquals(1, gateway.vipCalls)
    }

    @Test
    fun riskOnCheckInStopsBeforeTheVipCallAndIsPersistedAsBlocked() = runBlocking {
        val gateway = FakeGateway(sign = KugouDailyApiResult(false, "需要验证码", risk = true))
        val store = MemoryStore()
        val runner = KugouDailyBountyRunner(gateway, store, clock)
        val record = runner.run(account)
        assertEquals(KugouDailyStatus.BLOCKED, record.vip)
        assertEquals(0, gateway.vipCalls)
        assertTrue(record.riskBlocked)
        // A later automatic pass must not retry a blocked day.
        runner.run(account)
        assertEquals(1, gateway.signCalls)
    }

    @Test
    fun failedCheckInStillClaimsTheVipReward() = runBlocking {
        val gateway = FakeGateway(sign = KugouDailyApiResult(false, "今日未听歌"))
        val store = MemoryStore()
        val record = KugouDailyBountyRunner(gateway, store, clock).run(account)
        assertEquals(KugouDailyStatus.FAILED, record.sign)
        assertEquals(KugouDailyStatus.DONE, record.vip)
        assertEquals(1, gateway.vipCalls)
    }

    @Test
    fun alreadyClaimedCountsAsSuccess() = runBlocking {
        val store = MemoryStore()
        val record = KugouDailyBountyRunner(
            FakeGateway(vip = KugouDailyApiResult(true, "今日已领取", already = true)),
            store,
            clock,
        ).run(account)
        assertEquals(KugouDailyStatus.ALREADY, record.vip)
        assertTrue(KugouDailyPolicy.shouldSkipAuto(record, "2025-06-02"))
    }

    @Test
    fun expiredSessionStopsWithoutClaimingAndKeepsTheFailure() = runBlocking {
        val gateway = FakeGateway(sign = KugouDailyApiResult(false, "登录已过期", sessionExpired = true))
        val store = MemoryStore()
        val record = KugouDailyBountyRunner(gateway, store, clock).run(account)
        assertEquals(KugouDailyStatus.FAILED, record.sign)
        assertEquals(KugouDailyStatus.SKIPPED, record.vip)
        assertEquals(0, gateway.vipCalls)
        assertTrue(record.needsManual)
    }

    @Test
    fun aNewDayRunsAgain() = runBlocking {
        val gateway = FakeGateway()
        val store = MemoryStore()
        var now = 1_748_793_600_000L
        val runner = KugouDailyBountyRunner(gateway, store, KugouDailyClock { now })
        runner.run(account)
        now += 24 * 60 * 60 * 1000L
        val record = runner.run(account)
        assertEquals("2025-06-03", record.day)
        assertEquals(2, gateway.vipCalls)
    }

    @Test
    fun missingTokenSkipsEverything() = runBlocking {
        val gateway = FakeGateway()
        val record = KugouDailyBountyRunner(gateway, MemoryStore(), clock)
            .run(KugouAccount(9L, "A", "", ""))
        assertEquals(KugouDailyStatus.SKIPPED, record.sign)
        assertEquals(0, gateway.signCalls)
    }
}
