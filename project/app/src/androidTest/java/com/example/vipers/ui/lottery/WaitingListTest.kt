/*
 * WaitingListTest.kt
 * Intent tests for US 02.09.01: the owner opens a lottery's Waiting List (mockup O11) from
 * Lottery Details (O09) and sees each entrant's name, group size and join date, the total against
 * the limit, results after the draw, and new entrants appearing live. Uses the fake repositories,
 * so it doesn't touch Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.lottery

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.vipers.AppContainer
import com.example.vipers.CampApp
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeMessageRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.AcceptInviteResult
import com.example.vipers.domain.repository.RemoveCampsiteFromLotteryResult
import com.example.vipers.ui.navigation.Routes
import com.example.vipers.ui.theme.VipersTheme
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WaitingListTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val now = System.currentTimeMillis()
    private val day = 24 * 60 * 60 * 1000L

    // Priya's Hinton lottery from scenario 2: registration open now, limit of 10
    private val openLottery = Lottery(
        id = "hinton-may",
        ownerId = "owner-priya",
        campsiteIds = listOf("hinton"),
        nightsDescription = "May 2027 weekends",
        registrationStart = now - 2 * day,
        registrationEnd = now + 3 * day,
        bookingStart = now + 4 * day,
        bookingEnd = now + 10 * day,
        winnersCount = 1,
        waitlistCapacity = 10,
    )

    private val profiles = FakeProfileRepository(
        listOf(
            UserProfile(id = "owner-priya", name = "Priya Sharma"),
            UserProfile(id = "sam", name = "Sam Patel"),
            UserProfile(id = "aisha", name = "Aisha Khan"),
            UserProfile(id = "liam", name = "Liam Chen"),
        ),
    )

    private val sam = entry("sam", joinedAt = now - 2 * day, groupSize = 2)
    private val aisha = entry("aisha", joinedAt = now - day, groupSize = 4)

    private fun entry(userId: String, joinedAt: Long, groupSize: Int, status: EntryStatus = EntryStatus.WAITING) =
        LotteryEntry(
            id = LotteryEntry.idFor("hinton-may", userId),
            lotteryId = "hinton-may",
            userId = userId,
            groupSize = groupSize,
            joinedAt = joinedAt,
            status = status,
        )

    /** Shows the Waiting List screen for the Hinton lottery, backed by [repo]. */
    private fun openWaitingList(repo: FakeLotteryRepository, currentUserId: String = "owner-priya") {
        val controller = WaitingListController(repo, profiles, "hinton-may", currentUserId)
        composeRule.setContent {
            VipersTheme { WaitingListScreen("hinton-may", onBack = {}, onSendNotification = {}, controller = controller) }
        }
    }

    // the lists here are short, so everything fits on screen without scrolling
    private fun assertShown(text: String) =
        composeRule.onNodeWithText(text).assertIsDisplayed()

    @Test
    fun waitingList_showsEachEntrantsNameGroupSizeAndJoinDate() {
        openWaitingList(FakeLotteryRepository(listOf(openLottery), listOf(sam, aisha)))

        assertShown("Sam Patel")
        assertShown(entrantDetails(sam))
        assertShown("Aisha Khan")
        assertShown(entrantDetails(aisha))
    }

    @Test
    fun waitingList_showsTheTotalAgainstTheLimit() {
        openWaitingList(FakeLotteryRepository(listOf(openLottery), listOf(sam, aisha)))

        composeRule.onNodeWithTag("waiting_list_count").assertIsDisplayed()
        assertShown("2 of 10 joined")
    }

    @Test
    fun waitingList_showsOnlyTheTotalWhenThereIsNoLimit() {
        openWaitingList(FakeLotteryRepository(listOf(openLottery.copy(waitlistCapacity = null)), listOf(sam)))

        assertShown("1 joined")
    }

    @Test
    fun waitingList_afterTheDrawShowsEachEntrantsResult() {
        val drawn = openLottery.copy(drawnAt = now - day / 2)
        openWaitingList(
            FakeLotteryRepository(
                listOf(drawn),
                listOf(
                    sam.copy(status = EntryStatus.WON),
                    aisha.copy(status = EntryStatus.LOST),
                    entry("liam", now - day / 4, 3, EntryStatus.DECLINED),
                ),
            ),
        )

        assertShown("Won")
        assertShown("Lost")
        assertShown("Declined")
        composeRule.onNodeWithText("3 of 10 joined · drawn", substring = true).assertIsDisplayed()
    }

    @Test
    fun waitingList_showsANewEntrantWithoutReopening() {
        val repo = FakeLotteryRepository(listOf(openLottery), listOf(sam))
        openWaitingList(repo)
        assertShown("1 of 10 joined")

        // Liam joins from another phone while the owner is watching
        runBlocking { repo.joinWaitingList(entry("liam", now, groupSize = 3)) }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Liam Chen").fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("Liam Chen")
        assertShown("2 of 10 joined")
    }

    @Test
    fun waitingList_dropsAnEntrantWhoLeaves() {
        val repo = FakeLotteryRepository(listOf(openLottery), listOf(sam, aisha))
        openWaitingList(repo)
        assertShown("Aisha Khan")

        runBlocking { repo.leaveWaitingList("hinton-may", "aisha") }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Aisha Khan").fetchSemanticsNodes().isEmpty()
        }
        assertShown("1 of 10 joined")
    }

    @Test
    fun waitingList_whenEmpty_saysNoOneHasJoined() {
        openWaitingList(FakeLotteryRepository(listOf(openLottery)))

        assertShown("0 of 10 joined")
        assertShown("No one has joined this waiting list yet.")
    }

    @Test
    fun viewWaitingListButton_opensTheWaitingList() {
        var opened = false
        val controller = LotteryDetailsController(
            lotteryRepository = FakeLotteryRepository(listOf(openLottery), listOf(sam)),
            profileRepository = profiles,
            lotteryId = "hinton-may",
            currentUserId = "owner-priya",
        )
        composeRule.setContent {
            VipersTheme {
                LotteryDetailsScreen(
                    lotteryId = "hinton-may",
                    onBack = {},
                    onViewWaitingList = { opened = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithText("View Waiting List").performScrollTo().performClick()

        assertTrue(opened)
    }

    @Test
    fun waitingList_whenLotteryIsRemoved_showsNotFound() {
        openWaitingList(FakeLotteryRepository(listOf(openLottery.copy(removed = true)), listOf(sam)))

        assertShown("Lottery not found.")
        composeRule.onAllNodesWithText("Sam Patel").assertCountEquals(0)
    }

    @Test
    fun lotteryDetails_whenLotteryIsRemoved_showsNotFoundAndHidesJoin() {
        val controller = LotteryDetailsController(
            lotteryRepository = FakeLotteryRepository(listOf(openLottery.copy(removed = true)), listOf(sam)),
            profileRepository = profiles,
            lotteryId = "hinton-may",
            currentUserId = "entrant-1",
        )
        composeRule.setContent {
            VipersTheme {
                LotteryDetailsScreen(
                    lotteryId = "hinton-may",
                    onBack = {},
                    controller = controller,
                )
            }
        }

        assertShown("Lottery not found.")
        composeRule.onAllNodesWithText("Join Waiting List").assertCountEquals(0)
    }

    @Test
    fun waitingListDestination_acceptedCoOwnerSeesListAndSend_formerCoOwnerLosesAccessAndHidesSend() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampApp
        val futureNight = LocalDate.now().plusDays(10).toString()
        val campsites = FakeCampsiteRepository(
            listOf(
                Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton"),
                Campsite(id = "dans-site", ownerId = "co-owner-dan", name = "Dan's Site"),
            ),
        ).also {
            runBlocking {
                it.saveAvailability(AvailabilityCalendar("hinton", openNights = listOf(futureNight)))
                it.saveAvailability(AvailabilityCalendar("dans-site", openNights = listOf(futureNight)))
            }
        }
        val notifs = FakeNotificationRepository()
        val repo = FakeLotteryRepository(
            notificationRepository = notifs,
            campsiteRepository = campsites,
        )
        val lotId = runBlocking {
            val id = repo.addLottery(
                openLottery.copy(
                    campsiteIds = listOf("hinton"),
                    pendingCampsiteIds = listOf("dans-site"),
                    nightsOffered = listOf(futureNight),
                ),
            )
            assertTrue(repo.acceptInvite(id, "dans-site", "co-owner-dan", now) is AcceptInviteResult.Accepted)
            repo.seedEntry(sam.copy(id = LotteryEntry.idFor(id, "sam"), lotteryId = id))
            id
        }
        app.container = AppContainer(
            deviceId = "co-owner-dan",
            profileRepository = profiles,
            campsiteRepository = campsites,
            lotteryRepository = repo,
            reservationRepository = FakeReservationRepository(campsites, repo, notifs),
            messageRepository = FakeMessageRepository(),
            notificationRepository = notifs,
            imageRepository = FakeImageRepository(),
        )

        lateinit var openDestination: () -> Unit
        lateinit var backOut: () -> Unit
        composeRule.setContent {
            val navController = rememberNavController()
            openDestination = { navController.navigate(Routes.WAITING_LIST.replace("{lotteryId}", lotId)) }
            backOut = { navController.popBackStack() }
            VipersTheme {
                NavHost(navController = navController, startDestination = "hub") {
                    composable("hub") {
                        androidx.compose.material3.Text("Hub")
                    }
                    composable(
                        route = Routes.WAITING_LIST,
                        arguments = listOf(navArgument("lotteryId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val id = backStackEntry.arguments?.getString("lotteryId") ?: ""
                        WaitingListScreen(
                            lotteryId = id,
                            onBack = { navController.popBackStack() },
                            onSendNotification = {},
                        )
                    }
                }
            }
        }

        // Accepted co-owner enters the WAITING_LIST destination -> sees entrants and Send Notification
        composeRule.runOnUiThread { openDestination() }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Sam Patel").fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("Sam Patel")
        composeRule.onNodeWithTag("button_send_notification").assertIsDisplayed()

        // Co-owner removes their last campsite and re-enters the same WAITING_LIST destination -> denied
        composeRule.runOnUiThread { backOut() }
        runBlocking {
            assertTrue(
                repo.removeCampsiteFromLottery(lotId, "dans-site", "co-owner-dan", now)
                    is RemoveCampsiteFromLotteryResult.Removed,
            )
        }
        composeRule.runOnUiThread { openDestination() }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("You do not have permission to view this waiting list.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("You do not have permission to view this waiting list.")
        composeRule.onAllNodesWithText("Sam Patel").assertCountEquals(0)
        composeRule.onNodeWithTag("button_send_notification").assertDoesNotExist()
    }

    @Test
    fun waitingList_whenCoOwnerLosesOwnershipWhileScreenStaysOpen_clearsListAndHidesSend() {
        val futureNight = LocalDate.now().plusDays(10).toString()
        val campsites = FakeCampsiteRepository(
            listOf(
                Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton"),
                Campsite(id = "dans-site", ownerId = "co-owner-dan", name = "Dan's Site"),
            ),
        ).also {
            runBlocking {
                it.saveAvailability(AvailabilityCalendar("hinton", openNights = listOf(futureNight)))
                it.saveAvailability(AvailabilityCalendar("dans-site", openNights = listOf(futureNight)))
            }
        }
        val notifs = FakeNotificationRepository()
        val repo = FakeLotteryRepository(
            notificationRepository = notifs,
            campsiteRepository = campsites,
        )
        val lotId = runBlocking {
            val id = repo.addLottery(
                openLottery.copy(
                    campsiteIds = listOf("hinton"),
                    pendingCampsiteIds = listOf("dans-site"),
                    nightsOffered = listOf(futureNight),
                ),
            )
            assertTrue(repo.acceptInvite(id, "dans-site", "co-owner-dan", now) is AcceptInviteResult.Accepted)
            repo.seedEntry(sam.copy(id = LotteryEntry.idFor(id, "sam"), lotteryId = id))
            id
        }
        val controller = WaitingListController(repo, profiles, lotId, currentUserId = "co-owner-dan")
        composeRule.setContent {
            VipersTheme { WaitingListScreen(lotId, onBack = {}, onSendNotification = {}, controller = controller) }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Sam Patel").fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("Sam Patel")
        composeRule.onNodeWithTag("button_send_notification").assertIsDisplayed()

        // Revoke ownership while WaitingListScreen remains open and without touching any waiting-list entry
        runBlocking {
            assertTrue(
                repo.removeCampsiteFromLottery(lotId, "dans-site", "co-owner-dan", now)
                    is RemoveCampsiteFromLotteryResult.Removed,
            )
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("You do not have permission to view this waiting list.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("You do not have permission to view this waiting list.")
        composeRule.onAllNodesWithText("Sam Patel").assertCountEquals(0)
        composeRule.onNodeWithTag("button_send_notification").assertDoesNotExist()
    }

    @Test
    fun waitingList_whenCreatorRevokedWhileScreenStaysOpen_clearsListAndHidesSend() {
        val futureNight = LocalDate.now().plusDays(10).toString()
        val campsites = FakeCampsiteRepository(
            listOf(
                Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton"),
                Campsite(id = "dans-site", ownerId = "co-owner-dan", name = "Dan's Site"),
            ),
        ).also {
            runBlocking {
                it.saveAvailability(AvailabilityCalendar("hinton", openNights = listOf(futureNight)))
                it.saveAvailability(AvailabilityCalendar("dans-site", openNights = listOf(futureNight)))
            }
        }
        val repo = FakeLotteryRepository(
            notificationRepository = FakeNotificationRepository(),
            campsiteRepository = campsites,
        )
        val lotId = runBlocking {
            val id = repo.addLottery(
                openLottery.copy(
                    campsiteIds = listOf("hinton"),
                    pendingCampsiteIds = listOf("dans-site"),
                    nightsOffered = listOf(futureNight),
                ),
            )
            assertTrue(repo.acceptInvite(id, "dans-site", "co-owner-dan", now) is AcceptInviteResult.Accepted)
            repo.seedEntry(sam.copy(id = LotteryEntry.idFor(id, "sam"), lotteryId = id))
            id
        }
        val controller = WaitingListController(repo, profiles, lotId, currentUserId = "owner-priya")
        composeRule.setContent {
            VipersTheme { WaitingListScreen(lotId, onBack = {}, onSendNotification = {}, controller = controller) }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Sam Patel").fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("Sam Patel")
        composeRule.onNodeWithTag("button_send_notification").assertIsDisplayed()

        runBlocking {
            repo.revokeCreatorAccess(lotId, "owner-priya")
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("You do not have permission to view this waiting list.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertShown("You do not have permission to view this waiting list.")
        composeRule.onAllNodesWithText("Sam Patel").assertCountEquals(0)
        composeRule.onNodeWithTag("button_send_notification").assertDoesNotExist()
    }
}
