/*
 * CrossOwnerLotteryTest.kt
 * Connected UI intent tests for US 02.04.08 (#127): cross-owner campsite invites, deterministic
 * inbox invite routing (E10 -> O09) even when OS notifications are off, co-owner capability gating,
 * shared waiting list joins across both owners' campsites, and booking a co-owner campsite after draw.
 * Uses fake repositories so it never touches remote Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.lottery

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.example.vipers.AppContainer
import com.example.vipers.CampApp
import com.example.vipers.MainActivity
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeDeviceNotifier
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
import com.example.vipers.domain.model.NotificationType
import com.example.vipers.domain.model.Region
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.AcceptInviteResult
import com.example.vipers.domain.service.NotificationService
import com.example.vipers.ui.navigation.Routes
import com.example.vipers.ui.theme.VipersTheme
import java.time.LocalDate
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class CrossOwnerLotteryTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @get:Rule
    val notificationPermission: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            GrantPermissionRule.grant()
        }

    private val app =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampApp

    private val ownerA = "owner-a"
    private val ownerB = "owner-b"
    private val entrant1 = "entrant-1"
    private val entrant2 = "entrant-2"

    private val siteA = Campsite(
        id = "site-a",
        ownerId = ownerA,
        name = "Pine Ridge",
        address = "Banff, AB",
        region = Region.BANFF,
        maxOccupancy = 6,
        pricePerNightCents = 5000,
        rules = "Quiet hours 10 pm to 7 am",
    )
    private val siteB = Campsite(
        id = "site-b",
        ownerId = ownerB,
        name = "Cedar Bend",
        address = "Jasper, AB",
        region = Region.JASPER,
        maxOccupancy = 6,
        pricePerNightCents = 6500,
        rules = "Pack out all trash",
    )

    private val n0 = LocalDate.now().plusDays(10).toString()
    private val n1 = LocalDate.now().plusDays(11).toString()
    private val day = 24 * 60 * 60 * 1000L

    private lateinit var profiles: FakeProfileRepository
    private lateinit var campsites: FakeCampsiteRepository
    private lateinit var notifications: FakeNotificationRepository
    private lateinit var lotteries: FakeLotteryRepository
    private lateinit var reservations: FakeReservationRepository
    private lateinit var messages: FakeMessageRepository
    private lateinit var images: FakeImageRepository

    private var mainScenario: ActivityScenario<MainActivity>? = null
    private var formScenario: ActivityScenario<ComponentActivity>? = null

    @Before
    fun setUp() {
        profiles = FakeProfileRepository(
            listOf(
                UserProfile(id = ownerA, name = "Owner Alice"),
                UserProfile(id = ownerB, name = "Owner Bob", notificationsEnabled = false),
                UserProfile(id = entrant1, name = "Entrant One"),
                UserProfile(id = entrant2, name = "Entrant Two"),
            ),
        )
        campsites = FakeCampsiteRepository(listOf(siteA, siteB)).also {
            runBlocking {
                it.saveAvailability(AvailabilityCalendar(siteA.id, openNights = listOf(n0, n1)))
                it.saveAvailability(AvailabilityCalendar(siteB.id, openNights = listOf(n0, n1)))
            }
        }
        notifications = FakeNotificationRepository()
        lotteries = FakeLotteryRepository(
            notificationRepository = notifications,
            campsiteRepository = campsites,
        )
        reservations = FakeReservationRepository(campsites, lotteries, notifications)
        messages = FakeMessageRepository()
        images = FakeImageRepository()
        switchUser(ownerA)
    }

    @After
    fun tearDown() {
        mainScenario?.close()
        mainScenario = null
        formScenario?.close()
        formScenario = null
    }

    private fun switchUser(userId: String) {
        app.container = AppContainer(
            deviceId = userId,
            profileRepository = profiles,
            campsiteRepository = campsites,
            lotteryRepository = lotteries,
            reservationRepository = reservations,
            messageRepository = messages,
            notificationRepository = notifications,
            imageRepository = images,
        )
    }

    private fun launchMainAs(userId: String) {
        mainScenario?.close()
        mainScenario = null
        switchUser(userId)
        mainScenario = ActivityScenario.launch(Intent(app, MainActivity::class.java))
    }

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun createLotteryWithInvite_thenCoOwnerAcceptsFromInbox_seesWaitlistAndRemoveButNotEditOrDraw() {
        val now = System.currentTimeMillis()
        val formController = LotteryController(
            campsiteRepository = campsites,
            lotteryRepository = lotteries,
            ownerId = ownerA,
            campsiteId = siteA.id,
        )
        composeRule.waitUntil(5_000) { !formController.loading && formController.invitableCampsites.isNotEmpty() }

        formController.onRangeStartChange(n0)
        formController.onRangeEndChange(n1)
        formController.loadSelectedRange()
        formController.toggleNight(n0, true)
        formController.setRegistrationStart(now + day)
        formController.setRegistrationEnd(now + 2 * day)
        formController.setBookingStart(now + 3 * day)
        formController.setBookingEnd(now + 5 * day)

        formScenario = ActivityScenario.launch(ComponentActivity::class.java).apply {
            onActivity { activity ->
                activity.setContent {
                    VipersTheme {
                        LotteryFormScreen(
                            campsiteId = siteA.id,
                            onBack = {},
                            controller = formController,
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("invite_campsite_checkbox_${siteB.id}")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("button_save_lottery")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(10_000) {
            runBlocking { lotteries.getLotteriesForCampsite(siteA.id) }.isNotEmpty()
        }
        formScenario?.close()
        formScenario = null

        val created = runBlocking { lotteries.getLotteriesForCampsite(siteA.id) }.single()
        assertEquals(listOf(siteA.id), created.campsiteIds)
        assertEquals(listOf(siteB.id), created.pendingCampsiteIds)
        assertEquals(listOf(ownerA), created.ownerIds)

        // Device OS notification is suppressed when owner-b opted out, yet invite stays in E10 inbox
        val notifier = FakeDeviceNotifier()
        val shown = runBlocking {
            NotificationService(notifications, campsites, profiles, lotteries)
                .showNewOnDevice(ownerB, notifier)
        }
        assertEquals(0, shown)
        assertTrue(notifier.shown.isEmpty())
        val inboxInvite = runBlocking { notifications.getNotificationsFor(ownerB) }.single()
        assertEquals(NotificationType.LOTTERY_INVITE, inboxInvite.type)

        // Switch to owner-b, open E10 -> tap invite -> O09 -> Accept Invite
        launchMainAs(ownerB)
        waitForTag("tab_${Routes.NOTIFICATIONS}")
        composeRule.onNodeWithTag("tab_${Routes.NOTIFICATIONS}").performClick()

        waitForText("Lottery invite: ${siteB.name}")
        composeRule.onNodeWithText("Lottery invite: ${siteB.name}").performClick()

        waitForTag("button_accept_invite_${siteB.id}")
        composeRule.onNodeWithTag("button_accept_invite_${siteB.id}").performClick()

        composeRule.waitUntil(10_000) {
            val current = runBlocking { lotteries.getLottery(created.id) }
            val accepted = current != null &&
                siteB.id in current.campsiteIds &&
                ownerB in current.ownerIds &&
                siteB.id !in current.pendingCampsiteIds
            val failed = composeRule.onAllNodes(hasTestTag("invite_error"))
                .fetchSemanticsNodes().isNotEmpty()
            accepted || failed
        }
        val errorNodes = composeRule.onAllNodes(hasTestTag("invite_error")).fetchSemanticsNodes()
        if (errorNodes.isNotEmpty()) {
            val message = errorNodes.first().config
                .getOrElse(SemanticsProperties.Text) { emptyList() }
                .joinToString("") { it.text }
            throw AssertionError("Accept Invite failed with UI error: $message")
        }

        waitForTag("invite_message")
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("View Waiting List"))
        composeRule.onNodeWithText("View Waiting List").assertIsDisplayed()
        composeRule.onNodeWithText("Edit Lottery").assertDoesNotExist()
        composeRule.onNodeWithTag("button_draw_now").assertDoesNotExist()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("button_remove_campsite_${siteB.id}"))
        composeRule.onNodeWithTag("button_remove_campsite_${siteB.id}").assertIsDisplayed()

        val acceptedLottery = runBlocking { lotteries.getLottery(created.id) }!!
        assertEquals(listOf(siteA.id, siteB.id), acceptedLottery.campsiteIds)
        assertEquals(listOf(ownerA, ownerB), acceptedLottery.ownerIds)
        assertTrue(acceptedLottery.pendingCampsiteIds.isEmpty())
    }

    @Test
    fun sharedCrossOwnerLottery_entrantsJoinFromBothSites_drawAndWinnerBooksCoOwnerSite() {
        val now = System.currentTimeMillis()
        val lotteryId = runBlocking {
            val id = lotteries.addLottery(
                Lottery(
                    ownerId = ownerA,
                    campsiteIds = listOf(siteA.id),
                    pendingCampsiteIds = listOf(siteB.id),
                    nightsOffered = listOf(n0, n1),
                    nightsDescription = "Shared Summer Weekend",
                    registrationStart = now - day,
                    registrationEnd = now + day,
                    bookingStart = now - 1_000L,
                    bookingEnd = now + 5 * day,
                    winnersCount = 1,
                    waitlistCapacity = 10,
                ),
            )
            assertEquals(AcceptInviteResult.Accepted, lotteries.acceptInvite(id, siteB.id, ownerB, now))
            id
        }

        // Entrant 1 joins from Owner A's site
        launchMainAs(entrant1)
        waitForText(siteA.name)
        composeRule.onNodeWithText(siteA.name).performClick()
        waitForTag("join_lottery_button")
        composeRule.onNodeWithTag("join_lottery_button").performClick()
        waitForText("Join Waiting List")
        composeRule.onNodeWithText("Join Waiting List").performClick()
        waitForText("Confirm")
        composeRule.onNodeWithText("Confirm").performClick()
        composeRule.waitUntil(5_000) {
            runBlocking { lotteries.getEntry(lotteryId, entrant1) }?.status == EntryStatus.WAITING
        }

        // Entrant 2 joins from Co-owner B's site into the same shared lottery
        launchMainAs(entrant2)
        waitForText(siteB.name)
        composeRule.onNodeWithText(siteB.name).performClick()
        waitForTag("join_lottery_button")
        composeRule.onNodeWithTag("join_lottery_button").performClick()
        waitForText("Join Waiting List")
        composeRule.onNodeWithText("Join Waiting List").performClick()
        waitForText("Confirm")
        composeRule.onNodeWithText("Confirm").performClick()
        composeRule.waitUntil(5_000) {
            runBlocking { lotteries.getEntry(lotteryId, entrant2) }?.status == EntryStatus.WAITING
        }
        mainScenario?.close()
        mainScenario = null

        val sharedBeforeDraw = runBlocking { lotteries.getLottery(lotteryId) }!!
        assertEquals(setOf(entrant1, entrant2), sharedBeforeDraw.waitingUserIds.toSet())

        // Co-owner cannot draw; creator draws and delivers WON notice
        val drawer = LotteryDrawer(lotteries, notifications, campsites, profiles, random = Random(0))
        val coOwnerDraw = runBlocking { drawer.drawNow(lotteryId, now, callerId = ownerB) }
        assertTrue(coOwnerDraw is LotteryDrawResult.Error)

        val creatorDraw = runBlocking { drawer.drawNow(lotteryId, now, callerId = ownerA) }
        assertEquals(LotteryDrawResult.Success(winnerCount = 1, totalCount = 2), creatorDraw)

        val entries = runBlocking { lotteries.getEntries(lotteryId) }
        val winnerId = entries.single { it.status == EntryStatus.WON }.userId

        // Winner opens E10 -> taps WON -> selects Co-owner B's campsite -> confirms reservation
        launchMainAs(winnerId)
        waitForTag("tab_${Routes.NOTIFICATIONS}")
        composeRule.onNodeWithTag("tab_${Routes.NOTIFICATIONS}").performClick()

        waitForText("You won the lottery!")
        composeRule.onNodeWithText("You won the lottery!").performClick()

        waitForTag("reserve_campsite_option_${siteB.id}")
        composeRule.onNodeWithTag("reserve_campsite_option_${siteB.id}").performScrollTo().performClick()
        composeRule.onNodeWithTag("night_$n0").performScrollTo().performClick()
        composeRule.onNodeWithTag("checkbox_accept_rules").performScrollTo().performClick()
        composeRule.onNodeWithTag("button_reserve").performScrollTo().performClick()

        waitForTag("dialog_reservation_confirmed")
        composeRule.onNodeWithTag("dialog_reservation_confirmed").assertIsDisplayed()

        val savedReservations = runBlocking { reservations.getReservationsForUser(winnerId) }
        assertEquals(1, savedReservations.size)
        val reservation = savedReservations.single()
        assertEquals(ownerB, reservation.ownerId)
        assertEquals(siteB.id, reservation.campsiteId)
        assertFalse(reservation.id.isBlank())
    }
}
