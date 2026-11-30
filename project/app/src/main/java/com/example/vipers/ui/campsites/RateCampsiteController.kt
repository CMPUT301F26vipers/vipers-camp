/*
 * RateCampsiteController.kt
 * Controller (a ViewModel) for rating a campsite and posting a review (US 01.13.01, US 01.13.02).
 * Checks if the entrant has a completed stay at the campsite, manages the selected star rating
 * and review text, and submits or replaces the rating and review.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.vipers.CampApp
import com.example.vipers.domain.model.Rating
import com.example.vipers.domain.repository.RatingRepository
import com.example.vipers.domain.repository.ReservationRepository
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Manages the entrant's rating and review for [campsiteId] (US 01.13.01, US 01.13.02).
 *
 * @param ratingRepository Where ratings and reviews are saved and loaded.
 * @param reservationRepository Where reservations are checked for completed stays.
 * @param userId Device ID of the entrant.
 * @param campsiteId The campsite being rated.
 */
class RateCampsiteController(
    private val ratingRepository: RatingRepository,
    private val reservationRepository: ReservationRepository,
    val userId: String,
    val campsiteId: String,
) : ViewModel() {

    /** True if the entrant has a completed stay at this campsite and is eligible to rate. */
    var canRate by mutableStateOf(false)
        private set

    /** The existing rating given by this entrant, or null if not yet rated. */
    var existingRating by mutableStateOf<Rating?>(null)
        private set

    /** The selected stars (1 to 5), defaults to 5 or the existing rating's stars. */
    var selectedStars by mutableIntStateOf(5)
        private set

    /** The written review text entered by the entrant (US 01.13.02). */
    var reviewText by mutableStateOf("")
        private set

    /** True while checking eligibility and loading existing rating. */
    var loading by mutableStateOf(true)
        private set

    /** True while saving a rating. */
    var submitting by mutableStateOf(false)
        private set

    /** Fixed error text if loading fails. */
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Fixed error text if saving fails. */
    var saveError by mutableStateOf<String?>(null)
        private set

    /** True once rating has been successfully saved. */
    var isSubmitted by mutableStateOf(false)
        private set

    /** Loads eligibility and any existing rating in the background. */
    fun loadData() {
        viewModelScope.launch { fetchData() }
    }

    /**
     * Checks if the entrant has at least one completed stay at [campsiteId] on [today]
     * using [Reservation.canRateCampsite], and fetches any existing rating and review.
     */
    suspend fun fetchData(today: LocalDate = LocalDate.now()) {
        loading = true
        loadError = null
        try {
            val userReservations = reservationRepository.getReservationsForUser(userId)
            canRate = userReservations.any { it.canRateCampsite(campsiteId, today) }

            val rating = ratingRepository.getRating(campsiteId, userId)
            existingRating = rating
            if (rating != null) {
                selectedStars = rating.stars
                reviewText = if (rating.reviewRemoved) "" else rating.reviewText.orEmpty()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = "Couldn't load rating. Check your connection and try again."
        } finally {
            loading = false
        }
    }

    /** Sets the user's chosen star rating (1 to 5). */
    fun selectStars(stars: Int) {
        if (stars in 1..5) {
            selectedStars = stars
        }
    }

    /** Updates the review text entered by the entrant (US 01.13.02). */
    fun updateReviewText(text: String) {
        reviewText = text
    }

    /** Submits the selected rating and review in the background. */
    fun submitRating(onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            if (saveRating()) {
                onSuccess()
            }
        }
    }

    /**
     * Saves or updates the rating with [selectedStars] and [reviewText].
     * Returns true if successful, false otherwise.
     */
    suspend fun saveRating(now: Long = System.currentTimeMillis()): Boolean {
        if (!canRate) {
            saveError = "Only entrants with a completed stay can rate."
            return false
        }
        submitting = true
        saveError = null
        return try {
            val cleanReview = reviewText.trim().ifEmpty { null }
            val saved = ratingRepository.rateCampsite(
                campsiteId = campsiteId,
                userId = userId,
                stars = selectedStars,
                reviewText = cleanReview,
                now = now,
            )
            existingRating = saved
            isSubmitted = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            saveError = "Couldn't save. Check your connection and try again."
            false
        } finally {
            submitting = false
        }
    }

    /**
     * Posts a written review for the campsite (US 01.13.02).
     * Validates that the review is not empty using [Rating.isValidReview].
     */
    suspend fun postReview(text: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!Rating.isValidReview(text)) {
            saveError = "Review cannot be empty."
            return false
        }
        reviewText = text.trim()
        return saveRating(now)
    }

    companion object {
        /** Factory for creating the controller from Compose. */
        fun factory(campsiteId: String) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CampApp
                RateCampsiteController(
                    ratingRepository = app.container.ratingRepository,
                    reservationRepository = app.container.reservationRepository,
                    userId = app.container.deviceId,
                    campsiteId = campsiteId,
                )
            }
        }
    }
}
