/*
 * FakeRatingRepositoryTest.kt
 * Unit tests for FakeRatingRepository (US 01.13.01, US 03.09.01): saving new ratings,
 * replacing existing ratings, removing ratings, and updating the campsite's rating totals.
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
        assertTrue(allRatings.first { it.userId == "user-1" }.removed)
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
}
