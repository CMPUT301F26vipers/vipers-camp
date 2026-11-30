/*
 * RatingRepository.kt
 * What the app can do with campsite ratings and reviews, without saying how they are stored
 * (Repository pattern, US 01.13.01, US 01.13.02, US 03.09.01, US 03.10.01).
 * Stored in the Firestore "ratings" collection.
 * Known issues: none.
 */
package com.example.vipers.domain.repository

import com.example.vipers.domain.model.Rating

/** Saves, loads and removes campsite [Rating]s. Document ID is "campsiteId_userId". */
interface RatingRepository {

    /** Returns the entrant's [Rating] for [campsiteId], or null if not yet rated or removed. */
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

    /**
     * Removes an entrant's rating for [campsiteId] by [userId] (US 03.09.01).
     * In the same transaction, subtracts the rating's stars from the campsite's ratingSum,
     * decrements ratingCount, and marks the rating removed.
     *
     * @return true if the rating was found and removed, false if not found or already removed.
     */
    suspend fun removeRating(campsiteId: String, userId: String): Boolean

    /**
     * All ratings given to [campsiteId].
     *
     * @param includeRemoved If false, only active (non-removed) ratings are returned.
     */
    suspend fun getRatingsForCampsite(
        campsiteId: String,
        includeRemoved: Boolean = false,
    ): List<Rating>

    /**
     * Soft-deletes a review written by [userId] on [campsiteId] (US 03.10.01).
     * Sets `reviewRemoved = true`, leaving the star rating intact. Returns true if successful.
     */
    suspend fun removeReview(campsiteId: String, userId: String): Boolean
}
