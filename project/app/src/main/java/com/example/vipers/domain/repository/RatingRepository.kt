/*
 * RatingRepository.kt
 * What the app can do with campsite ratings and reviews, without saying how they are stored
 * (Repository pattern, US 01.13.01, US 01.13.02). Stored in the Firestore "ratings" collection.
 * Known issues: none.
 */
package com.example.vipers.domain.repository

import com.example.vipers.domain.model.Rating

/** Saves and loads campsite [Rating]s. Document ID is "campsiteId_userId". */
interface RatingRepository {

    /** Returns the entrant's [Rating] for [campsiteId], or null if not yet rated. */
    suspend fun getRating(campsiteId: String, userId: String): Rating?

    /**
     * Saves or replaces a rating of [stars] (1–5) and optional [reviewText] for [campsiteId]
     * by [userId] at timestamp [now].
     * In the same transaction, updates the campsite's ratingSum and ratingCount.
     */
    suspend fun rateCampsite(
        campsiteId: String,
        userId: String,
        stars: Int,
        reviewText: String? = null,
        now: Long = System.currentTimeMillis(),
    ): Rating

    /** All ratings given to [campsiteId]. */
    suspend fun getRatingsForCampsite(campsiteId: String): List<Rating>

    /**
     * Soft-deletes a review written by [userId] on [campsiteId] (US 03.10.01).
     * Sets `removed = true`, leaving the star rating intact. Returns true if successful.
     */
    suspend fun removeReview(campsiteId: String, userId: String): Boolean
}
