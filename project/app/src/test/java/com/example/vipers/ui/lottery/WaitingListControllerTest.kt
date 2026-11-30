/*
 * WaitingListControllerTest.kt
 * Unit tests for WaitingListController (US 02.09.01): what the owner's waiting list shows, the
 * count with the limit, results after the draw, and live updates. Uses the fake repositories.
 * Known issues: none.
 */
package com.example.vipers.ui.lottery

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.ProfileRepository
import com.example.vipers.domain.repository.RemoveCampsiteFromLotteryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WaitingListControllerTest {

    private val lotteryId = "hinton-may"

    // registration Mar 25 – Apr 1 2027, booking Apr 2 – Apr 9, as on the O09 mockup
    private val lottery = Lottery(
        id = lotteryId,
        ownerId = "owner-priya",
        campsiteIds = listOf("hinton"),
        nightsDescription = "May 2027 weekends",
        registrationStart = 1_806_000_000_000L,
        registrationEnd = 1_806_600_000_000L,
        bookingStart = 1_806_700_000_000L,
        bookingEnd = 1_807_300_000_000L,
        winnersCount = 2,
        waitlistCapacity = 10,
    )

    /** A time while [lottery]'s registration is open, for joining in tests. */
    private val duringRegistration = lottery.registrationStart + 1_000L

    private val profiles = FakeProfileRepository(
        listOf(
            UserProfile(id = "sam", name = "Sam Patel"),
            UserProfile(id = "aisha", name = "Aisha Khan"),
            UserProfile(id = "liam", name = "Liam Chen"),
        ),
    )

    private fun entry(userId: String, joinedAt: Long, groupSize: Int = 2, status: EntryStatus = EntryStatus.WAITING) =
        LotteryEntry(
            id = LotteryEntry.idFor(lotteryId, userId),
            lotteryId = lotteryId,
            userId = userId,
            groupSize = groupSize,
            joinedAt = joinedAt,
            status = status,
        )

    private fun controllerFor(
        repo: LotteryRepository,
        names: ProfileRepository = profiles,
        currentUserId: String = "owner-priya",
    ) = WaitingListController(repo, names, lotteryId, currentUserId)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun watch_showsEntrantsOldestFirstWithNamesAndGroupSizes() = runTest {
        val repo = FakeLotteryRepository(
            listOf(lottery),
            listOf(entry("aisha", joinedAt = 2_000, groupSize = 4), entry("sam", joinedAt = 1_000, groupSize = 2)),
        )
        val controller = controllerFor(repo)

        assertFalse(controller.loading)
        assertNull(controller.error)
        assertEquals(listOf("sam", "aisha"), controller.entries.map { it.userId })
        assertEquals(listOf(2, 4), controller.entries.map { it.groupSize })
        assertEquals("Sam Patel", controller.names["sam"])
        assertEquals("Aisha Khan", controller.names["aisha"])
    }

    @Test
    fun watch_anEntrantWhoDeletedTheirProfile_showsDeletedUser() = runTest {
        // US 01.08.01: an older entry of someone who has no profile any more
        val repo = FakeLotteryRepository(
            listOf(lottery),
            listOf(
                entry("sam", joinedAt = 1_000),
                entry("gone", joinedAt = 2_000, status = EntryStatus.DECLINED),
            ),
        )
        val controller = controllerFor(repo)

        assertEquals(listOf("sam", "gone"), controller.entries.map { it.userId })
        assertEquals("Deleted user", controller.names["gone"])
        assertEquals("Sam Patel", controller.names["sam"])
    }

    @Test
    fun countLabel_includesTheLimitWhenOneIsSet() = runTest {
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("sam", 1_000), entry("aisha", 2_000)))
        assertEquals("2 of 10 joined", controllerFor(repo).countLabel)
    }

    @Test
    fun countLabel_hasNoLimitWhenCapacityIsUnlimited() = runTest {
        val repo = FakeLotteryRepository(
            listOf(lottery.copy(waitlistCapacity = null)),
            listOf(entry("sam", 1_000)),
        )
        assertEquals("1 joined", controllerFor(repo).countLabel)
    }

    @Test
    fun watch_leavesOutRemovedEntries() = runTest {
        val repo = FakeLotteryRepository(
            listOf(lottery),
            listOf(entry("sam", 1_000), entry("aisha", 2_000, status = EntryStatus.REMOVED)),
        )
        val controller = controllerFor(repo)

        assertEquals(listOf("sam"), controller.entries.map { it.userId })
        assertEquals("1 of 10 joined", controller.countLabel)
    }

    @Test
    fun watch_afterTheDrawKeepsEachEntrantsResult() = runTest {
        val repo = FakeLotteryRepository(
            listOf(lottery.copy(drawnAt = 1_806_650_000_000L)),
            listOf(
                entry("sam", 1_000, status = EntryStatus.WON),
                entry("aisha", 2_000, status = EntryStatus.LOST),
                entry("liam", 3_000, status = EntryStatus.DECLINED),
            ),
        )
        val controller = controllerFor(repo)

        assertTrue(controller.isDrawn)
        assertEquals(
            listOf(EntryStatus.WON, EntryStatus.LOST, EntryStatus.DECLINED),
            controller.entries.map { it.status },
        )
    }

    @Test
    fun isDrawn_isFalseBeforeTheDraw() = runTest {
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("sam", 1_000)))
        assertFalse(controllerFor(repo).isDrawn)
    }

    @Test
    fun watch_addsAnEntrantWhoJoinsWhileTheScreenIsOpen() = runTest {
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("sam", 1_000)))
        val controller = controllerFor(repo)
        assertEquals(1, controller.entries.size)

        repo.joinWaitingList(entry("liam", 5_000, groupSize = 3), now = duringRegistration)

        assertEquals(listOf("sam", "liam"), controller.entries.map { it.userId })
        assertEquals("Liam Chen", controller.names["liam"])
        assertEquals("2 of 10 joined", controller.countLabel)
    }

    @Test
    fun watch_dropsAnEntrantWhoLeavesWhileTheScreenIsOpen() = runTest {
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("sam", 1_000), entry("aisha", 2_000)))
        val controller = controllerFor(repo)

        repo.leaveWaitingList(lotteryId, "aisha")

        assertEquals(listOf("sam"), controller.entries.map { it.userId })
    }

    @Test
    fun watch_showsAStatusChangeWhileTheScreenIsOpen() = runTest {
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("sam", 1_000, status = EntryStatus.WON)))
        val controller = controllerFor(repo)

        repo.updateEntry(entry("sam", 1_000, status = EntryStatus.RESERVED))

        assertEquals(EntryStatus.RESERVED, controller.entries.single().status)
    }

    @Test
    fun watch_showsDeletedUserForAnEntrantWithoutAProfile() = runTest {
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("gone", 1_000)))
        assertEquals("Deleted user", controllerFor(repo).names["gone"])
    }

    @Test
    fun watch_showsUnknownAndKeepsListeningWhenANameLookupFails() = runTest {
        val flakyNames = object : ProfileRepository by profiles {
            override suspend fun getDisplayName(id: String): String =
                if (id == "aisha") throw IllegalStateException("offline") else profiles.getDisplayName(id)
        }
        val repo = FakeLotteryRepository(listOf(lottery), listOf(entry("sam", 1_000), entry("aisha", 2_000)))
        val controller = controllerFor(repo, flakyNames)

        assertNull(controller.error)
        assertEquals("Unknown", controller.names["aisha"])
        assertEquals("Sam Patel", controller.names["sam"])

        // the list is still live after the failed lookup
        repo.joinWaitingList(entry("liam", 5_000), now = duringRegistration)
        assertEquals(listOf("sam", "aisha", "liam"), controller.entries.map { it.userId })
    }

    @Test
    fun watch_showsAnEmptyListWhenNoOneHasJoined() = runTest {
        val controller = controllerFor(FakeLotteryRepository(listOf(lottery)))

        assertFalse(controller.loading)
        assertTrue(controller.entries.isEmpty())
        assertEquals("0 of 10 joined", controller.countLabel)
    }

    @Test
    fun watch_showsAnErrorWhenTheLotteryIsMissing() = runTest {
        val controller = controllerFor(FakeLotteryRepository())

        assertFalse(controller.loading)
        assertEquals("Lottery not found.", controller.error)
    }

    @Test
    fun watch_showsAnErrorWhenTheLotteryIsRemoved() = runTest {
        val repo = FakeLotteryRepository(
            listOf(lottery.copy(removed = true)),
            listOf(entry("sam", 1_000)),
        )
        val controller = controllerFor(repo)

        assertFalse(controller.loading)
        assertNull(controller.lottery)
        assertTrue(controller.entries.isEmpty())
        assertEquals("Lottery not found.", controller.error)
    }

    @Test
    fun watch_showsAnErrorWhenLoadingFails() = runTest {
        val failing = object : LotteryRepository by FakeLotteryRepository(listOf(lottery)) {
            override suspend fun getLottery(id: String): Lottery? = throw IllegalStateException("offline")
        }
        val controller = controllerFor(failing)

        assertFalse(controller.loading)
        assertEquals("Couldn't load the waiting list. Please try again.", controller.error)
    }

    @Test
    fun watch_acceptedCoOwner_seesEntrantsNamesAndHasAccess() = runTest {
        val shared = lottery.copy(
            ownerIds = listOf("owner-priya", "co-owner-dan"),
            campsiteIds = listOf("hinton", "dans-site"),
        )
        val repo = FakeLotteryRepository(
            listOf(shared),
            listOf(entry("sam", joinedAt = 1_000, groupSize = 2)),
        )
        val controller = controllerFor(repo, currentUserId = "co-owner-dan")

        assertFalse(controller.loading)
        assertNull(controller.error)
        assertTrue(controller.hasAccess)
        assertEquals(listOf("sam"), controller.entries.map { it.userId })
        assertEquals("Sam Patel", controller.names["sam"])
    }

    @Test
    fun watch_nonOwnerOrFormerCoOwner_rejectsBeforeObservingEntriesOrResolvingNames() = runTest {
        val shared = lottery.copy(
            ownerIds = listOf("owner-priya"),
            campsiteIds = listOf("hinton"),
        )
        val backing = FakeLotteryRepository(
            listOf(shared),
            listOf(entry("sam", joinedAt = 1_000, groupSize = 2)),
        )
        var observeCalls = 0
        var nameLookupCalls = 0
        val trackingRepo = object : LotteryRepository by backing {
            override fun observeEntries(lotteryId: String): Flow<List<LotteryEntry>> {
                observeCalls++
                return backing.observeEntries(lotteryId)
            }
        }
        val trackingProfiles = object : ProfileRepository by profiles {
            override suspend fun getDisplayName(id: String): String {
                nameLookupCalls++
                return profiles.getDisplayName(id)
            }
        }

        val controller = controllerFor(trackingRepo, trackingProfiles, currentUserId = "former-co-owner")

        assertFalse(controller.loading)
        assertFalse(controller.hasAccess)
        assertNull(controller.lottery)
        assertTrue(controller.entries.isEmpty())
        assertTrue(controller.names.isEmpty())
        assertEquals("You do not have permission to view this waiting list.", controller.error)
        assertEquals(0, observeCalls)
        assertEquals(0, nameLookupCalls)
    }

    @Test
    fun reload_afterCoOwnerLosesOwnership_clearsEntriesNamesAndStopsListening() = runTest {
        val campsites = FakeCampsiteRepository(
            listOf(
                Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton"),
                Campsite(id = "dans-site", ownerId = "co-owner-dan", name = "Dan's Site"),
            ),
        )
        val shared = lottery.copy(
            ownerIds = listOf("owner-priya", "co-owner-dan"),
            campsiteIds = listOf("hinton", "dans-site"),
        )
        val repo = FakeLotteryRepository(
            initialLotteries = listOf(shared),
            initialEntries = listOf(entry("sam", joinedAt = 1_000)),
            campsiteRepository = campsites,
        )

        val controller = controllerFor(repo, currentUserId = "co-owner-dan")
        assertTrue(controller.hasAccess)
        assertEquals(listOf("sam"), controller.entries.map { it.userId })
        assertEquals("Sam Patel", controller.names["sam"])

        // Co-owner loses access when their last campsite leaves the lottery
        assertEquals(
            RemoveCampsiteFromLotteryResult.Removed,
            repo.removeCampsiteFromLottery(lotteryId, "dans-site", "co-owner-dan", now = duringRegistration),
        )

        controller.reload()

        assertFalse(controller.hasAccess)
        assertNull(controller.lottery)
        assertTrue(controller.entries.isEmpty())
        assertTrue(controller.names.isEmpty())
        assertEquals("You do not have permission to view this waiting list.", controller.error)

        // Subsequent entrant join must not repopulate the cleared waiting list
        repo.joinWaitingList(entry("liam", joinedAt = 5_000), now = duringRegistration)
        assertTrue(controller.entries.isEmpty())
        assertTrue(controller.names.isEmpty())
    }

    @Test
    fun watch_whenCoOwnerOwnershipRevokedWhileOpen_cancelsEntriesAndClearsWithoutRestartingOnJoin() = runTest {
        val campsites = FakeCampsiteRepository(
            listOf(
                Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton"),
                Campsite(id = "dans-site", ownerId = "co-owner-dan", name = "Dan's Site"),
            ),
        )
        val shared = lottery.copy(
            ownerIds = listOf("owner-priya", "co-owner-dan"),
            campsiteIds = listOf("hinton", "dans-site"),
        )
        val backing = FakeLotteryRepository(
            initialLotteries = listOf(shared),
            initialEntries = listOf(entry("sam", joinedAt = 1_000)),
            campsiteRepository = campsites,
        )
        var observeEntriesCalls = 0
        var entriesSubscriptionCancelled = false
        var nameLookupCallsForAisha = 0
        val trackingRepo = object : LotteryRepository by backing {
            override fun observeEntries(lotteryId: String): Flow<List<LotteryEntry>> {
                observeEntriesCalls++
                return backing.observeEntries(lotteryId).onCompletion {
                    entriesSubscriptionCancelled = true
                }
            }
        }
        val trackingProfiles = object : ProfileRepository by profiles {
            override suspend fun getDisplayName(id: String): String {
                if (id == "aisha") nameLookupCallsForAisha++
                return profiles.getDisplayName(id)
            }
        }

        val controller = controllerFor(trackingRepo, trackingProfiles, currentUserId = "co-owner-dan")
        assertTrue(controller.hasAccess)
        assertEquals(listOf("sam"), controller.entries.map { it.userId })
        assertEquals("Sam Patel", controller.names["sam"])
        assertEquals(1, observeEntriesCalls)

        // Ordinary entrant join updates the lottery doc but must NOT restart observeEntries
        backing.joinWaitingList(entry("liam", joinedAt = 2_000), now = duringRegistration)
        assertEquals(listOf("sam", "liam"), controller.entries.map { it.userId })
        assertEquals("Liam Chen", controller.names["liam"])
        assertEquals(1, observeEntriesCalls)
        assertFalse(entriesSubscriptionCancelled)

        // Ownership revoked while screen stays open, without reloading or modifying any entry
        assertEquals(
            RemoveCampsiteFromLotteryResult.Removed,
            backing.removeCampsiteFromLottery(lotteryId, "dans-site", "co-owner-dan", now = duringRegistration),
        )

        assertTrue(entriesSubscriptionCancelled)
        assertFalse(controller.hasAccess)
        assertNull(controller.lottery)
        assertTrue(controller.entries.isEmpty())
        assertTrue(controller.names.isEmpty())
        assertEquals("You do not have permission to view this waiting list.", controller.error)

        // Subsequent entrant join must not repopulate the list or resolve entrant names
        backing.joinWaitingList(entry("aisha", joinedAt = 3_000), now = duringRegistration)
        assertTrue(controller.entries.isEmpty())
        assertTrue(controller.names.isEmpty())
        assertEquals(0, nameLookupCallsForAisha)
    }

    @Test
    fun watch_whenCreatorAccessRevokedWhileOpen_revokesCreatorWhileCoOwnerRetainsAccess() = runTest {
        val shared = lottery.copy(
            ownerIds = listOf("owner-priya", "co-owner-dan"),
            campsiteIds = listOf("hinton", "dans-site"),
            drawnAt = 1_806_650_000_000L,
        )
        val backing = FakeLotteryRepository(
            initialLotteries = listOf(shared),
            initialEntries = listOf(entry("sam", joinedAt = 1_000, status = EntryStatus.WON)),
        )
        var creatorSubscriptionsCancelled = false
        val trackingRepo = object : LotteryRepository by backing {
            override fun observeEntries(lotteryId: String): Flow<List<LotteryEntry>> =
                backing.observeEntries(lotteryId).onCompletion {
                    creatorSubscriptionsCancelled = true
                }
        }
        val creatorController = controllerFor(trackingRepo, currentUserId = "owner-priya")
        val coOwnerController = controllerFor(backing, currentUserId = "co-owner-dan")
        assertTrue(creatorController.hasAccess)
        assertTrue(coOwnerController.hasAccess)

        backing.revokeCreatorAccess(lotteryId, "owner-priya")

        assertTrue(creatorSubscriptionsCancelled)
        assertFalse(creatorController.hasAccess)
        assertNull(creatorController.lottery)
        assertTrue(creatorController.entries.isEmpty())
        assertEquals("You do not have permission to view this waiting list.", creatorController.error)

        assertTrue(coOwnerController.hasAccess)
        assertEquals(listOf("sam"), coOwnerController.entries.map { it.userId })
        assertEquals("Sam Patel", coOwnerController.names["sam"])
    }
}
