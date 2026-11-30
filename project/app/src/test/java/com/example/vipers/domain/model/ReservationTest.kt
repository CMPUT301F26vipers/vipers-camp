/*
 * ReservationTest.kt
 * Unit tests for the Active / Past rule on reservations (US 01.06.01, US 01.06.02), for the
 * completed-stay rule the owner's Past tab uses (US 02.07.02, US 01.13.01), for which ones go in
 * the owner's Cancelled tab and the label each one shows there (US 02.07.03), for which ones can be
 * cancelled (US 01.07.01), for cancellation confirmation and notification (US 01.07.02), and for
 * which ones can be rejected and with what reason (US 02.08.01).
 * Known issues: none.
 */
package com.example.vipers.domain.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Test

class ReservationTest {

    private val today = LocalDate.parse("2027-05-09")
    private val mayEightToTen = Reservation(
        campsiteName = "Bow River Sites",
        checkIn = "2027-05-08",
        checkOut = "2027-05-10",
        groupSize = 4,
        status = ReservationStatus.CONFIRMED,
    )

    private val samsStay = mayEightToTen.copy(userId = "sam", ownerId = "priya")

    @Test
    fun canMessageOwner_whenEntrantsStayIsConfirmed() {
        assertTrue(samsStay.canMessageOwner("sam"))
    }

    @Test
    fun canMessageOwner_whenEntrantsStayIsRejected() {
        assertTrue(samsStay.copy(status = ReservationStatus.REJECTED).canMessageOwner("sam"))
    }

    @Test
    fun cannotMessageOwner_whenStayIsCancelled() {
        assertFalse(samsStay.copy(status = ReservationStatus.CANCELLED).canMessageOwner("sam"))
    }

    @Test
    fun cannotMessageOwner_asAnotherEntrant() {
        assertFalse(samsStay.canMessageOwner("another-entrant"))
    }

    @Test
    fun cannotMessageOwner_asTheOwner() {
        assertFalse(samsStay.canMessageOwner("priya"))
    }

    @Test
    fun cannotMessageOwner_whenEntrantBookedTheirOwnCampsite() {
        assertFalse(samsStay.copy(ownerId = "sam").canMessageOwner("sam"))
    }

    @Test
    fun cannotMessageOwner_whenOwnerIdIsBlank() {
        assertFalse(samsStay.copy(ownerId = "").canMessageOwner("sam"))
    }

    @Test
    fun isActive_whenConfirmedAndNotCheckedOut() {
        assertTrue(mayEightToTen.isActive(today))
    }

    @Test
    fun isActive_onCheckOutDay() {
        assertTrue(mayEightToTen.isActive(LocalDate.parse("2027-05-10")))
    }

    @Test
    fun isPast_afterCheckOut() {
        assertFalse(mayEightToTen.isActive(LocalDate.parse("2027-05-11")))
    }

    @Test
    fun isPast_whenCancelledOrRejected() {
        assertFalse(mayEightToTen.copy(status = ReservationStatus.CANCELLED).isActive(today))
        assertFalse(mayEightToTen.copy(status = ReservationStatus.REJECTED).isActive(today))
    }

    @Test
    fun isCompleted_afterCheckOut() {
        assertTrue(mayEightToTen.isCompleted(LocalDate.parse("2027-05-11")))
    }

    @Test
    fun isPast_whenCompletedAfterCheckOut() {
        val afterCheckOut = LocalDate.parse("2027-05-11")
        assertTrue(mayEightToTen.isPast(afterCheckOut))
    }

    @Test
    fun isPast_whenCancelledOrRejectedRegardlessOfDates() {
        val beforeCheckIn = LocalDate.parse("2027-05-01")
        assertTrue(mayEightToTen.copy(status = ReservationStatus.CANCELLED).isPast(beforeCheckIn))
        assertTrue(mayEightToTen.copy(status = ReservationStatus.REJECTED).isPast(beforeCheckIn))
    }

    @Test
    fun isNotPast_whenConfirmedAndNotCompleted() {
        assertFalse(mayEightToTen.isPast(today))
        assertFalse(mayEightToTen.isPast(LocalDate.parse("2027-05-10")))
    }

    @Test
    fun isNotCompleted_onCheckOutDay() {
        assertFalse(mayEightToTen.isCompleted(LocalDate.parse("2027-05-10")))
    }

    @Test
    fun isNotCompleted_duringTheStayOrBeforeCheckIn() {
        assertFalse(mayEightToTen.isCompleted(today))
        assertFalse(mayEightToTen.isCompleted(LocalDate.parse("2027-05-01")))
    }

    @Test
    fun isNotCompleted_whenCancelledOrRejected() {
        val afterCheckOut = LocalDate.parse("2027-05-11")
        val cancelled = mayEightToTen.copy(status = ReservationStatus.CANCELLED)
        val rejected = mayEightToTen.copy(status = ReservationStatus.REJECTED)
        assertFalse(cancelled.isCompleted(afterCheckOut))
        assertFalse(rejected.isCompleted(afterCheckOut))
    }

    @Test
    fun isCompletedAndIsActive_areNeverBothTrue() {
        for (status in ReservationStatus.entries) {
            val reservation = mayEightToTen.copy(status = status)
            var day = LocalDate.parse("2027-05-01")
            while (!day.isAfter(LocalDate.parse("2027-05-20"))) {
                assertFalse(
                    "$status on $day",
                    reservation.isCompleted(day) && reservation.isActive(day),
                )
                day = day.plusDays(1)
            }
        }
    }

    private val edmonton = ZoneId.of("America/Edmonton")

    private val junFourToSix = Reservation(
        id = "res-20417",
        reservationNumber = "R-20417",
        userId = "sam",
        ownerId = "priya",
        campsiteId = "bow-river",
        campsiteName = "Bow River Sites",
        checkIn = "2027-06-04",
        checkOut = "2027-06-06",
        groupSize = 3,
        totalPriceCents = 9_000,
        status = ReservationStatus.CANCELLED,
        statusChangedAt = Instant.parse("2027-04-22T18:30:00Z").toEpochMilli(),
    )

    private val mayEightToTenRejected = junFourToSix.copy(
        id = "res-20388",
        reservationNumber = "R-20388",
        checkIn = "2027-05-08",
        checkOut = "2027-05-10",
        totalPriceCents = 6_550,
        status = ReservationStatus.REJECTED,
        statusChangedAt = Instant.parse("2027-04-20T16:00:00Z").toEpochMilli(),
        rejectionReason = "Forest fire warning",
    )

    @Test
    fun isCancelledOrRejected_whenCancelled() {
        assertTrue(junFourToSix.isCancelledOrRejected)
    }

    @Test
    fun isCancelledOrRejected_whenRejected() {
        assertTrue(mayEightToTenRejected.isCancelledOrRejected)
    }

    @Test
    fun isNotCancelledOrRejected_whenConfirmedWithPastCheckOut() {
        val completed = junFourToSix.copy(
            checkIn = "2027-01-08",
            checkOut = "2027-01-10",
            status = ReservationStatus.CONFIRMED,
        )
        assertTrue(completed.isCompleted(LocalDate.parse("2027-06-01")))
        assertFalse(completed.isCancelledOrRejected)
    }

    @Test
    fun isNotCancelledOrRejected_whenConfirmedWithFutureCheckOut() {
        val upcoming = junFourToSix.copy(status = ReservationStatus.CONFIRMED)
        assertTrue(upcoming.isActive(LocalDate.parse("2027-05-01")))
        assertFalse(upcoming.isCancelledOrRejected)
    }

    @Test
    fun statusChangeLabel_whenCancelled() {
        assertEquals("cancelled Apr 22", junFourToSix.statusChangeLabel(edmonton, Locale.US))
    }

    @Test
    fun statusChangeLabel_whenRejected() {
        assertEquals("rejected Apr 20", mayEightToTenRejected.statusChangeLabel(edmonton, Locale.US))
    }

    @Test
    fun statusChangeLabel_isNullWhenConfirmed() {
        assertNull(junFourToSix.copy(status = ReservationStatus.CONFIRMED).statusChangeLabel(edmonton, Locale.US))
    }

    @Test
    fun statusChangeLabel_usesTheGivenTimeZone() {
        val justAfterMidnightUtc = junFourToSix.copy(
            statusChangedAt = Instant.parse("2027-04-23T03:15:00Z").toEpochMilli(),
        )
        assertEquals("cancelled Apr 23", justAfterMidnightUtc.statusChangeLabel(ZoneOffset.UTC, Locale.US))
        assertEquals("cancelled Apr 22", justAfterMidnightUtc.statusChangeLabel(edmonton, Locale.US))
    }

    @Test
    fun statusChangeLabel_withoutAStatusChangeTime_hasNoDay() {
        assertEquals("rejected", mayEightToTenRejected.copy(statusChangedAt = 0).statusChangeLabel(edmonton, Locale.US))
    }

    @Test
    fun canCancel_beforeCheckIn() {
        assertTrue(mayEightToTen.canCancel(LocalDate.parse("2027-05-01")))
    }

    @Test
    fun canCancel_onCheckInDay() {
        assertTrue(mayEightToTen.canCancel(LocalDate.parse("2027-05-08")))
    }

    @Test
    fun cannotCancel_afterCheckInHasPassed() {
        assertFalse(mayEightToTen.canCancel(today))
    }

    @Test
    fun cannotCancel_whenAlreadyCancelledOrRejected() {
        val early = LocalDate.parse("2027-05-01")
        assertFalse(mayEightToTen.copy(status = ReservationStatus.CANCELLED).canCancel(early))
        assertFalse(mayEightToTen.copy(status = ReservationStatus.REJECTED).canCancel(early))
    }

    @Test
    fun cannotCancel_whenCheckInCantBeRead() {
        assertFalse(mayEightToTen.copy(checkIn = "").canCancel(today))
    }

    @Test
    fun canReject_whenConfirmedAndCheckOutIsAhead() {
        assertTrue(mayEightToTen.canReject(today))
    }

    @Test
    fun canReject_onCheckOutDay() {
        assertTrue(mayEightToTen.canReject(LocalDate.parse("2027-05-10")))
    }

    @Test
    fun cannotReject_afterCheckOut() {
        assertFalse(mayEightToTen.canReject(LocalDate.parse("2027-05-11")))
    }

    @Test
    fun cannotReject_whenCancelled() {
        assertFalse(mayEightToTen.copy(status = ReservationStatus.CANCELLED).canReject(today))
    }

    @Test
    fun cannotReject_whenAlreadyRejected() {
        assertFalse(mayEightToTen.copy(status = ReservationStatus.REJECTED).canReject(today))
    }

    @Test
    fun cannotReject_whenCheckOutCantBeRead() {
        assertFalse(mayEightToTen.copy(checkOut = "").canReject(today))
    }

    @Test
    fun rejectionReason_isValidWithText() {
        assertTrue(Reservation.isValidRejectionReason("Forest fire warning"))
    }

    @Test
    fun rejectionReason_isValidWithSpacesAround() {
        assertTrue(Reservation.isValidRejectionReason("  Forest fire warning  "))
    }

    @Test
    fun rejectionReason_isInvalidWhenEmptyOrBlank() {
        assertFalse(Reservation.isValidRejectionReason(""))
        assertFalse(Reservation.isValidRejectionReason("   "))
    }

    @Test
    fun nights_runFromCheckInToTheNightBeforeCheckOut() {
        assertEquals(listOf("2027-05-08", "2027-05-09"), mayEightToTen.nights())
    }

    @Test
    fun canRateCampsite_whenCompletedStayAtCampsite() {
        val res = mayEightToTen.copy(campsiteId = "campsite-1")
        val afterCheckOut = LocalDate.parse("2027-05-11")
        assertTrue(res.canRateCampsite("campsite-1", afterCheckOut))
    }

    @Test
    fun cannotRateCampsite_whenCampsiteIdDoesNotMatch() {
        val res = mayEightToTen.copy(campsiteId = "campsite-1")
        val afterCheckOut = LocalDate.parse("2027-05-11")
        assertFalse(res.canRateCampsite("campsite-2", afterCheckOut))
    }

    @Test
    fun cannotRateCampsite_onCheckOutDayOrDuringStay() {
        val res = mayEightToTen.copy(campsiteId = "campsite-1")
        assertFalse(res.canRateCampsite("campsite-1", LocalDate.parse("2027-05-10")))
        assertFalse(res.canRateCampsite("campsite-1", today))
    }

    @Test
    fun cannotRateCampsite_whenCancelledOrRejected() {
        val afterCheckOut = LocalDate.parse("2027-05-11")
        val cancelled = mayEightToTen.copy(
            campsiteId = "campsite-1",
            status = ReservationStatus.CANCELLED,
        )
        val rejected = mayEightToTen.copy(
            campsiteId = "campsite-1",
            status = ReservationStatus.REJECTED,
        )
        assertFalse(cancelled.canRateCampsite("campsite-1", afterCheckOut))
        assertFalse(rejected.canRateCampsite("campsite-1", afterCheckOut))
    }

    @Test
    fun statusNotice_forCancelledReservation_createsCancellationNotification() {
        val cancelled = mayEightToTen.copy(
            id = "res-101",
            userId = "sam",
            campsiteId = "site-bow",
            campsiteName = "Bow River Sites",
            checkIn = "2027-05-08",
            checkOut = "2027-05-10",
            status = ReservationStatus.CANCELLED,
        )
        val notice = cancelled.statusNotice(1_700_000_000_000L)

        assertEquals("cancelled_res-101", notice.id)
        assertEquals("sam", notice.recipientId)
        assertEquals("system", notice.senderId)
        assertEquals("site-bow", notice.campsiteId)
        assertEquals("res-101", notice.reservationId)
        assertEquals(NotificationType.RESERVATION_CANCELLED, notice.type)
        assertEquals("Reservation cancelled", notice.title)
        assertEquals("Bow River Sites: 2027-05-08 to 2027-05-10", notice.message)
        assertEquals(1_700_000_000_000L, notice.createdAt)
    }
}
