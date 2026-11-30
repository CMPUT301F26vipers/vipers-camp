/*
 * CampsiteDetailsControllerTest.kt
 * Unit tests for CampsiteDetailsController (US 01.01.05, US 01.01.06, US 01.13.02, US 03.09.01,
 * US 03.10.01): loading a campsite for an entrant, finding the lottery they can join,
 * waitlist eligibility, campsite reviews, and admin rating/review removal.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeRatingRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.Rating
import com.example.vipers.domain.model.Region
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.RatingRepository
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CampsiteDetailsControllerTest {

    /** A date and time in Edmonton, in milliseconds. */
    private fun at(text: String): Long =
        LocalDateTime.parse(text).atZone(ZoneId.of("America/Edmonton")).toInstant().toEpochMilli()

    // the tests run as if it is noon on April 28, 2027
    private val now = at("2027-04-28T12:00")

    // the Hinton campsite from scenario 2 in the project description
    private val hinton = Campsite(
        id = "hinton",
        ownerId = "owner-priya",
        name = "Hinton Ridge Campground",
        address = "Hinton, AB",
        region = Region.HINTON,
        description = "Outdoor cookhouse and an on-site tennis court.",
        maxOccupancy = 8,
        tags = listOf("Cookhouse", "Tennis court"),
        pricePerNightCents = 6500,
    )
    private val removed =
        Campsite(id = "old", name = "Hinton Old Mill", address = "Hinton, AB", removed = true)

    /** A lottery for [campsiteId] whose registration runs from [start] to [end]. */
    private fun lottery(
        id: String,
        start: String,
        end: String,
        campsiteId: String = "hinton",
    ) = Lottery(
        id = id,
        campsiteIds = listOf(campsiteId),
        nightsDescription = "May 2027 weekends",
        registrationStart = at(start),
        registrationEnd = at(end),
        bookingStart = at("2027-05-12T00:00"),
        bookingEnd = at("2027-05-31T23:59"),
    )

    private fun loadedController(
        campsiteId: String = "hinton",
        lotteries: List<Lottery> = emptyList(),
        currentUserId: String = "",
        entries: List<LotteryEntry> = emptyList(),
    ): CampsiteDetailsController = runBlocking {
        val controller = CampsiteDetailsController(
            FakeCampsiteRepository(listOf(hinton, removed)),
            FakeLotteryRepository(lotteries, entries),
            campsiteId,
            currentUserId,
        )
        controller.fetchData(now)
        controller
    }

    @Test
    fun fetchData_loadsTheCampsite() {
        val controller = loadedController()
        assertEquals(hinton, controller.campsite)
        assertFalse(controller.loading)
        assertNull(controller.error)
    }

    @Test
    fun fetchData_findsTheLotteryWithOpenRegistration() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00")
        val upcoming = lottery("upcoming", "2027-05-05T09:00", "2027-05-10T15:00")
        val controller = loadedController(lotteries = listOf(upcoming, open))
        assertEquals("open", controller.activeLottery?.id)
    }

    @Test
    fun fetchData_picksTheOneClosingFirstWhenSeveralAreOpen() {
        val later = lottery("later", "2027-04-20T09:00", "2027-05-08T15:00")
        val sooner = lottery("sooner", "2027-04-25T09:00", "2027-05-01T15:00")
        val controller = loadedController(lotteries = listOf(later, sooner))
        assertEquals("sooner", controller.activeLottery?.id)
    }

    @Test
    fun fetchData_hasNoActiveLotteryWhenNoneIsOpen() {
        val upcoming = lottery("upcoming", "2027-05-05T09:00", "2027-05-10T15:00")
        val closed = lottery("closed", "2027-04-01T09:00", "2027-04-10T15:00")
        val controller = loadedController(lotteries = listOf(upcoming, closed))
        assertNull(controller.activeLottery)
    }

    @Test
    fun fetchData_ignoresOtherCampsitesLotteries() {
        val elsewhere =
            lottery("banff", "2027-04-20T09:00", "2027-05-01T15:00", campsiteId = "banff")
        val controller = loadedController(lotteries = listOf(elsewhere))
        assertNull(controller.activeLottery)
    }

    @Test
    fun fetchData_treatsARemovedCampsiteAsNotFound() {
        val controller = loadedController(campsiteId = "old")
        assertNull(controller.campsite)
        assertNull(controller.error)
    }

    @Test
    fun fetchData_leavesCampsiteEmptyWhenNotFound() {
        val controller = loadedController(campsiteId = "missing")
        assertNull(controller.campsite)
        assertNull(controller.activeLottery)
        assertNull(controller.error)
    }

    @Test
    fun fetchData_setsErrorWhenTheRepositoryFails() = runBlocking {
        // a repository that always fails, like Firestore when the phone is offline
        val failing = object : CampsiteRepository by FakeCampsiteRepository() {
            override suspend fun getCampsite(id: String): Campsite? = throw Exception("offline")
        }
        val controller = CampsiteDetailsController(failing, FakeLotteryRepository(), "hinton")
        controller.fetchData(now)
        assertEquals("Unable to load details.", controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun fetchData_doesNotSetErrorWhenCancelled() = runBlocking {
        // a repository that never answers, so the load is still running when it's cancelled
        val slow = object : CampsiteRepository by FakeCampsiteRepository() {
            override suspend fun getCampsite(id: String): Campsite? = awaitCancellation()
        }
        val controller = CampsiteDetailsController(slow, FakeLotteryRepository(), "hinton")
        val load = launch { controller.fetchData(now) }
        yield() // let the load start
        load.cancelAndJoin()
        assertNull(controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun spotsLeft_withCapacityAndWaitingEntrants_calculatesRemainingSpots() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            waitlistCapacity = 10,
            waitingUserIds = listOf("user-1", "user-2", "user-3"),
        )
        val controller = loadedController(lotteries = listOf(open))
        assertEquals(7, controller.spotsLeft)
    }

    @Test
    fun spotsLeft_whenCapacityIsUnlimited_returnsNull() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            waitlistCapacity = null,
            waitingUserIds = listOf("user-1", "user-2"),
        )
        val controller = loadedController(lotteries = listOf(open))
        assertNull(controller.spotsLeft)
    }

    @Test
    fun spotsLeft_whenWaitingListAtOrOverCapacity_returnsZero() {
        val full = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            waitlistCapacity = 5,
            waitingUserIds = listOf("u1", "u2", "u3", "u4", "u5"),
        )
        val controller = loadedController(lotteries = listOf(full))
        assertEquals(0, controller.spotsLeft)

        val overCapacity = full.copy(
            waitingUserIds = listOf("u1", "u2", "u3", "u4", "u5", "u6"),
        )
        val overController = loadedController(lotteries = listOf(overCapacity))
        assertEquals(0, overController.spotsLeft)
    }

    @Test
    fun canJoin_whenEntrantWithOpenLottery_returnsTrue() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00")
        val controller = loadedController(
            lotteries = listOf(open),
            currentUserId = "entrant-1",
        )
        assertTrue(controller.canJoin)
        assertFalse(controller.isOwner)
        assertFalse(controller.isJoined)
        assertFalse(controller.isFull)
    }

    @Test
    fun canJoin_whenUserIsCampsiteOwner_returnsFalse() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00")
        val controller = loadedController(
            lotteries = listOf(open),
            currentUserId = "owner-priya",
        )
        assertFalse(controller.canJoin)
        assertTrue(controller.isOwner)
    }

    @Test
    fun canJoin_whenUserIsLotteryOwner_returnsFalse() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            ownerId = "custom-lottery-owner"
        )
        val controller = loadedController(
            lotteries = listOf(open),
            currentUserId = "custom-lottery-owner",
        )
        assertFalse(controller.canJoin)
        assertTrue(controller.isOwner)
    }

    @Test
    fun canJoin_whenUserIsAlreadyJoinedViaEntry_returnsFalse() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00")
        val entry = LotteryEntry(
            id = "open_entrant-1",
            lotteryId = "open",
            userId = "entrant-1",
            status = EntryStatus.WAITING,
        )
        val controller = loadedController(
            lotteries = listOf(open),
            currentUserId = "entrant-1",
            entries = listOf(entry),
        )
        assertFalse(controller.canJoin)
        assertTrue(controller.isJoined)
        assertEquals(entry, controller.userEntry)
    }

    @Test
    fun canJoin_whenUserIsAlreadyJoinedViaWaitingUserIds_returnsFalse() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            waitingUserIds = listOf("entrant-1", "entrant-2"),
        )
        val controller = loadedController(
            lotteries = listOf(open),
            currentUserId = "entrant-1",
        )
        assertFalse(controller.canJoin)
        assertTrue(controller.isJoined)
    }

    @Test
    fun canJoin_whenWaitlistIsFull_returnsFalse() {
        val full = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            waitlistCapacity = 2,
            waitingUserIds = listOf("u1", "u2"),
        )
        val controller = loadedController(
            lotteries = listOf(full),
            currentUserId = "entrant-new",
        )
        assertFalse(controller.canJoin)
        assertTrue(controller.isFull)
    }

    @Test
    fun canJoin_whenNoActiveLottery_returnsFalse() {
        val controller = loadedController(
            lotteries = emptyList(),
            currentUserId = "entrant-1",
        )
        assertFalse(controller.canJoin)
        assertNull(controller.activeLottery)
    }

    @Test
    fun fetchData_whenEntrantHasWonEntryAfterDraw_selectsDrawnLotteryAndWonEntry() {
        val drawn = lottery("drawn", "2027-04-01T09:00", "2027-04-10T15:00").copy(
            drawnAt = at("2027-04-11T10:00"),
            bookingStart = at("2027-04-12T00:00"),
            bookingEnd = at("2027-05-31T23:59"),
        )
        val entry = LotteryEntry(
            id = "drawn_winner-1",
            lotteryId = "drawn",
            userId = "winner-1",
            status = EntryStatus.WON,
        )
        val controller = loadedController(
            lotteries = listOf(drawn),
            currentUserId = "winner-1",
            entries = listOf(entry),
        )
        assertEquals("drawn", controller.activeLottery?.id)
        assertEquals(entry, controller.userEntry)
        assertEquals(EntryStatus.WON, controller.userEntry?.status)
        assertFalse(controller.canJoin)
        assertFalse(controller.isJoined)
    }

    @Test
    fun fetchData_whenEntrantHasLostEntryAfterDraw_selectsDrawnLotteryAndLostEntry() {
        val drawn = lottery("drawn", "2027-04-01T09:00", "2027-04-10T15:00").copy(
            drawnAt = at("2027-04-11T10:00"),
            bookingStart = at("2027-04-12T00:00"),
            bookingEnd = at("2027-05-31T23:59"),
        )
        val entry = LotteryEntry(
            id = "drawn_loser-1",
            lotteryId = "drawn",
            userId = "loser-1",
            status = EntryStatus.LOST,
        )
        val controller = loadedController(
            lotteries = listOf(drawn),
            currentUserId = "loser-1",
            entries = listOf(entry),
        )
        assertEquals("drawn", controller.activeLottery?.id)
        assertEquals(entry, controller.userEntry)
        assertEquals(EntryStatus.LOST, controller.userEntry?.status)
        assertFalse(controller.canJoin)
        assertFalse(controller.isJoined)
    }

    @Test
    fun fetchData_whenEntrantHasActiveWinningOffer_prioritizesWinOverNewOpenLottery() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00")
        val drawn = lottery("drawn", "2027-04-01T09:00", "2027-04-10T15:00").copy(
            drawnAt = at("2027-04-11T10:00"),
            bookingStart = at("2027-04-12T00:00"),
            bookingEnd = at("2027-05-31T23:59"),
        )
        val winEntry = LotteryEntry(
            id = "drawn_winner-1",
            lotteryId = "drawn",
            userId = "winner-1",
            status = EntryStatus.WON,
        )
        val controller = loadedController(
            lotteries = listOf(open, drawn),
            currentUserId = "winner-1",
            entries = listOf(winEntry),
        )
        assertEquals("drawn", controller.activeLottery?.id)
        assertEquals(winEntry, controller.userEntry)
        assertEquals(EntryStatus.WON, controller.userEntry?.status)
        assertFalse(controller.canJoin)
    }

    @Test
    fun fetchData_whenEntrantHasExpiredWinningOffer_doesNotPrioritizeOverNewOpenLottery() {
        val open = lottery("open", "2027-04-20T09:00", "2027-05-01T15:00")
        val expiredDrawn = lottery("expired-drawn", "2027-03-01T09:00", "2027-03-10T15:00").copy(
            drawnAt = at("2027-03-11T10:00"),
            bookingStart = at("2027-03-12T00:00"),
            bookingEnd = at("2027-04-01T23:59"), // now is April 28, 2027
        )
        val expiredEntry = LotteryEntry(
            id = "expired-drawn_winner-1",
            lotteryId = "expired-drawn",
            userId = "winner-1",
            status = EntryStatus.WON,
        )
        val controller = loadedController(
            lotteries = listOf(open, expiredDrawn),
            currentUserId = "winner-1",
            entries = listOf(expiredEntry),
        )
        assertEquals("open", controller.activeLottery?.id)
        assertNull(controller.userEntry)
        assertTrue(controller.canJoin)
    }

    @Test
    fun fetchData_whenUserIsAcceptedCoOwnerOnActiveLottery_treatsUserAsOwnerAndBlocksJoin() {
        val shared = lottery("shared", "2027-04-20T09:00", "2027-05-01T15:00").copy(
            ownerId = "owner-priya",
            ownerIds = listOf("owner-priya", "co-owner-dan"),
            campsiteIds = listOf("hinton", "dans-site"),
        )
        val controller = loadedController(
            campsiteId = "hinton",
            lotteries = listOf(shared),
            currentUserId = "co-owner-dan",
        )
        assertTrue(controller.isOwner)
        assertFalse(controller.canJoin)
    }

    @Test
    fun fetchData_exposesOtherOpenLotteriesWhilePreservingPrimaryAndActiveWin() {
        val early = lottery("early", "2027-04-20T09:00", "2027-05-01T15:00")
        val shared = lottery("shared", "2027-04-22T09:00", "2027-05-08T15:00").copy(
            ownerId = "owner-dan",
            ownerIds = listOf("owner-dan", "owner-priya"),
            campsiteIds = listOf("dans-site", "hinton"),
        )
        val controller = loadedController(
            lotteries = listOf(shared, early),
            currentUserId = "entrant-1",
        )
        assertEquals("early", controller.activeLottery?.id)
        assertEquals(listOf("shared"), controller.otherOpenLotteries.map { it.id })

        val activeWon = lottery("won-lot", "2027-04-01T09:00", "2027-04-10T15:00").copy(
            drawnAt = at("2027-04-11T10:00"),
            bookingStart = at("2027-04-12T00:00"),
            bookingEnd = at("2027-05-20T23:59"),
        )
        val wonEntry = LotteryEntry(
            id = "won-lot_entrant-1",
            lotteryId = "won-lot",
            userId = "entrant-1",
            status = EntryStatus.WON,
        )
        val withWin = loadedController(
            lotteries = listOf(shared, early, activeWon),
            currentUserId = "entrant-1",
            entries = listOf(wonEntry),
        )
        assertEquals("won-lot", withWin.activeLottery?.id)
        assertEquals(EntryStatus.WON, withWin.userEntry?.status)
        assertEquals(listOf("early", "shared"), withWin.otherOpenLotteries.map { it.id })
    }

    @Test
    fun fetchData_loadsRatingsForCampsite() = runBlocking {
        val r1 = Rating(id = "hinton_user1", campsiteId = "hinton", userId = "user1", stars = 4)
        val r2 = Rating(id = "hinton_user2", campsiteId = "hinton", userId = "user2", stars = 5)
        val ratingRepo = FakeRatingRepository(initial = listOf(r1, r2))
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "user1", name = "Alice"),
                UserProfile(id = "user2", name = "Bob"),
            )
        )
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        controller.fetchData(now)

        assertEquals(2, controller.ratings.size)
        assertEquals("user1", controller.ratings[0].userId)
        assertEquals("Alice", controller.ratings[0].authorName)
        assertEquals(4, controller.ratings[0].stars)
        assertEquals("user2", controller.ratings[1].userId)
        assertEquals("Bob", controller.ratings[1].authorName)
        assertEquals(5, controller.ratings[1].stars)
    }

    @Test
    fun fetchRemoveRating_success_removesRatingAndUpdatesCampsiteStats() = runBlocking {
        val campsiteWithRatings = hinton.copy(ratingSum = 9, ratingCount = 2)
        val campsiteRepo = FakeCampsiteRepository(listOf(campsiteWithRatings))
        val r1 = Rating(id = "hinton_user1", campsiteId = "hinton", userId = "user1", stars = 4)
        val r2 = Rating(id = "hinton_user2", campsiteId = "hinton", userId = "user2", stars = 5)
        val ratingRepo = FakeRatingRepository(
            campsiteRepository = campsiteRepo,
            initial = listOf(r1, r2),
        )
        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = ratingRepo,
        )

        controller.fetchData(now)
        assertEquals(2, controller.ratings.size)

        val removed = controller.fetchRemoveRating("user1")
        assertTrue(removed)
        assertFalse(controller.isRemovingRating)
        assertNull(controller.removeRatingError)

        // Local ratings list is updated
        assertEquals(1, controller.ratings.size)
        assertEquals("user2", controller.ratings[0].userId)

        // Campsite rating totals updated in transaction
        assertEquals(5, controller.campsite?.ratingSum)
        assertEquals(1, controller.campsite?.ratingCount)
        assertEquals(5.0, controller.campsite?.averageRating() ?: 0.0, 0.001)
    }

    @Test
    fun fetchRemoveRating_failure_setsError() = runBlocking {
        val failingRatingRepo = object : RatingRepository by FakeRatingRepository() {
            override suspend fun removeRating(campsiteId: String, userId: String): Boolean {
                throw RuntimeException("Network failed")
            }
        }
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = failingRatingRepo,
        )

        val success = controller.fetchRemoveRating("user1")
        assertFalse(success)
        assertFalse(controller.isRemovingRating)
        assertEquals(
            "Couldn't remove rating. Check your connection and try again.",
            controller.removeRatingError,
        )
    }

    @Test
    fun fetchData_loadsReviews_sortedNewestFirst() = runBlocking {
        val r1 = Rating(
            id = "hinton_user1",
            campsiteId = "hinton",
            userId = "user1",
            stars = 4,
            reviewText = "Older review",
            createdAt = 1000L,
        )
        val r2 = Rating(
            id = "hinton_user2",
            campsiteId = "hinton",
            userId = "user2",
            stars = 5,
            reviewText = "Newer review",
            createdAt = 2000L,
        )
        val ratingRepo = FakeRatingRepository(initial = listOf(r1, r2))
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "user1", name = "Alice"),
                UserProfile(id = "user2", name = "Bob"),
            )
        )
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        controller.fetchData(now)

        assertEquals(2, controller.reviews.size)
        // Newest first
        assertEquals("Newer review", controller.reviews[0].reviewText)
        assertEquals("Bob", controller.reviews[0].authorName)
        assertEquals(5, controller.reviews[0].stars)
        assertEquals(2000L, controller.reviews[0].createdAt)

        assertEquals("Older review", controller.reviews[1].reviewText)
        assertEquals("Alice", controller.reviews[1].authorName)
    }

    @Test
    fun fetchData_excludesRemovedReviewsAndRatingsWithoutText() = runBlocking {
        val valid = Rating(
            id = "hinton_user1",
            campsiteId = "hinton",
            userId = "user1",
            stars = 5,
            reviewText = "A wonderful campsite!",
            createdAt = 1000L,
            reviewRemoved = false,
        )
        val removedReview = Rating(
            id = "hinton_user2",
            campsiteId = "hinton",
            userId = "user2",
            stars = 1,
            reviewText = "Violated terms review",
            createdAt = 2000L,
            reviewRemoved = true,
        )
        val ratingOnlyNoText = Rating(
            id = "hinton_user3",
            campsiteId = "hinton",
            userId = "user3",
            stars = 4,
            reviewText = null,
            createdAt = 3000L,
            reviewRemoved = false,
        )
        val blankTextReview = Rating(
            id = "hinton_user4",
            campsiteId = "hinton",
            userId = "user4",
            stars = 3,
            reviewText = "   ",
            createdAt = 4000L,
            reviewRemoved = false,
        )
        val removedRating = Rating(
            id = "hinton_user5",
            campsiteId = "hinton",
            userId = "user5",
            stars = 5,
            reviewText = "Review on removed rating",
            createdAt = 5000L,
            ratingRemoved = true,
        )
        val ratingRepo = FakeRatingRepository(
            initial = listOf(valid, removedReview, ratingOnlyNoText, blankTextReview, removedRating)
        )
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = ratingRepo,
        )

        controller.fetchData(now)

        assertEquals(1, controller.reviews.size)
        assertEquals("A wonderful campsite!", controller.reviews[0].reviewText)
        assertEquals(5, controller.reviews[0].stars)
    }

    @Test
    fun fetchData_resolvesAuthorDisplayNameViaProfileRepository() = runBlocking {
        val rating = Rating(
            id = "hinton_user-charlie",
            campsiteId = "hinton",
            userId = "user-charlie",
            stars = 5,
            reviewText = "Peaceful retreat.",
            createdAt = 5000L,
        )
        val ratingRepo = FakeRatingRepository(initial = listOf(rating))
        val profileRepo = FakeProfileRepository(
            listOf(UserProfile(id = "user-charlie", name = "Charlie Brown"))
        )
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        controller.fetchData(now)

        assertEquals(1, controller.reviews.size)
        assertEquals("Charlie Brown", controller.reviews[0].authorName)
    }

    @Test
    fun fetchRemoveReview_success_removesReviewFromReviewsList() = runBlocking {
        val rating = Rating(
            id = "hinton_user-1",
            campsiteId = "hinton",
            userId = "user-1",
            stars = 4,
            reviewText = "Inappropriate review text",
            createdAt = 1000L,
        )
        val ratingRepo = FakeRatingRepository(initial = listOf(rating))
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = ratingRepo,
        )

        controller.fetchData(now)
        assertEquals(1, controller.reviews.size)

        val success = controller.fetchRemoveReview("user-1")

        assertTrue(success)
        assertEquals(0, controller.reviews.size)
        assertFalse(controller.isRemovingReview)
        assertNull(controller.removeReviewError)

        val stored = ratingRepo.getRating("hinton", "user-1")
        assertTrue(stored?.reviewRemoved == true)
    }

    @Test
    fun fetchRemoveReview_failure_setsError() = runBlocking {
        val controller = CampsiteDetailsController(
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = "hinton",
            ratingRepository = FakeRatingRepository(),
        )

        val success = controller.fetchRemoveReview("nonexistent-user")

        assertFalse(success)
        assertEquals("Couldn't remove review. Try again.", controller.removeReviewError)
        assertFalse(controller.isRemovingReview)
    }

    @Test
    fun fetchData_whenRatingRepositoryThrows_keepsCampsiteAndLeavesReviewsEmpty() =
        runBlocking {
            val failingRatingRepo = object : RatingRepository by FakeRatingRepository() {
                override suspend fun getRatingsForCampsite(
                    campsiteId: String,
                    includeRemoved: Boolean,
                ): List<Rating> {
                    throw RuntimeException("Rating load failed")
                }
            }
            val controller = CampsiteDetailsController(
                campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
                lotteryRepository = FakeLotteryRepository(),
                campsiteId = "hinton",
                ratingRepository = failingRatingRepo,
            )

            controller.fetchData(now)

            assertNull(controller.error)
            assertEquals(hinton, controller.campsite)
            assertTrue(controller.reviews.isEmpty())
        }
}
