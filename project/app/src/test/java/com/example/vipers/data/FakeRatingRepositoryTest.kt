/*
 * FakeRatingRepositoryTest.kt
 * Unit tests for FakeRatingRepository (US 01.13.01, US 01.13.02): saving new ratings, replacing
 * existing ratings (document ID campsiteId_userId), saving review text, and updating totals.
 * Known issues: none.
 */
package com.example.vipers.data

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeRatingRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.Rating
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
    fun getRating_returnsNullWhenNotRated() = runBlocking {
        val repo = FakeRatingRepository()
        assertNull(repo.getRating("campsite-1", "user-1"))
    }

    @Test
    fun rateCampsite_addsNewRatingAndUpdatesCampsiteTotals() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        val rating = repo.rateCampsite("campsite-1", "user-1", 4)

        assertEquals("campsite-1_user-1", rating.id)
        assertEquals(4, rating.stars)
        assertEquals(rating, repo.getRating("campsite-1", "user-1"))

        val updatedCampsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(4, updatedCampsite.ratingSum)
        assertEquals(1, updatedCampsite.ratingCount)
        assertEquals(4.0, updatedCampsite.averageRating(), 0.001)
    }

    @Test
    fun rateCampsite_ratingAgainReplacesOldRatingAndUpdatesSumWithoutIncreasingCount() =
        runBlocking {
            val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
            val repo = FakeRatingRepository(campsiteRepo)

            repo.rateCampsite("campsite-1", "user-1", 2)
            val updated = repo.rateCampsite("campsite-1", "user-1", 5)

            assertEquals("campsite-1_user-1", updated.id)
            assertEquals(5, updated.stars)
            assertEquals(5, repo.getRating("campsite-1", "user-1")!!.stars)

            val campsite = campsiteRepo.getCampsite("campsite-1")!!
            assertEquals(5, campsite.ratingSum)
            assertEquals(1, campsite.ratingCount)
            assertEquals(5.0, campsite.averageRating(), 0.001)
        }

    @Test
    fun rateCampsite_multipleUsersRateSameCampsite() = runBlocking {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val repo = FakeRatingRepository(campsiteRepo)

        repo.rateCampsite("campsite-1", "user-1", 4)
        repo.rateCampsite("campsite-1", "user-2", 5)

        val campsite = campsiteRepo.getCampsite("campsite-1")!!
        assertEquals(9, campsite.ratingSum)
        assertEquals(2, campsite.ratingCount)
        assertEquals(4.5, campsite.averageRating(), 0.001)

        val ratings = repo.getRatingsForCampsite("campsite-1")
        assertEquals(2, ratings.size)
    }

    @Test
    fun rateCampsite_throwsWhenStarsOutOfRange() = runBlocking {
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

        org.junit.Assert.assertTrue(success)
        val rating = repo.getRating("campsite-1", "user-1")
        assertEquals(true, rating?.reviewRemoved)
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
            org.junit.Assert.assertTrue(repo.removeReview("campsite-1", "user-1"))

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
        org.junit.Assert.assertFalse(repo.removeReview("nonexistent", "user-1"))

        repo.rateCampsite("campsite-1", "user-1", 5, reviewText = "Spam review")
        org.junit.Assert.assertTrue(repo.removeReview("campsite-1", "user-1"))
        org.junit.Assert.assertFalse(repo.removeReview("campsite-1", "user-1"))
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

            org.junit.Assert.assertFalse(updated.reviewRemoved)
            assertEquals(4, updated.stars)
            assertEquals("New genuine review", updated.reviewText)
        }
}
