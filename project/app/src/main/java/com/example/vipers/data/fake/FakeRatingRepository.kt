/*
 * FakeRatingRepository.kt
 * An in-memory RatingRepository for unit and intent tests (Repository pattern, US 01.13.01,
 * US 01.13.02, US 03.09.01, US 03.10.01). Updates FakeCampsiteRepository's rating totals when
 * ratings are added, replaced or removed.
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

    override suspend fun getRating(campsiteId: String, userId: String): Rating? {
        val rating = ratings[Rating.docId(campsiteId, userId)] ?: return null
        return if (!rating.ratingRemoved) rating else null
    }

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
        val wasActive = existing != null && !existing.ratingRemoved
        val oldStars = if (wasActive) existing!!.stars else 0
        val diffSum = stars - oldStars
        val diffCount = if (!wasActive) 1 else 0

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
            ratingRemoved = false,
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

    override suspend fun removeRating(campsiteId: String, userId: String): Boolean {
        val id = Rating.docId(campsiteId, userId)
        val existing = ratings[id] ?: return false
        if (existing.ratingRemoved) return false

        val updated = existing.copy(ratingRemoved = true)
        ratings[id] = updated

        campsiteRepository?.let { repo ->
            val campsite = repo.getCampsite(campsiteId)
            if (campsite != null) {
                repo.updateRatingStats(
                    campsiteId = campsiteId,
                    ratingSum = maxOf(0, campsite.ratingSum - existing.stars),
                    ratingCount = maxOf(0, campsite.ratingCount - 1),
                )
            }
        }
        return true
    }

    override suspend fun getRatingsForCampsite(
        campsiteId: String,
        includeRemoved: Boolean,
    ): List<Rating> {
        val list = ratings.values.filter { it.campsiteId == campsiteId }
        return if (includeRemoved) list else list.filter { !it.ratingRemoved }
    }

    override suspend fun removeReview(campsiteId: String, userId: String): Boolean {
        val id = Rating.docId(campsiteId, userId)
        val existing = ratings[id] ?: return false
        if (existing.reviewRemoved) return false
        ratings[id] = existing.copy(reviewRemoved = true)
        return true
    }
}
