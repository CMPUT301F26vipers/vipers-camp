/*
 * OwnerCancelledReservationsTest.kt
 * Intent test for US 02.07.03: from My Campsites the owner opens Reservations and the Cancelled tab
 * (mockup O14b), which lists only their cancelled and rejected reservations, newest first, each
 * marked Cancelled or Rejected with the day it happened, and tapping a row opens the
 * reservation's details (mockup O15). Uses the fake repositories, so it doesn't touch Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.reservations

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.ui.navigation.AppNavigation
import com.example.vipers.ui.navigation.Routes
import com.example.vipers.ui.theme.VipersTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test

class OwnerCancelledReservationsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val profiles = FakeProfileRepository(
        listOf(
            UserProfile(id = "sam", name = "Sam Patel"),
            UserProfile(id = "alex", name = "Alex Chen"),
            UserProfile(
                id = "jordan",
                name = "Jordan Lee",
                email = "jordan@example.com",
                phone = "780-555-0144",
            ),
            UserProfile(id = "maya", name = "Maya Singh"),
            UserProfile(id = "riley", name = "Riley Brooks"),
        ),
    )

    private fun noonOn(date: String): Long =
        LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val today = LocalDate.now()

    private val active = Reservation(
        id = "res-20501",
        reservationNumber = "R-20501",
        userId = "alex",
        ownerId = "test-device",
        campsiteId = "hinton-ridge",
        campsiteName = "Hinton Ridge Campground",
        checkIn = today.plusDays(30).toString(),
        checkOut = today.plusDays(32).toString(),
        groupSize = 2,
        totalPriceCents = 9_000,
        rulesAcceptedAt = 1_700_000_000_000,
    )

    private val past = active.copy(
        id = "res-20322",
        reservationNumber = "R-20322",
        userId = "sam",
        checkIn = today.minusDays(32).toString(),
        checkOut = today.minusDays(30).toString(),
    )

    private val cancelled = active.copy(
        id = "res-20417",
        reservationNumber = "R-20417",
        userId = "jordan",
        checkIn = "2027-06-04",
        checkOut = "2027-06-06",
        groupSize = 3,
        totalPriceCents = 9_000,
        status = ReservationStatus.CANCELLED,
        statusChangedAt = noonOn("2027-04-22"),
    )

    private val rejected = active.copy(
        id = "res-20388",
        reservationNumber = "R-20388",
        userId = "maya",
        checkIn = "2027-05-08",
        checkOut = "2027-05-10",
        groupSize = 4,
        totalPriceCents = 6_550,
        status = ReservationStatus.REJECTED,
        statusChangedAt = noonOn("2027-04-20"),
        rejectionReason = "Forest fire warning",
    )

    private val otherOwnersCancelled = cancelled.copy(
        id = "res-20460",
        reservationNumber = "R-20460",
        userId = "riley",
        ownerId = "another-owner",
        campsiteName = "Bow River Sites",
        statusChangedAt = noonOn("2027-04-25"),
    )

    @Test
    fun cancelledTabListsCancelledAndRejectedNewestFirstAndOpensDetails() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampApp
        app.container = AppContainer(
            deviceId = "test-device",
            profileRepository = profiles,
            campsiteRepository = FakeCampsiteRepository(),
            lotteryRepository = FakeLotteryRepository(),
            reservationRepository = FakeReservationRepository(
                listOf(active, past, rejected, otherOwnersCancelled, cancelled),
            ),
            messageRepository = FakeMessageRepository(),
            notificationRepository = FakeNotificationRepository(),
            imageRepository = FakeImageRepository(),
        )
        composeRule.setContent { VipersTheme { AppNavigation(isAdmin = false, onLoadDemoData = {}) } }

        composeRule.onNodeWithTag("tab_${Routes.CAMPSITES}").performClick()
        composeRule.onNode(
            hasText("Reservations") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
        ).performClick()
        composeRule.onNodeWithTag("reservations_tab_cancelled").performClick()

        val rows = composeRule.onAllNodesWithTag("reservation_row")
        rows.assertCountEquals(2)
        rows[0].assert(hasText("Jordan Lee"))
        rows[0].assert(hasText("Hinton Ridge Campground · Jun 4 – Jun 6, 2027 · cancelled Apr 22"))
        rows[1].assert(hasText("Maya Singh"))
        rows[1].assert(hasText("Hinton Ridge Campground · May 8 – May 10, 2027 · rejected Apr 20"))

        val chips = composeRule.onAllNodesWithTag("reservation_status", useUnmergedTree = true)
        chips.assertCountEquals(2)
        chips[0].assertTextEquals("Cancelled")
        chips[1].assertTextEquals("Rejected")

        composeRule.onNodeWithText("Riley Brooks").assertDoesNotExist()
        composeRule.onNodeWithText("Alex Chen").assertDoesNotExist()
        composeRule.onNodeWithText("Sam Patel").assertDoesNotExist()

        rows[0].performClick()

        composeRule.onNodeWithText("Jordan Lee").assertIsDisplayed()
        composeRule.onNodeWithText("jordan@example.com · 780-555-0144").assertIsDisplayed()
        composeRule.onNodeWithText("Jun 4 – Jun 6, 2027").assertIsDisplayed()
        composeRule.onNodeWithText("Cancelled").assertIsDisplayed()
        composeRule.onNodeWithText("Forest fire warning").assertDoesNotExist()
    }
}
