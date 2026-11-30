/*
 * ViewCampsiteDetailsTest.kt
 * Intent tests for US 01.01.05 and US 01.01.06: an entrant taps a search result on Home and sees
 * the campsite's details and active lottery (mockups E05, E05b), and accesses the Join Waiting List
 * workflow directly from Campsite Details. Uses the fake repositories, so it doesn't touch Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vipers.AppContainer
import com.example.vipers.CampApp
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeMessageRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.Region
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.ui.navigation.AppNavigation
import com.example.vipers.ui.theme.VipersTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ViewCampsiteDetailsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // the Hinton campsite from scenario 2 in the project description; 46 stars over 10 ratings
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
        rules = "Quiet hours after 10 PM",
        cancellationPolicy = "Free up to 7 days before",
        ratingSum = 46,
        ratingCount = 10,
    )
    private val banff = Campsite(
        id = "banff", name = "Bow River Sites", address = "Banff, AB", region = Region.BANFF,
        maxOccupancy = 4,
    )

    // Home checks the lotteries against the real clock, so the periods are set around today
    private val now = System.currentTimeMillis()
    private val day = 24 * 60 * 60 * 1000L

    // registration opened 2 days ago and closes in 3 days
    private val openLottery = Lottery(
        id = "may", campsiteIds = listOf("hinton"), nightsDescription = "May 2027 weekends",
        registrationStart = now - 2 * day, registrationEnd = now + 3 * day,
        bookingStart = now + 5 * day, bookingEnd = now + 30 * day,
    )

    /** Shows Campsite Details for [campsiteId], loading from [campsites] and [lotteries]. */
    private fun openScreen(
        campsites: List<Campsite> = listOf(hinton),
        lotteries: List<Lottery> = emptyList(),
        campsiteId: String = "hinton",
        currentUserId: String = "test-device",
        entries: List<LotteryEntry> = emptyList(),
        onJoinClick: (String) -> Unit = {},
    ) {
        val controller = CampsiteDetailsController(
            FakeCampsiteRepository(campsites),
            FakeLotteryRepository(lotteries, entries),
            campsiteId,
            currentUserId,
        )
        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = campsiteId,
                    onBack = {},
                    onJoinClick = onJoinClick,
                    controller = controller,
                )
            }
        }
    }

    private fun assertShown(text: String) =
        composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()

    private fun assertNotShown(text: String) =
        composeRule.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test
    fun tappingAResultOpensItsDetailsAndBackKeepsTheSearch() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            as CampApp
        app.container = AppContainer(
            deviceId = "test-device",
            profileRepository = FakeProfileRepository(
                listOf(UserProfile(id = "test-device", name = "Sam Patel")),
            ),
            campsiteRepository = FakeCampsiteRepository(listOf(hinton, banff)),
            lotteryRepository = FakeLotteryRepository(listOf(openLottery)),
            reservationRepository = FakeReservationRepository(),
            messageRepository = FakeMessageRepository(),
            notificationRepository = FakeNotificationRepository(),
            imageRepository = FakeImageRepository(),
        )
        composeRule.setContent {
            VipersTheme { AppNavigation(isAdmin = false, onLoadDemoData = {}) }
        }

        composeRule.onNodeWithTag("search_field").performTextInput("Hinton")
        composeRule.onNodeWithText("Hinton Ridge Campground").performClick()
        composeRule.onNodeWithText("Campsite").assertIsDisplayed()
        assertShown("Hinton, AB · Up to 8 guests · $65 / night")

        composeRule.onNodeWithContentDescription("Back").performClick()
        // back on Home with the same search: only the Hinton result
        composeRule.onNodeWithTag("search_field").assert(hasText("Hinton"))
        composeRule.onNodeWithText("Hinton Ridge Campground").assertIsDisplayed()
        composeRule.onNodeWithText("Bow River Sites").assertDoesNotExist()
    }

    @Test
    fun screenShowsAllTheCampsitesDetails() {
        openScreen()
        assertShown("Hinton Ridge Campground")
        assertShown("Hinton, AB · Up to 8 guests · $65 / night")
        assertShown("★ 4.6 (10)")
        assertShown("Outdoor cookhouse and an on-site tennis court.")
        assertShown("Cookhouse")
        assertShown("Tennis court")
        assertShown("Region: Hinton")
        assertShown("Rules: Quiet hours after 10 PM")
        assertShown("Cancellation: Free up to 7 days before")
    }

    @Test
    fun emptyOptionalFieldsAreHiddenWithoutErrors() {
        val bare = hinton.copy(
            description = "", tags = emptyList(), rules = "", cancellationPolicy = "",
            ratingSum = 0, ratingCount = 0,
        )
        openScreen(campsites = listOf(bare))
        assertShown("Hinton Ridge Campground")
        assertShown("No ratings yet")
        assertNotShown("Rules:")
        assertNotShown("Cancellation:")
        assertNotShown("Cookhouse")
    }

    @Test
    fun activeLotteryShowsItsRegistrationDeadline() {
        openScreen(lotteries = listOf(openLottery))
        assertShown("Lottery open until ${formatDate(openLottery.registrationEnd)}")
        assertShown("Available: May 2027 weekends")
    }

    @Test
    fun activeLotteryWithCapacityShowsSpotsRemaining() {
        val lotteryWithCapacity = openLottery.copy(
            waitlistCapacity = 20,
            waitingUserIds = listOf("u1", "u2", "u3", "u4", "u5", "u6"),
        )
        openScreen(lotteries = listOf(lotteryWithCapacity))
        assertShown("Lottery open until ${formatDate(openLottery.registrationEnd)} · 14 spots left")
        assertShown("Available: May 2027 weekends")
    }

    @Test
    fun activeLotteryWithOneSpotRemainingShowsSingularText() {
        val oneSpotLottery = openLottery.copy(
            waitlistCapacity = 3,
            waitingUserIds = listOf("u1", "u2"),
        )
        openScreen(lotteries = listOf(oneSpotLottery))
        assertShown("Lottery open until ${formatDate(openLottery.registrationEnd)} · 1 spot left")
    }

    @Test
    fun activeLotteryAtCapacityShowsZeroSpotsLeft() {
        val fullLottery = openLottery.copy(
            waitlistCapacity = 2,
            waitingUserIds = listOf("u1", "u2"),
        )
        openScreen(lotteries = listOf(fullLottery))
        assertShown("Lottery open until ${formatDate(openLottery.registrationEnd)} · 0 spots left")
    }

    @Test
    fun campsiteWithoutAnOpenLotterySaysNoActiveLottery() {
        // registration only starts next week, so entrants can't join yet
        val upcoming = openLottery.copy(
            registrationStart = now + 7 * day, registrationEnd = now + 12 * day,
            bookingStart = now + 14 * day, bookingEnd = now + 40 * day,
        )
        openScreen(lotteries = listOf(upcoming))
        assertShown("No active lottery")
        assertNotShown("Lottery open until")
    }

    @Test
    fun campsiteSavedFromTheAddFormShowsCorrectly() {
        // what the Add Campsite form saves when the optional rules and policy are left empty
        val fromForm = Campsite(
            id = "new", ownerId = "owner-daniel", name = "Kananaskis Lakes Sites",
            address = "Kananaskis Trail, AB", region = Region.KANANASKIS, maxOccupancy = 6,
            description = "Mountain views and hiking trails.", tags = listOf("Hiking", "Playground"),
            pricePerNightCents = 4000,
        )
        openScreen(campsites = listOf(fromForm), campsiteId = "new")
        assertShown("Kananaskis Lakes Sites")
        assertShown("Kananaskis Trail, AB · Up to 6 guests · $40 / night")
        assertShown("Region: Kananaskis")
        assertShown("Mountain views and hiking trails.")
        assertShown("Hiking")
        assertShown("Playground")
    }

    @Test
    fun removedCampsiteSaysNotFound() {
        openScreen(campsites = listOf(hinton.copy(removed = true)))
        composeRule.onNodeWithText("Campsite not found.").assertIsDisplayed()
    }

    @Test
    fun activeLotteryShowsJoinWaitingListButton() {
        openScreen(lotteries = listOf(openLottery))
        composeRule.onNodeWithTag("join_lottery_button").assertIsDisplayed()
        assertShown("Join Waiting List")
    }

    @Test
    fun tappingJoinWaitingListCallsOnJoinClick() {
        var clickedLotteryId: String? = null
        openScreen(
            lotteries = listOf(openLottery),
            onJoinClick = { clickedLotteryId = it },
        )
        composeRule.onNodeWithTag("join_lottery_button").performClick()
        assertEquals(openLottery.id, clickedLotteryId)
    }

    @Test
    fun existingMemberSeesOnWaitingListInsteadOfJoin() {
        val entry = LotteryEntry(
            id = "may_test-device",
            lotteryId = "may",
            userId = "test-device",
            status = EntryStatus.WAITING,
        )
        openScreen(
            lotteries = listOf(openLottery),
            entries = listOf(entry),
        )
        composeRule.onNodeWithTag("joined_lottery_button").assertIsDisplayed()
        assertShown("On Waiting List · View")
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun fullWaitlistShowsWaitingListFullInsteadOfJoin() {
        val full = openLottery.copy(
            waitlistCapacity = 2,
            waitingUserIds = listOf("u1", "u2"),
        )
        openScreen(lotteries = listOf(full))
        composeRule.onNodeWithTag("full_lottery_button").assertIsDisplayed()
        assertShown("Waiting List Full")
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun campsiteOwnerDoesNotSeeJoinWaitingList() {
        openScreen(
            lotteries = listOf(openLottery),
            currentUserId = "owner-priya",
        )
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun campsiteWithoutActiveLotteryDoesNotShowJoinButton() {
        val upcoming = openLottery.copy(
            registrationStart = now + 7 * day, registrationEnd = now + 12 * day,
            bookingStart = now + 14 * day, bookingEnd = now + 40 * day,
        )
        openScreen(lotteries = listOf(upcoming))
        assertShown("No active lottery")
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun joiningActiveLotteryFromCampsiteDetailsEndToEnd() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            as CampApp
        val lotteryWithCapacity = openLottery.copy(waitlistCapacity = 5)
        app.container = AppContainer(
            deviceId = "test-device",
            profileRepository = FakeProfileRepository(
                listOf(UserProfile(id = "test-device", name = "Sam Patel")),
            ),
            campsiteRepository = FakeCampsiteRepository(listOf(hinton)),
            lotteryRepository = FakeLotteryRepository(listOf(lotteryWithCapacity)),
            reservationRepository = FakeReservationRepository(),
            messageRepository = FakeMessageRepository(),
            notificationRepository = FakeNotificationRepository(),
            imageRepository = FakeImageRepository(),
        )
        composeRule.setContent {
            VipersTheme { AppNavigation(isAdmin = false, onLoadDemoData = {}) }
        }

        // 1. Search and open Hinton campsite
        composeRule.onNodeWithTag("search_field").performTextInput("Hinton")
        composeRule.onNodeWithText("Hinton Ridge Campground").performClick()
        composeRule.onNodeWithText("Campsite").assertIsDisplayed()

        // 2. See active lottery with 5 spots left and the Join button
        assertShown("Lottery open until ${formatDate(openLottery.registrationEnd)} · 5 spots left")
        composeRule.onNodeWithTag("join_lottery_button").performScrollTo().assertIsDisplayed()

        // 3. Tap Join Waiting List from Campsite Details -> navigates to LotteryDetailsScreen
        composeRule.onNodeWithTag("join_lottery_button").performClick()
        composeRule.onNodeWithText("Lottery Details").assertIsDisplayed()

        // 4. Tap Join Waiting List on LotteryDetailsScreen to open the E06 Join Dialog
        composeRule.onNodeWithText("Join Waiting List").performScrollTo().performClick()
        composeRule.onNodeWithText("Confirm").assertIsDisplayed()

        // 5. Confirm joining with default group size 1
        composeRule.onNodeWithText("Confirm").performClick()

        // 6. See success state on LotteryDetailsScreen
        composeRule.onNodeWithText("Successfully joined the waiting list!").assertIsDisplayed()
        composeRule.onNodeWithText("On Waiting List").assertIsDisplayed()

        // 7. Navigate back to Campsite Details
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Campsite").assertIsDisplayed()

        // 8. Campsite Details has refreshed on resume: spots left is now 4, shows "On Waiting List"
        assertShown("Lottery open until ${formatDate(openLottery.registrationEnd)} · 4 spots left")
        composeRule.onNodeWithTag("joined_lottery_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun drawnLotteryWithWonEntryShowsYouWonAndReserveButton() {
        val drawn = openLottery.copy(
            id = "drawn-win",
            drawnAt = now - day,
            bookingStart = now - day,
            bookingEnd = now + 7 * day,
        )
        val entry = LotteryEntry(
            id = "drawn-win_test-device",
            lotteryId = "drawn-win",
            userId = "test-device",
            status = EntryStatus.WON,
        )
        openScreen(
            lotteries = listOf(drawn),
            entries = listOf(entry),
        )
        assertShown("You won! Reserve by ${formatDate(drawn.bookingEnd)}")
        composeRule.onNodeWithTag("reserve_button").performScrollTo().assertIsDisplayed()
        assertShown("Reserve")
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun drawnLotteryWithLostEntryShowsNotSelectedThisTime() {
        val drawn = openLottery.copy(
            id = "drawn-lost",
            drawnAt = now - day,
            bookingStart = now - day,
            bookingEnd = now + 7 * day,
        )
        val entry = LotteryEntry(
            id = "drawn-lost_test-device",
            lotteryId = "drawn-lost",
            userId = "test-device",
            status = EntryStatus.LOST,
        )
        openScreen(
            lotteries = listOf(drawn),
            entries = listOf(entry),
        )
        assertShown("Not selected this time")
        assertShown("The draw ran on ${formatDate(drawn.drawnAt!!)}")
        composeRule.onNodeWithTag("reserve_button").assertDoesNotExist()
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun drawnLotteryWithExpiredWonEntryShowsThisOfferHasExpired() {
        val drawn = openLottery.copy(
            id = "drawn-expired",
            drawnAt = now - 10 * day,
            bookingStart = now - 8 * day,
            bookingEnd = now - 2 * day,
        )
        val entry = LotteryEntry(
            id = "drawn-expired_test-device",
            lotteryId = "drawn-expired",
            userId = "test-device",
            status = EntryStatus.WON,
        )
        openScreen(
            lotteries = listOf(drawn),
            entries = listOf(entry),
        )
        assertShown("This offer has expired")
        composeRule.onNodeWithText("You won! Reserve by", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("reserve_button").assertDoesNotExist()
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun activeWinningOfferTakesPriorityOverNewOpenLottery() {
        val activeWonLottery = openLottery.copy(
            id = "drawn-won-active",
            drawnAt = now - day,
            bookingStart = now - day,
            bookingEnd = now + 7 * day,
        )
        val newOpenLottery = openLottery.copy(
            id = "new-open",
            registrationStart = now - day,
            registrationEnd = now + 5 * day,
        )
        val winEntry = LotteryEntry(
            id = "drawn-won-active_test-device",
            lotteryId = "drawn-won-active",
            userId = "test-device",
            status = EntryStatus.WON,
        )
        openScreen(
            lotteries = listOf(newOpenLottery, activeWonLottery),
            entries = listOf(winEntry),
        )
        assertShown("You won! Reserve by ${formatDate(activeWonLottery.bookingEnd)}")
        composeRule.onNodeWithTag("reserve_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Join Waiting List").assertDoesNotExist()
    }

    @Test
    fun otherOpenLotteries_allowsEntrantToOpenSharedLotteryWhenAnotherClosesEarlier() {
        val early = openLottery.copy(
            id = "early",
            nightsDescription = "Early May weekend",
            registrationStart = now - 2 * day,
            registrationEnd = now + 2 * day,
        )
        val shared = openLottery.copy(
            id = "shared",
            ownerId = "owner-dan",
            ownerIds = listOf("owner-dan", "owner-priya"),
            campsiteIds = listOf("dans-site", "hinton"),
            nightsDescription = "Shared June weekend",
            registrationStart = now - day,
            registrationEnd = now + 6 * day,
        )
        var openedLotteryId: String? = null
        openScreen(
            lotteries = listOf(shared, early),
            onJoinClick = { openedLotteryId = it },
        )

        // Primary box still keeps the earliest-closing lottery
        assertShown("Available: Early May weekend")
        assertShown("Other open lotteries")
        composeRule.onNodeWithTag("other_open_lottery_shared").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("other_open_lottery_shared").performClick()

        assertEquals("shared", openedLotteryId)
    }
}
