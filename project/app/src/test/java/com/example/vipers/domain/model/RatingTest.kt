/*
 * RatingTest.kt
 * Unit tests for the Rating domain model (US 01.13.01, US 03.09.01).
 * Tests ID generation, toMap conversion, and canBeRemovedBy check.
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
    fun toMap_serializesAllFieldsCorrectly() {
        val rating = Rating(
            id = "c1_u1",
            campsiteId = "c1",
            userId = "u1",
            stars = 4,
            removed = false,
        )
        val map = rating.toMap()

        assertEquals("c1_u1", map["id"])
        assertEquals("c1", map["campsiteId"])
        assertEquals("u1", map["userId"])
        assertEquals(4, map["stars"])
        assertEquals(false, map["removed"])
    }

    @Test
    fun canBeRemovedBy_adminCanRemoveActiveRating() {
        val active = Rating(
            id = "c1_u1",
            campsiteId = "c1",
            userId = "u1",
            stars = 5,
            removed = false,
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
            removed = false,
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
            removed = true,
        )
        assertFalse(removedRating.canBeRemovedBy(isAdmin = true))
    }
}
