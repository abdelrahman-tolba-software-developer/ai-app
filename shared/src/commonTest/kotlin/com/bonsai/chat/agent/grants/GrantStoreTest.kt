package com.bonsai.chat.agent.grants

import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Grant persistence and lifecycle, asserted as behaviour (ADR 0002, ADR 0005).
 *
 * The properties this file exists to protect:
 *  - the whole list lives in one user-inspectable `agent/grants.json`, written
 *    atomically with no `.tmp` left behind;
 *  - reads are served from an in-memory index built once, never by re-reading;
 *  - a standing Grant expires at 30 days by default and can never be created to
 *    outlive the 90-day ceiling;
 *  - a once Grant carries no expiry and is spent by [GrantStore.consume];
 *  - revocation takes effect immediately, so coverage stops seeing the Grant;
 *  - only [GrantStore.create] makes a Grant, and it always records a source.
 */
class GrantStoreTest {

    // ---- layout and atomic writes -----------------------------------------

    @Test
    fun createWritesOneJsonFileUnderAgentAndLeavesNoTempFileBehind() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }

        val grant = store.create("phone.dial", null, GrantMode.STANDING, GrantSource.USER_TURN)

        assertNotNull(grant)
        assertTrue(fs.exists("$ROOT/agent/grants.json".toPath()), "the list lives at agent/grants.json")
        assertEquals(listOf("grants.json"), filesIn(fs), "exactly one file, and no .tmp left behind")
        val body = fs.read("$ROOT/agent/grants.json".toPath()) { readUtf8() }
        assertTrue(body.contains("phone.dial"), "the tool name is persisted")
        assertTrue(body.contains("STANDING"), "the mode is persisted")
        assertTrue(body.contains("USER_TURN"), "the source is persisted")
    }

    @Test
    fun everyCreatedGrantRecordsTheSourceTheUserActedFrom() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }

        GrantSource.entries.forEach { source ->
            val grant = store.create("phone.dial", null, GrantMode.ONCE, source)
            assertEquals(source, grant?.source, "a Grant always carries the surface it came from")
        }
    }

    // ---- once versus standing ---------------------------------------------

    @Test
    fun aStandingGrantExpiresAtThirtyDaysByDefault() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }

        val grant = store.create("calendar.create", null, GrantMode.STANDING, GrantSource.USER_TURN)

        assertNotNull(grant)
        assertEquals(1_000L + Grant.STANDING_DEFAULT_TTL_MS, grant.expiresAtMs)
        assertEquals(30L, Grant.STANDING_DEFAULT_TTL_MS / DAY_MS, "the default is 30 days")
    }

    @Test
    fun aStandingExpiryCanBeRequestedButNeverBeyondTheNinetyDayCeiling() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }

        val grant = store.create(
            toolName = "calendar.create",
            scope = null,
            mode = GrantMode.STANDING,
            source = GrantSource.USER_TURN,
            ttlMs = Grant.STANDING_MAX_TTL_MS * 4,
        )

        assertNotNull(grant)
        assertEquals(
            1_000L + Grant.STANDING_MAX_TTL_MS,
            grant.expiresAtMs,
            "the 90-day ceiling cannot be exceeded even by a caller that asks for more",
        )
        assertEquals(90L, Grant.STANDING_MAX_TTL_MS / DAY_MS, "the hard maximum is 90 days")
    }

    @Test
    fun aOnceGrantCarriesNoExpiryBecauseItsBoundIsItsStep() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }

        val grant = store.create("phone.dial", null, GrantMode.ONCE, GrantSource.USER_TURN)

        assertNotNull(grant)
        assertNull(grant.expiresAtMs, "a once Grant is bounded by its step, not by time")
        assertTrue(grant.isActive(1_000L))
    }

    @Test
    fun consumeSpendsAOnceGrantAndIsIdempotent() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = GrantStore(fs, ROOT) { now }
        val grant = store.create("phone.dial", null, GrantMode.ONCE, GrantSource.USER_TURN)!!

        now = 2_000L
        assertTrue(store.consume(grant.id))
        val consumed = store.find(grant.id)!!
        assertEquals(2_000L, consumed.consumedAtMs)
        assertFalse(consumed.isActive(now), "a consumed Grant is no longer held")

        now = 3_000L
        assertTrue(store.consume(grant.id), "a second consume is a no-op, not an error")
        assertEquals(2_000L, store.find(grant.id)!!.consumedAtMs, "the first consume time is not rewritten")
    }

    // ---- revocation takes effect immediately ------------------------------

    @Test
    fun revokeTakesEffectImmediatelyAndCoverageStopsSeeingTheGrant() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }
        val grant = store.create("calendar.create", null, GrantMode.STANDING, GrantSource.USER_TURN)!!

        assertNotNull(store.coveringStanding("calendar.create", null, 1_000L), "covered before revocation")

        assertTrue(store.revoke(grant.id))

        assertEquals(1_000L, store.find(grant.id)!!.revokedAtMs)
        assertNull(
            store.coveringStanding("calendar.create", null, 1_000L),
            "a revoked Grant is not seen by the very next coverage check — the effect is immediate",
        )
        assertTrue(store.revoke(grant.id), "revoking twice is a no-op, not an error")
    }

    // ---- coverage ----------------------------------------------------------

    @Test
    fun coverageIsServedByLiveStandingGrantsOnly() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }

        assertNull(store.coveringStanding("phone.dial", null, 1_000L), "nothing granted yet")

        val once = store.create("phone.dial", null, GrantMode.ONCE, GrantSource.USER_TURN)!!
        assertNull(
            store.coveringStanding("phone.dial", null, 1_000L),
            "a once Grant is bound to its step and never covers a later invocation",
        )

        store.consume(once.id)
        val standing = store.create("phone.dial", null, GrantMode.STANDING, GrantSource.USER_TURN)!!
        assertEquals(standing.id, store.coveringStanding("phone.dial", null, 1_000L)?.id)

        // An expired standing Grant no longer covers.
        val afterExpiry = standing.expiresAtMs!! + 1
        assertNull(store.coveringStanding("phone.dial", null, afterExpiry), "an expired Grant does not cover")
    }

    @Test
    fun aBroadGrantCoversAnyInvocationAndAScopedGrantOnlyItsExactScope() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }
        val scope = GrantScope(GrantScopeKind.DESTINATION, "Cairo")

        store.create("maps.navigate", null, GrantMode.STANDING, GrantSource.USER_TURN)
        assertNotNull(store.coveringStanding("maps.navigate", scope, 1_000L), "a null-scope Grant covers any argument")

        val scopedOnly = GrantStore(FakeFileSystem(), ROOT) { 1_000L }
        scopedOnly.create("maps.navigate", scope, GrantMode.STANDING, GrantSource.USER_TURN)
        assertNotNull(scopedOnly.coveringStanding("maps.navigate", scope, 1_000L), "an equal scope is covered")
        assertNull(
            scopedOnly.coveringStanding("maps.navigate", GrantScope(GrantScopeKind.DESTINATION, "Giza"), 1_000L),
            "a different scope is not covered — matching is exact, never normalised (ADR 0005 leaves that open)",
        )
    }

    // ---- the in-memory index ----------------------------------------------

    @Test
    fun readsAreServedFromTheInMemoryIndexRatherThanFromDisk() {
        val fs = FakeFileSystem()
        val store = GrantStore(fs, ROOT) { 1_000L }
        val grant = store.create("phone.dial", null, GrantMode.STANDING, GrantSource.USER_TURN)!!

        // A whole new list written behind the index is not picked up.
        fs.write("$ROOT/agent/grants.json".toPath()) { writeUtf8("[]") }
        assertEquals(listOf(grant.id), store.all().map { it.id }, "the store never re-reads the file on a read")

        // And the Grant survives its file being deleted underneath it.
        fs.delete(store.file)
        assertEquals(grant, store.find(grant.id))
    }

    @Test
    fun aSecondStoreOverTheSameDirectorySeesWhatTheFirstOneWrote() {
        val fs = FakeFileSystem()
        val first = GrantStore(fs, ROOT) { 1_000L }
        val grant = first.create("phone.dial", null, GrantMode.STANDING, GrantSource.USER_TURN)!!

        val second = GrantStore(fs, ROOT) { 2_000L }

        assertEquals(grant, second.all().single(), "a Grant survives the store being built again")
        assertNotNull(second.coveringStanding("phone.dial", null, 2_000L))
    }

    // ---- failure and corruption -------------------------------------------

    @Test
    fun aFileThatCannotBeParsedIsQuarantinedRatherThanDeleted() {
        val fs = FakeFileSystem()
        fs.createDirectories("$ROOT/agent".toPath())
        fs.write("$ROOT/agent/grants.json".toPath()) { writeUtf8("{ not json") }

        val store = GrantStore(fs, ROOT) { 1_000L }

        assertTrue(store.all().isEmpty(), "an unparseable file must not become a Grant")
        assertEquals("grants.corrupt", store.quarantined())
        assertTrue(fs.exists("$ROOT/agent/grants.corrupt".toPath()), "quarantined, never deleted")
        assertFalse(fs.exists("$ROOT/agent/grants.json".toPath()), "and moved out of the way")
        assertNull(
            store.coveringStanding("phone.dial", null, 1_000L),
            "with the file set aside, nothing is approved",
        )
    }

    @Test
    fun aWriteThatCannotLandReturnsNullAndLeavesTheIndexHonest() {
        val fs = FakeFileSystem()
        fs.createDirectories(ROOT.toPath())
        // A regular file where the agent directory belongs: the atomic write cannot land.
        fs.write("$ROOT/agent".toPath()) { writeUtf8("not a directory") }

        val store = GrantStore(fs, ROOT) { 1_000L }
        val grant = store.create("phone.dial", null, GrantMode.STANDING, GrantSource.USER_TURN)

        assertNull(grant, "no write, no Grant")
        assertTrue(store.all().isEmpty(), "a Grant with no file behind it must never reach the index")
    }

    // ---- helpers ----------------------------------------------------------

    private fun filesIn(fs: FileSystem): List<String> {
        val dir = "$ROOT/agent".toPath()
        if (!fs.exists(dir)) return emptyList()
        return fs.list(dir).map { it.name }.sorted()
    }

    private companion object {
        const val ROOT = "/models"
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
