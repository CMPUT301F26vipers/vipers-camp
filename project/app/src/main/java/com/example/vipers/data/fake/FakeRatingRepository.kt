/*
 * FakeRatingRepository.kt
 * An in-memory RatingRepository for unit and intent tests (Repository pattern, US 01.13.01,
 * US 01.13.02). Updates FakeCampsiteRepository's rating totals when ratings are added or replaced.
 * Known issues: none.
 */
package com.example.vipers.data.fake

import com.example.vipers.domain.model.Rating
import com.example.vipers.domain.repository.RatingRepository

/** Keeps ratings in a map instead of Firestore. */
class FakeRatingRepository(
    private val campsiteRepository: FakeCampsiteRepository? = null,
    initial: List<Rating> = emptyList(),
) : RatingRepository {

    private val ratings = initial.associateBy { it.id }.toMutableMap()

    override suspend fun getRating(campsiteId: String, userId: String): Rating? =
        ratings[Rating.docId(campsiteId, userId)]

    override suspend fun rateCampsite(
        campsiteId: String,
        userId: String,
        stars: Int,
        reviewText: String?,
        now: Long,
    ): Rating {
        require(stars in 1..5) { "Stars must be between 1 and 5" }
        val id = Rating.docId(campsiteId, userId)
        val existing = ratings[id]
        val oldStars = existing?.stars ?: 0
        val diffSum = stars - oldStars
        val diffCount = if (existing == null) 1 else 0

        val cleanReview = reviewText?.trim()?.ifEmpty { null }
        val wasReviewRemoved = existing?.reviewRemoved ?: false
        val oldReview = existing?.reviewText
        val keepReviewRemoved = wasReviewRemoved &&
            (cleanReview == null || cleanReview == oldReview)
        val savedReview = if (keepReviewRemoved && cleanReview == null) oldReview else cleanReview

        val rating = Rating(
            id = id,
            campsiteId = campsiteId,
            userId = userId,
            stars = stars,
            reviewText = savedReview,
            createdAt = now,
            reviewRemoved = keepReviewRemoved,
        )
        ratings[id] = rating

        campsiteRepository?.let { repo ->
            val campsite = repo.getCampsite(campsiteId)
            if (campsite != null) {
                repo.updateRatingStats(
                    campsiteId = campsiteId,
                    ratingSum = campsite.ratingSum + diffSum,
                    ratingCount = campsite.ratingCount + diffCount,
                )
            }
        }

        return rating
    }

    override suspend fun getRatingsForCampsite(campsiteId: String): List<Rating> =
        ratings.values.filter { it.campsiteId == campsiteId }

    override suspend fun removeReview(campsiteId: String, userId: String): Boolean {
        val id = Rating.docId(campsiteId, userId)
        val existing = ratings[id] ?: return false
        if (existing.reviewRemoved) return false
        ratings[id] = existing.copy(reviewRemoved = true)
        return true
    }
}
