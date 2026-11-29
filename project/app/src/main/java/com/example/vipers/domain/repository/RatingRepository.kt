/*
 * RatingRepository.kt
 * What the app can do with campsite ratings, without saying how they are stored
 * (Repository pattern, US 01.13.01). Stored in the Firestore "ratings" collection.
 * Known issues: none.
 */
package com.example.vipers.domain.repository

import com.example.vipers.domain.model.Rating

/** Saves and loads campsite [Rating]s. Document ID is "campsiteId_userId". */
interface RatingRepository {

    /** Returns the entrant's [Rating] for [campsiteId], or null if not yet rated. */
    suspend fun getRating(campsiteId: String, userId: String): Rating?

    /**
     * Saves or replaces a rating of [stars] (1–5) for [campsiteId] by [userId].
     * In the same transaction, updates the campsite's ratingSum and ratingCount.
     */
    suspend fun rateCampsite(campsiteId: String, userId: String, stars: Int): Rating

    /** All ratings given to [campsiteId]. */
    suspend fun getRatingsForCampsite(campsiteId: String): List<Rating>
}
