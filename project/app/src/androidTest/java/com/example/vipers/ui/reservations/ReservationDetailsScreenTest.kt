/*
 * ReservationDetailsScreenTest.kt
 * UI tests for ReservationDetailsScreen (US 01.05.01, US 01.05.02, US 01.07.02).
 * Verifies that the reservation details screen displays the reservation number, campsite name,
 * dates, group size, total price, status, rules, and download CSV button. Also checks that a
 * rejected reservation shows its status and the owner's reason (US 02.08.01, mockup E15c), and
 * a cancelled reservation displays the "Cancelled on …" banner (US 01.07.02, mockup E15b).
 * Known issues: none.
 */
package com.example.vipers.ui.reservations

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.ui.theme.VipersTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReservationDetailsScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val campsite = Campsite(
        id = "site-hinton",
        name = "Hinton Ridge Campground",
        rules = "Quiet hours after 10 PM",
        pricePerNightCents = 6550,
    )

    private val reservation = Reservation(
        id = "res-1",
        reservationNumber = "R-10042",
        userId = "sam",
        ownerId = "owner-1",
        campsiteId = "site-hinton",
        campsiteName = "Hinton Ridge Campground",
        checkIn = "2027-06-01",
        checkOut = "2027-06-03",
        groupSize = 3,
        totalPriceCents = 13100,
        rulesAcceptedAt = 1_700_000_000_000,
    )

    private fun controllerFor(
        reservationId: String,
        userId: String = "sam",
        vararg reservations: Reservation,
    ): ReservationDetailsController {
        val reservationRepo = FakeReservationRepository(reservations.toList())
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite))
        return ReservationDetailsController(
            reservationRepository = reservationRepo,
            campsiteRepository = campsiteRepo,
            userId = userId,
            reservationId = reservationId,
        )
    }

    @Test
    fun displaysAllReservationDetails() {
        val controller = controllerFor("res-1", "sam", reservation)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = "res-1",
                    onBack = {},
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("screen_reservation_details").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_reservation_number")
            .assertTextEquals("R-10042")
        composeRule.onNodeWithTag("detail_campsite_name")
            .assertTextEquals("Hinton Ridge Campground")
        composeRule.onNodeWithTag("detail_dates").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_guests")
            .assertTextEquals("3 guests")
        composeRule.onNodeWithTag("detail_total_price")
            .assertTextEquals("$131")
        composeRule.onNodeWithTag("detail_status")
            .assertTextEquals("Confirmed")
        composeRule.onNodeWithTag("detail_campsite_rules")
            .assertTextEquals("Quiet hours after 10 PM")
        composeRule.onNodeWithTag("button_download_csv")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Download CSV")
    }

    @Test
    fun displaysNotFoundMessageWhenReservationMissing() {
        val controller = controllerFor("nope", "sam", reservation)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = "nope",
                    onBack = {},
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("text_reservation_not_found").assertIsDisplayed()
        composeRule.onNodeWithTag("text_reservation_not_found")
            .assertTextContains("Reservation not found", substring = true)
    }

    private var openedId: String? = null

    private fun openForMessaging(status: ReservationStatus, user: String = "sam") {
        val controller = controllerFor(reservation.id, user, reservation.copy(status = status))
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = reservation.id,
                    onBack = {},
                    onMessage = { openedId = it },
                    controller = controller,
                )
            }
        }
    }

    @Test
    fun rejectedReservationCanMessageTheOwner() {
        openForMessaging(ReservationStatus.REJECTED)
        composeRule.onNodeWithTag("button_message_owner").performScrollTo().performClick()
        assertEquals(reservation.id, openedId)
    }

    @Test
    fun rejectedReservationShowsTheReasonAndNoCancelButton() {
        val rejected = reservation.copy(
            checkIn = LocalDate.now().plusDays(30).toString(),
            checkOut = LocalDate.now().plusDays(32).toString(),
            status = ReservationStatus.REJECTED,
            rejectionReason = "Forest fire warning",
        )
        val controller = controllerFor(rejected.id, "sam", rejected)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = rejected.id,
                    onBack = {},
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("detail_header").assertTextEquals("Rejected Reservation")
        composeRule.onNodeWithTag("detail_status").assertTextEquals("Rejected")
        composeRule.onNodeWithTag("detail_rejection_reason").assertTextEquals("Forest fire warning")
        composeRule.onNodeWithText("Cancel Reservation").assertDoesNotExist()
        composeRule.onNodeWithTag("button_cancel_reservation").assertDoesNotExist()
    }

    @Test
    fun confirmedReservationHasNoReasonRow() {
        val controller = controllerFor("res-1", "sam", reservation)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = "res-1",
                    onBack = {},
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("detail_status").assertTextEquals("Confirmed")
        composeRule.onNodeWithTag("detail_rejection_reason").assertDoesNotExist()
    }

    @Test
    fun cancelledReservationHasNoMessageOwnerButton() {
        openForMessaging(ReservationStatus.CANCELLED)
        composeRule.onNodeWithTag("detail_header").assertTextEquals("Cancelled Reservation")
        composeRule.onNodeWithTag("button_message_owner").assertDoesNotExist()
    }

    @Test
    fun cancelledReservationShowsCancelledOnBanner() {
        val cancelled = reservation.copy(
            status = ReservationStatus.CANCELLED,
            statusChangedAt = 1_700_000_000_000L,
        )
        val controller = controllerFor(cancelled.id, "sam", cancelled)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = cancelled.id,
                    onBack = {},
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("detail_header").assertTextEquals("Cancelled Reservation")
        composeRule.onNodeWithTag("detail_cancelled_banner")
            .assertIsDisplayed()
            .assertTextContains("Cancelled on", substring = true)
            .assertTextContains("· the nights were released", substring = true)
        composeRule.onNodeWithTag("button_message_owner").assertDoesNotExist()
        composeRule.onNodeWithTag("button_cancel_reservation").assertDoesNotExist()
        composeRule.onNodeWithTag("button_download_csv").assertIsDisplayed()
    }

    @Test
    fun cancelledReservationWithoutTimestampShowsCancelledBanner() {
        val cancelled = reservation.copy(
            status = ReservationStatus.CANCELLED,
            statusChangedAt = 0L,
        )
        val controller = controllerFor(cancelled.id, "sam", cancelled)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = cancelled.id,
                    onBack = {},
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("detail_cancelled_banner")
            .assertIsDisplayed()
            .assertTextEquals("Cancelled · the nights were released")
    }

    @Test
    fun anotherEntrantCannotMessageFromTheReservation() {
        openForMessaging(ReservationStatus.CONFIRMED, "another-entrant")
        composeRule.onNodeWithTag("text_reservation_not_found").assertIsDisplayed()
        composeRule.onNodeWithTag("button_message_owner").assertDoesNotExist()
    }

    @Test
    fun backButtonCallsOnBack() {
        var backCalled = false
        val controller = controllerFor("res-1", "sam", reservation)
        composeRule.setContent {
            VipersTheme {
                ReservationDetailsScreen(
                    reservationId = "res-1",
                    onBack = { backCalled = true },
                    onMessage = {},
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backCalled)
    }
}
