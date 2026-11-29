/*
 * FakeRatingRepositoryTest.kt
 * Unit tests for FakeRatingRepository (US 01.13.01): saving new ratings, replacing existing
 * ratings (document ID campsiteId_userId), and updating the campsite's rating totals.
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
}
