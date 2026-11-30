/*
 * FirestoreRatingRepository.kt
 * The real RatingRepository: saves, loads and removes campsite ratings in the Firestore "ratings"
 * collection (Repository pattern, US 01.13.01, US 01.13.02, US 03.09.01, US 03.10.01).
 * Known issues: none.
 */
package com.example.vipers.data.firestore

import com.example.vipers.domain.model.Rating
import com.example.vipers.domain.repository.RatingRepository
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Stores ratings in Firestore. */
class FirestoreRatingRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) : RatingRepository {

    private val ratings = db.collection("ratings")
    private val campsites = db.collection("campsites")

    override suspend fun getRating(campsiteId: String, userId: String): Rating? {
        val docId = Rating.docId(campsiteId, userId)
        val snap = ratings.document(docId).get().await()
        if (!snap.exists()) return null
        val rating = snap.toRating()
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
        val docId = Rating.docId(campsiteId, userId)
        val ratingDoc = ratings.document(docId)
        val campsiteDoc = campsites.document(campsiteId)

        return db.runTransaction { tx ->
            val ratingSnap = tx.get(ratingDoc)
            val campsiteSnap = tx.get(campsiteDoc)

            val currentSum = (campsiteSnap.getLong("ratingSum") ?: 0L).toInt()
            val currentCount = (campsiteSnap.getLong("ratingCount") ?: 0L).toInt()

            val wasActive = ratingSnap.exists() &&
                !(ratingSnap.getBoolean("ratingRemoved") ?: false)
            val (newSum, newCount) = if (wasActive) {
                val oldStars = (ratingSnap.getLong("stars") ?: 0L).toInt()
                (currentSum - oldStars + stars) to currentCount
            } else {
                (currentSum + stars) to (currentCount + 1)
            }

            val cleanReview = reviewText?.trim()?.ifEmpty { null }
            val wasReviewRemoved = ratingSnap.exists() &&
                (ratingSnap.getBoolean("reviewRemoved")
                    ?: ratingSnap.getBoolean("removed") ?: false)
            val oldReview = if (ratingSnap.exists()) ratingSnap.getString("reviewText") else null
            val keepReviewRemoved = wasReviewRemoved &&
                (cleanReview == null || cleanReview == oldReview)
            val savedReview =
                if (keepReviewRemoved && cleanReview == null) oldReview else cleanReview

            val rating = Rating(
                id = docId,
                campsiteId = campsiteId,
                userId = userId,
                stars = stars,
                reviewText = savedReview,
                createdAt = now,
                reviewRemoved = keepReviewRemoved,
                ratingRemoved = false,
            )

            tx.set(ratingDoc, rating.toMap())
            if (campsiteSnap.exists()) {
                tx.update(campsiteDoc, mapOf("ratingSum" to newSum, "ratingCount" to newCount))
            }
            rating
        }.await()
    }

    override suspend fun removeRating(campsiteId: String, userId: String): Boolean {
        val docId = Rating.docId(campsiteId, userId)
        val ratingDoc = ratings.document(docId)
        val campsiteDoc = campsites.document(campsiteId)

        return db.runTransaction { tx ->
            val ratingSnap = tx.get(ratingDoc)
            if (!ratingSnap.exists()) return@runTransaction false
            val isRemoved = ratingSnap.getBoolean("ratingRemoved") ?: false
            if (isRemoved) return@runTransaction false

            val stars = (ratingSnap.getLong("stars") ?: 0L).toInt()
            val campsiteSnap = tx.get(campsiteDoc)
            val currentSum = (campsiteSnap.getLong("ratingSum") ?: 0L).toInt()
            val currentCount = (campsiteSnap.getLong("ratingCount") ?: 0L).toInt()

            val newSum = maxOf(0, currentSum - stars)
            val newCount = maxOf(0, currentCount - 1)

            tx.update(ratingDoc, "ratingRemoved", true)
            if (campsiteSnap.exists()) {
                tx.update(campsiteDoc, mapOf("ratingSum" to newSum, "ratingCount" to newCount))
            }
            true
        }.await()
    }

    override suspend fun getRatingsForCampsite(
        campsiteId: String,
        includeRemoved: Boolean,
    ): List<Rating> {
        val list = ratings.whereEqualTo("campsiteId", campsiteId)
            .get()
            .await()
            .documents
            .map { it.toRating() }
        return if (includeRemoved) list else list.filter { !it.ratingRemoved }
    }

    override suspend fun removeReview(campsiteId: String, userId: String): Boolean {
        val docId = Rating.docId(campsiteId, userId)
        val docRef = ratings.document(docId)
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) return false
            docRef.update("reviewRemoved", true).await()
            true
        } catch (e: Exception) {
            false
        }
    }
}

/** Turns a Firestore document into a [Rating]. */
fun DocumentSnapshot.toRating(): Rating = Rating(
    id = id,
    campsiteId = getString("campsiteId") ?: "",
    userId = getString("userId") ?: "",
    stars = (getLong("stars") ?: 5L).toInt(),
    reviewText = getString("reviewText"),
    createdAt = getLong("createdAt") ?: 0L,
    reviewRemoved = getBoolean("reviewRemoved") ?: getBoolean("removed") ?: false,
    ratingRemoved = getBoolean("ratingRemoved") ?: false,
)
