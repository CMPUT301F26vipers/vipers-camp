/*
 * RatingTest.kt
 * Unit tests for the Rating domain model (US 01.13.01, US 01.13.02, US 03.09.01, US 03.10.01).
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
        assertEquals("c1_u1", Rating.docId("c1", "u1"))
        assertEquals("banff-site_user-42", Rating.docId("banff-site", "user-42"))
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
            ratingRemoved = false,
        )

        val map = rating.toMap()

        assertEquals("camp1_user2", map["id"])
        assertEquals("camp1", map["campsiteId"])
        assertEquals("user2", map["userId"])
        assertEquals(4, map["stars"])
        assertEquals("Clean sites and friendly host.", map["reviewText"])
        assertEquals(1_700_000_000_000L, map["createdAt"])
        assertEquals(false, map["reviewRemoved"])
        assertEquals(false, map["ratingRemoved"])
    }

    @Test
    fun canBeRemovedBy_adminCanRemoveActiveRating() {
        val active = Rating(
            id = "c1_u1",
            campsiteId = "c1",
            userId = "u1",
            stars = 5,
            ratingRemoved = false,
        )
        assertTrue(active.canBeRemovedBy(isAdmin = true))
    }

    @Test
    fun canBeRemovedBy_nonAdminCannotRemove() {
        val active = Rating(
            id = "c1_u1",
            campsiteId = "c1",
            userId = "u1",
            stars = 5,
            ratingRemoved = false,
        )
        assertFalse(active.canBeRemovedBy(isAdmin = false))
    }

    @Test
    fun canBeRemovedBy_adminCannotRemoveAlreadyRemovedRating() {
        val removedRating = Rating(
            id = "c1_u1",
            campsiteId = "c1",
            userId = "u1",
            stars = 5,
            ratingRemoved = true,
        )
        assertFalse(removedRating.canBeRemovedBy(isAdmin = true))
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
            ratingRemoved = false,
        )
        assertTrue(valid.hasVisibleReview)

        val noReview = Rating(
            id = "c1_u1",
            reviewText = null,
            reviewRemoved = false,
            ratingRemoved = false,
        )
        assertFalse(noReview.hasVisibleReview)

        val blankReview = Rating(
            id = "c1_u1",
            reviewText = "   ",
            reviewRemoved = false,
            ratingRemoved = false,
        )
        assertFalse(blankReview.hasVisibleReview)

        val removedReview = Rating(
            id = "c1_u1",
            reviewText = "Inappropriate content",
            reviewRemoved = true,
            ratingRemoved = false,
        )
        assertFalse(removedReview.hasVisibleReview)

        val removedRatingWithReview = Rating(
            id = "c1_u1",
            reviewText = "Good content but rating removed",
            reviewRemoved = false,
            ratingRemoved = true,
        )
        assertFalse(removedRatingWithReview.hasVisibleReview)
    }

    @Test
    fun canReviewBeRemovedBy_onlyAllowsAdminWhenReviewIsVisible() {
        val visibleRating = Rating(
            id = "c1_u1",
            reviewText = "Policy violating review",
            reviewRemoved = false,
            ratingRemoved = false,
        )
        assertTrue(visibleRating.canReviewBeRemovedBy(isAdmin = true))
        assertFalse(visibleRating.canReviewBeRemovedBy(isAdmin = false))

        val alreadyRemovedRating = Rating(
            id = "c1_u1",
            reviewText = "Already removed review",
            reviewRemoved = true,
            ratingRemoved = false,
        )
        assertFalse(alreadyRemovedRating.canReviewBeRemovedBy(isAdmin = true))

        val ratingWithoutReview = Rating(
            id = "c1_u1",
            reviewText = null,
            reviewRemoved = false,
            ratingRemoved = false,
        )
        assertFalse(ratingWithoutReview.canReviewBeRemovedBy(isAdmin = true))

        val ratingRemovedRating = Rating(
            id = "c1_u1",
            reviewText = "Valid review text",
            reviewRemoved = false,
            ratingRemoved = true,
        )
        assertFalse(ratingRemovedRating.canReviewBeRemovedBy(isAdmin = true))
    }
}
