/*
 * RatingTest.kt
 * Unit tests for the Rating domain model (US 01.13.01, US 01.13.02).
 * Verifies document ID generation, serialization to map, review validation, and visible
 * review logic.
 * Known issues: none.
 */
package com.example.vipers.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RatingTest {

    @Test
    fun docId_combinesCampsiteIdAndUserId() {
        assertEquals("camp1_user2", Rating.docId("camp1", "user2"))
    }

    @Test
    fun toMap_serializesAllFields() {
        val rating = Rating(
            id = "camp1_user2",
            campsiteId = "camp1",
            userId = "user2",
            stars = 4,
            reviewText = "Clean sites and friendly host.",
            createdAt = 1_700_000_000_000L,
            reviewRemoved = false,
        )

        val map = rating.toMap()

        assertEquals("camp1_user2", map["id"])
        assertEquals("camp1", map["campsiteId"])
        assertEquals("user2", map["userId"])
        assertEquals(4, map["stars"])
        assertEquals("Clean sites and friendly host.", map["reviewText"])
        assertEquals(1_700_000_000_000L, map["createdAt"])
        assertEquals(false, map["reviewRemoved"])
    }

    @Test
    fun isValidReview_validatesNonBlankText() {
        assertFalse(Rating.isValidReview(null))
        assertFalse(Rating.isValidReview(""))
        assertFalse(Rating.isValidReview("   "))
        assertFalse(Rating.isValidReview("\t\n"))
        assertTrue(Rating.isValidReview("Great stay!"))
    }

    @Test
    fun hasVisibleReview_requiresNonBlankReviewAndNotRemoved() {
        val valid = Rating(
            id = "c1_u1",
            reviewText = "Had a great time",
            reviewRemoved = false,
        )
        assertTrue(valid.hasVisibleReview)

        val noReview = Rating(
            id = "c1_u1",
            reviewText = null,
            reviewRemoved = false,
        )
        assertFalse(noReview.hasVisibleReview)

        val blankReview = Rating(
            id = "c1_u1",
            reviewText = "   ",
            reviewRemoved = false,
        )
        assertFalse(blankReview.hasVisibleReview)

        val removedReview = Rating(
            id = "c1_u1",
            reviewText = "Inappropriate content",
            reviewRemoved = true,
        )
        assertFalse(removedReview.hasVisibleReview)
    }

    @Test
    fun canReviewBeRemovedBy_onlyAllowsAdminWhenReviewIsVisible() {
        val visibleRating = Rating(
            id = "c1_u1",
            reviewText = "Policy violating review",
            reviewRemoved = false,
        )
        assertTrue(visibleRating.canReviewBeRemovedBy(isAdmin = true))
        assertFalse(visibleRating.canReviewBeRemovedBy(isAdmin = false))

        val alreadyRemovedRating = Rating(
            id = "c1_u1",
            reviewText = "Already removed review",
            reviewRemoved = true,
        )
        assertFalse(alreadyRemovedRating.canReviewBeRemovedBy(isAdmin = true))

        val ratingWithoutReview = Rating(
            id = "c1_u1",
            reviewText = null,
            reviewRemoved = false,
        )
        assertFalse(ratingWithoutReview.canReviewBeRemovedBy(isAdmin = true))
    }
}
