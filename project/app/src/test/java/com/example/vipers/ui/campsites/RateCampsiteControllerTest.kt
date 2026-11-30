/*
 * RateCampsiteControllerTest.kt
 * Unit tests for RateCampsiteController (US 01.13.01, US 01.13.02, mockup E09).
 * Tests eligibility (completed stay required), loading previous ratings and reviews,
 * star selection, review validation, review submission, and error handling.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeRatingRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.Rating
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.repository.RatingRepository
import com.example.vipers.domain.repository.ReservationRepository
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RateCampsiteControllerTest {

    private val today = LocalDate.parse("2027-05-15")
    private val campsiteId = "campsite-1"
    private val userId = "entrant-sam"

    private val sampleCampsite = Campsite(
        id = campsiteId,
        name = "Two Jack Main",
        ratingSum = 0,
        ratingCount = 0,
    )

    private val completedReservation = Reservation(
        id = "res-1",
        userId = userId,
        campsiteId = campsiteId,
        campsiteName = "Two Jack Main",
        checkIn = "2027-05-01",
        checkOut = "2027-05-05",
        status = ReservationStatus.CONFIRMED,
    )

    @Test
    fun fetchData_entrantWithCompletedStay_canRate() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertTrue(controller.canRate)
        assertNull(controller.existingRating)
        assertEquals(5, controller.selectedStars)
        assertFalse(controller.loading)
        assertNull(controller.loadError)
    }

    @Test
    fun fetchData_entrantWithActiveStay_cannotRate() = runBlocking {
        val activeReservation = completedReservation.copy(
            checkIn = "2027-05-14",
            checkOut = "2027-05-20",
        )
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(activeReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertFalse(controller.canRate)
    }

    @Test
    fun fetchData_entrantWithCancelledOrRejectedStay_cannotRate() = runBlocking {
        val cancelled = completedReservation.copy(
            id = "res-cancelled",
            status = ReservationStatus.CANCELLED,
        )
        val rejected = completedReservation.copy(
            id = "res-rejected",
            status = ReservationStatus.REJECTED,
        )
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(cancelled, rejected))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertFalse(controller.canRate)
    }

    @Test
    fun fetchData_entrantWithStayAtDifferentCampsite_cannotRate() = runBlocking {
        val otherCampsiteStay = completedReservation.copy(campsiteId = "other-campsite")
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(otherCampsiteStay))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertFalse(controller.canRate)
    }

    @Test
    fun fetchData_loadsExistingRating_andPreselectsStars() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val existingRating = Rating(
            id = Rating.docId(campsiteId, userId),
            campsiteId = campsiteId,
            userId = userId,
            stars = 3,
        )
        val ratingRepo = FakeRatingRepository(campsiteRepo, listOf(existingRating))
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertTrue(controller.canRate)
        assertEquals(existingRating, controller.existingRating)
        assertEquals(3, controller.selectedStars)
    }

    @Test
    fun selectStars_updatesSelectedStarsWithinRange() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        controller.selectStars(2)
        assertEquals(2, controller.selectedStars)

        controller.selectStars(4)
        assertEquals(4, controller.selectedStars)

        // Invalid values ignored
        controller.selectStars(0)
        assertEquals(4, controller.selectedStars)
        controller.selectStars(6)
        assertEquals(4, controller.selectedStars)
    }

    @Test
    fun saveRating_savesNewRating_andUpdatesCampsiteTotals() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        controller.selectStars(4)
        val success = controller.saveRating()

        assertTrue(success)
        assertTrue(controller.isSubmitted)
        assertEquals(4, controller.existingRating?.stars)
        assertNull(controller.saveError)

        val updatedCampsite = campsiteRepo.getCampsite(campsiteId)!!
        assertEquals(4, updatedCampsite.ratingSum)
        assertEquals(1, updatedCampsite.ratingCount)
    }

    @Test
    fun saveRating_ratingAgainReplacesOldRating() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        controller.selectStars(2)
        controller.saveRating()

        controller.selectStars(5)
        val secondSave = controller.saveRating()

        assertTrue(secondSave)
        assertEquals(5, controller.existingRating?.stars)

        val updatedCampsite = campsiteRepo.getCampsite(campsiteId)!!
        assertEquals(5, updatedCampsite.ratingSum)
        assertEquals(1, updatedCampsite.ratingCount)
    }

    @Test
    fun saveRating_failsWhenNotEligible() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository() // no reservations

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        val success = controller.saveRating()

        assertFalse(success)
        assertFalse(controller.isSubmitted)
        assertEquals("Only entrants with a completed stay can rate.", controller.saveError)
    }

    @Test
    fun saveRating_whenRateCampsiteThrows_setsErrorAndReturnsFalse() = runBlocking {
        val failingRatingRepo = object : RatingRepository by FakeRatingRepository() {
            override suspend fun rateCampsite(
                campsiteId: String,
                userId: String,
                stars: Int,
                reviewText: String?,
                now: Long,
            ): Rating {
                throw RuntimeException("Network error")
            }
        }
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        val controller = RateCampsiteController(
            ratingRepository = failingRatingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        val success = controller.saveRating()

        assertFalse(success)
        assertFalse(controller.isSubmitted)
        assertFalse(controller.submitting)
        assertEquals(
            "Couldn't save. Check your connection and try again.",
            controller.saveError,
        )
    }

    @Test
    fun fetchData_whenReservationRepositoryThrows_setsLoadError() = runBlocking {
        val failingReservationRepo =
            object : ReservationRepository by FakeReservationRepository() {
                override suspend fun getReservationsForUser(userId: String): List<Reservation> {
                throw RuntimeException("Network error")
            }
        }
        val controller = RateCampsiteController(
            ratingRepository = FakeRatingRepository(),
            reservationRepository = failingReservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertFalse(controller.loading)
        assertFalse(controller.canRate)
        assertEquals(
            "Couldn't load rating. Check your connection and try again.",
            controller.loadError,
        )
    }

    @Test
    fun fetchData_loadsExistingReviewText() = runBlocking {
        val existing = Rating(
            id = "${campsiteId}_$userId",
            campsiteId = campsiteId,
            userId = userId,
            stars = 4,
            reviewText = "Great trees and spacious site.",
            createdAt = 1_000_000L,
        )
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo, initial = listOf(existing))
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertEquals("Great trees and spacious site.", controller.reviewText)
        assertEquals(4, controller.selectedStars)
    }

    @Test
    fun fetchData_withRemovedExistingReview_doesNotPreFillReviewText() = runBlocking {
        val existing = Rating(
            id = "${campsiteId}_$userId",
            campsiteId = campsiteId,
            userId = userId,
            stars = 4,
            reviewText = "This review was removed by admin",
            createdAt = 1_000_000L,
            reviewRemoved = true,
        )
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo, initial = listOf(existing))
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        assertEquals("", controller.reviewText)
        assertEquals(4, controller.selectedStars)
        assertEquals(existing, controller.existingRating)
    }

    @Test
    fun updateReviewText_updatesControllerReviewTextState() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        controller.updateReviewText("Lovely campfire area!")
        assertEquals("Lovely campfire area!", controller.reviewText)
    }

    @Test
    fun saveRating_withReviewText_persistsReview() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        controller.selectStars(5)
        controller.updateReviewText("Spotless bathrooms and very quiet at night.")
        val success = controller.saveRating(now = 2_000_000L)

        assertTrue(success)
        assertTrue(controller.isSubmitted)
        assertEquals(5, controller.existingRating?.stars)
        assertEquals(
            "Spotless bathrooms and very quiet at night.",
            controller.existingRating?.reviewText,
        )
        assertEquals(2_000_000L, controller.existingRating?.createdAt)
    }

    @Test
    fun postReview_emptyOrBlankReview_failsWithValidationError() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        // Empty string
        val emptyResult = controller.postReview("")
        assertFalse(emptyResult)
        assertEquals("Review cannot be empty.", controller.saveError)

        // Whitespace only
        val blankResult = controller.postReview("   \n\t  ")
        assertFalse(blankResult)
        assertEquals("Review cannot be empty.", controller.saveError)
    }

    @Test
    fun postReview_validReview_savesReviewAndReplacesPrevious() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        val controller = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = campsiteId,
        )
        controller.fetchData(today)

        controller.selectStars(4)
        val firstSave = controller.postReview("First stay was good.", now = 1000L)
        assertTrue(firstSave)
        assertEquals("First stay was good.", controller.existingRating?.reviewText)

        // Post again replaces the old review
        controller.selectStars(5)
        val secondSave = controller.postReview("Returned and it was amazing!", now = 2000L)
        assertTrue(secondSave)
        assertEquals("Returned and it was amazing!", controller.existingRating?.reviewText)
        assertEquals(5, controller.existingRating?.stars)
        assertEquals(2000L, controller.existingRating?.createdAt)

        val allRatings = ratingRepo.getRatingsForCampsite(campsiteId)
        assertEquals(1, allRatings.size)
        assertEquals("Returned and it was amazing!", allRatings[0].reviewText)
    }
}
