/*
 * FakeRatingRepositoryTest.kt
 * Unit tests for FakeRatingRepository (US 01.13.01, US 01.13.02, US 03.09.01, US 03.10.01):
 * saving new ratings, replacing existing ratings, review text persistence, removing ratings,
 * removing reviews, and updating campsite rating totals.
 * Known issues: none.
 */
package com.example.vipers.data

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeRatingRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.Rating
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeRatingRepositoryTest {

    private val sampleCampsite = Campsite(
        id = "campsite-1",
        name = "Two Jack Main",
        ratingSum = 0,
        ratingCount = 0,
    )

    @Test
    fun getRating_whenEmpty_returnsNull() = runBlocking {
        val repo = FakeRatingRepository()
        assertNull(repo.getRating("campsite-1", "user-1"))
    }

    @Test
    fun rateCampsite_savesNewRatingAndUpdatesCampsiteTotals() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        val rating = repo.rateCampsite("campsite-1", "user-1", 4)
        assertEquals("campsite-1_user-1", rating.id)
        assertEquals("campsite-1", rating.campsiteId)
        assertEquals("user-1", rating.userId)
        assertEquals(4, rating.stars)

        val retrieved = repo.getRating("campsite-1", "user-1")
        assertEquals(rating, retrieved)

        val campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(4, campsite.ratingSum)
        assertEquals(1, campsite.ratingCount)
        assertEquals(4.0, campsite.averageRating(), 0.001)
    }

    @Test
    fun rateCampsite_updatesExistingRatingAndReplacesDifference() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        repo.rateCampsite("campsite-1", "user-1", 3)
        repo.rateCampsite("campsite-1", "user-2", 5)

        var campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(8, campsite.ratingSum)
        assertEquals(2, campsite.ratingCount)
        assertEquals(4.0, campsite.averageRating(), 0.001)

        repo.rateCampsite("campsite-1", "user-1", 5)

        val updated = repo.getRating("campsite-1", "user-1")!!
        assertEquals(5, updated.stars)

        campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(10, campsite.ratingSum)
        assertEquals(2, campsite.ratingCount)
        assertEquals(5.0, campsite.averageRating(), 0.001)
    }

    @Test
    fun rateCampsite_rejectsStarsOutOfRange() = runBlocking {
        val repo = FakeRatingRepository()
        try {
            repo.rateCampsite("campsite-1", "user-1", 0)
            fail("Expected IllegalArgumentException for 0 stars")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("1 and 5"))
        }

        try {
            repo.rateCampsite("campsite-1", "user-1", 6)
            fail("Expected IllegalArgumentException for 6 stars")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("1 and 5"))
        }
    }

    @Test
    fun removeRating_removesRatingAndDecrementsCampsiteRatingStats() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        repo.rateCampsite("campsite-1", "user-1", 4)
        repo.rateCampsite("campsite-1", "user-2", 5)

        val initialCampsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(9, initialCampsite.ratingSum)
        assertEquals(2, initialCampsite.ratingCount)

        val removed = repo.removeRating("campsite-1", "user-1")
        assertTrue(removed)

        // campsite totals updated in transaction
        val updatedCampsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(5, updatedCampsite.ratingSum)
        assertEquals(1, updatedCampsite.ratingCount)
        assertEquals(5.0, updatedCampsite.averageRating(), 0.001)

        // rating no longer returned by getRating
        assertNull(repo.getRating("campsite-1", "user-1"))

        // active ratings only include user-2
        val activeRatings = repo.getRatingsForCampsite("campsite-1")
        assertEquals(1, activeRatings.size)
        assertEquals("user-2", activeRatings[0].userId)

        // includeRemoved = true includes the removed rating
        val allRatings = repo.getRatingsForCampsite("campsite-1", includeRemoved = true)
        assertEquals(2, allRatings.size)
        assertTrue(allRatings.first { it.userId == "user-1" }.ratingRemoved)
    }

    @Test
    fun removeRating_whenNotFound_returnsFalse() = runBlocking {
        val repo = FakeRatingRepository()
        val result = repo.removeRating("nonexistent-campsite", "user-1")
        assertFalse(result)
    }

    @Test
    fun removeRating_whenAlreadyRemoved_returnsFalse() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        repo.rateCampsite("campsite-1", "user-1", 3)
        assertTrue(repo.removeRating("campsite-1", "user-1"))
        assertFalse(repo.removeRating("campsite-1", "user-1"))
    }

    @Test
    fun rateCampsite_afterRatingRemoved_treatsAsNewRatingAndIncrementsStatsCorrectly() =
        runBlocking {
            val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
            val repo = FakeRatingRepository(campsiteRepo)

            // Entrant rates 3 stars
            repo.rateCampsite("campsite-1", "user-1", 3)
            var campsite = campsiteRepo.getCampsite("campsite-1")!!
            assertEquals(3, campsite.ratingSum)
            assertEquals(1, campsite.ratingCount)

            // Admin removes rating
            assertTrue(repo.removeRating("campsite-1", "user-1"))
            campsite = campsiteRepo.getCampsite("campsite-1")!!
            assertEquals(0, campsite.ratingSum)
            assertEquals(0, campsite.ratingCount)

            // Entrant rates again with 5 stars: counts as new rating without double subtracting
            repo.rateCampsite("campsite-1", "user-1", 5)
            campsite = campsiteRepo.getCampsite("campsite-1")!!
            assertEquals(5, campsite.ratingSum)
            assertEquals(1, campsite.ratingCount)
            assertEquals(5.0, campsite.averageRating(), 0.001)
        }

    @Test
    fun rateCampsite_savesReviewTextAndTimestamp() = runBlocking {
        val repo = FakeRatingRepository()
        val now = 1_700_000_000_000L

        val rating = repo.rateCampsite(
            campsiteId = "campsite-1",
            userId = "user-1",
            stars = 5,
            reviewText = "Amazing campground with great views!",
            now = now,
        )

        assertEquals("Amazing campground with great views!", rating.reviewText)
        assertEquals(now, rating.createdAt)
        assertEquals(false, rating.reviewRemoved)
        assertEquals(false, rating.ratingRemoved)

        val retrieved = repo.getRating("campsite-1", "user-1")!!
        assertEquals("Amazing campground with great views!", retrieved.reviewText)
        assertEquals(now, retrieved.createdAt)
    }

    @Test
    fun rateCampsite_updatingReplacesPreviousReviewText() = runBlocking {
        val repo = FakeRatingRepository()

        repo.rateCampsite(
            campsiteId = "campsite-1",
            userId = "user-1",
            stars = 4,
            reviewText = "Initial review",
            now = 1000L,
        )

        val updated = repo.rateCampsite(
            campsiteId = "campsite-1",
            userId = "user-1",
            stars = 5,
            reviewText = "Updated review with more stars",
            now = 2000L,
        )

        assertEquals("Updated review with more stars", updated.reviewText)
        assertEquals(2000L, updated.createdAt)
        assertEquals(5, updated.stars)

        val ratings = repo.getRatingsForCampsite("campsite-1")
        assertEquals(1, ratings.size)
        assertEquals("Updated review with more stars", ratings[0].reviewText)
    }

    @Test
    fun rateCampsite_trimsWhitespaceAndConvertsBlankToNull() = runBlocking {
        val repo = FakeRatingRepository()

        val rating = repo.rateCampsite(
            campsiteId = "campsite-1",
            userId = "user-1",
            stars = 4,
            reviewText = "   ",
        )

        assertNull(rating.reviewText)
    }

    @Test
    fun removeReview_marksRatingAsRemovedWithoutAffectingStarsOrStats() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        repo.rateCampsite("campsite-1", "user-1", 4, reviewText = "Violating text")
        val success = repo.removeReview("campsite-1", "user-1")

        assertTrue(success)
        val rating = repo.getRating("campsite-1", "user-1")
        assertEquals(true, rating?.reviewRemoved)
        assertEquals(false, rating?.ratingRemoved)
        assertEquals(false, rating?.hasVisibleReview)
        assertEquals(4, rating?.stars)

        // Campsite rating totals remain untouched
        val campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(4, campsite.ratingSum)
        assertEquals(1, campsite.ratingCount)
    }

    @Test
    fun rateCampsite_afterReviewRemoved_reviewStaysHiddenWhenReRatingWithoutNewReview() =
        runBlocking {
            val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
            val repo = FakeRatingRepository(campsiteRepo)

            repo.rateCampsite("campsite-1", "user-1", 4, reviewText = "Inappropriate review")
            assertTrue(repo.removeReview("campsite-1", "user-1"))

            val afterRemoval = repo.getRating("campsite-1", "user-1")!!
            assertEquals(true, afterRemoval.reviewRemoved)
            assertEquals(false, afterRemoval.hasVisibleReview)

            // Re-rate changes stars to 5 without providing a new review
            val reRated = repo.rateCampsite("campsite-1", "user-1", 5)
            assertEquals(true, reRated.reviewRemoved)
            assertEquals(false, reRated.hasVisibleReview)
            assertEquals(5, reRated.stars)

            // Campsite stats updated correctly
            val campsite = campsiteRepo.getCampsite("campsite-1")!!
            assertEquals(5, campsite.ratingSum)
            assertEquals(1, campsite.ratingCount)
        }

    @Test
    fun removeReview_returnsFalseWhenRatingDoesNotExistOrAlreadyRemoved() = runBlocking {
        val repo = FakeRatingRepository()
        assertFalse(repo.removeReview("nonexistent", "user-1"))

        repo.rateCampsite("campsite-1", "user-1", 5, reviewText = "Spam review")
        assertTrue(repo.removeReview("campsite-1", "user-1"))
        assertFalse(repo.removeReview("campsite-1", "user-1"))
    }

    @Test
    fun rateCampsite_whenPreviouslyRemovedAndUpdatedWithoutNewReview_preservesReviewRemoved() =
        runBlocking {
            val initial = Rating(
                id = "campsite-1_user-1",
                campsiteId = "campsite-1",
                userId = "user-1",
                stars = 3,
                reviewText = "Inappropriate content",
                createdAt = 1000L,
                reviewRemoved = true,
            )
            val repo = FakeRatingRepository(initial = listOf(initial))

            val updated = repo.rateCampsite(
                campsiteId = "campsite-1",
                userId = "user-1",
                stars = 5,
                reviewText = null,
                now = 2000L,
            )

            assertTrue(updated.reviewRemoved)
            assertEquals(5, updated.stars)
            assertEquals("Inappropriate content", updated.reviewText)
        }

    @Test
    fun rateCampsite_whenPreviouslyRemovedAndUpdatedWithNewReview_clearsReviewRemoved() =
        runBlocking {
            val initial = Rating(
                id = "campsite-1_user-1",
                campsiteId = "campsite-1",
                userId = "user-1",
                stars = 3,
                reviewText = "Inappropriate content",
                createdAt = 1000L,
                reviewRemoved = true,
            )
            val repo = FakeRatingRepository(initial = listOf(initial))

            val updated = repo.rateCampsite(
                campsiteId = "campsite-1",
                userId = "user-1",
                stars = 4,
                reviewText = "New genuine review",
                now = 3000L,
            )

            assertFalse(updated.reviewRemoved)
            assertEquals(4, updated.stars)
            assertEquals("New genuine review", updated.reviewText)
        }

    @Test
    fun removeReview_thenRemoveRating_maintainsIndependentFlagsAndUpdatesStats() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        // Entrant submits 4 stars with review text
        repo.rateCampsite("campsite-1", "user-1", 4, reviewText = "Policy violating review")
        var campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(4, campsite.ratingSum)
        assertEquals(1, campsite.ratingCount)

        // 1. Admin removes review: reviewRemoved becomes true,
        // rating remains active and visible to admin
        assertTrue(repo.removeReview("campsite-1", "user-1"))
        var rating = repo.getRating("campsite-1", "user-1")!!
        assertTrue(rating.reviewRemoved)
        assertFalse(rating.ratingRemoved)
        assertFalse(rating.hasVisibleReview)
        assertTrue(rating.canBeRemovedBy(isAdmin = true))
        campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(4, campsite.ratingSum)
        assertEquals(1, campsite.ratingCount)

        // 2. Admin removes rating: ratingRemoved becomes true, stats decremented
        assertTrue(repo.removeRating("campsite-1", "user-1"))
        campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(0, campsite.ratingSum)
        assertEquals(0, campsite.ratingCount)

        // Rating is no longer returned by getRating
        assertNull(repo.getRating("campsite-1", "user-1"))

        // Stored rating has both reviewRemoved and ratingRemoved true
        val stored = repo.getRatingsForCampsite("campsite-1", includeRemoved = true).first()
        assertTrue(stored.reviewRemoved)
        assertTrue(stored.ratingRemoved)
        assertFalse(stored.canBeRemovedBy(isAdmin = true))

        // 3. Entrant re-rates with 5 stars and no review text:
        // rating is active again (stats incremented), but previous removed review stays removed
        val reRated = repo.rateCampsite("campsite-1", "user-1", 5, reviewText = null)
        assertFalse(reRated.ratingRemoved)
        assertTrue(reRated.reviewRemoved)
        assertFalse(reRated.hasVisibleReview)
        assertEquals(5, reRated.stars)
        campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(5, campsite.ratingSum)
        assertEquals(1, campsite.ratingCount)

        // 4. Entrant re-rates with new review text: clears reviewRemoved
        val reRatedWithReview =
            repo.rateCampsite("campsite-1", "user-1", 5, reviewText = "Clean genuine review")
        assertFalse(reRatedWithReview.ratingRemoved)
        assertFalse(reRatedWithReview.reviewRemoved)
        assertTrue(reRatedWithReview.hasVisibleReview)
        assertEquals("Clean genuine review", reRatedWithReview.reviewText)
        campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(5, campsite.ratingSum)
        assertEquals(1, campsite.ratingCount)
    }
}
