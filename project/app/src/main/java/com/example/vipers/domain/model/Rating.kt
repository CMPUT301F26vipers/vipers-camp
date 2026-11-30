/*
 * Rating.kt
 * A star rating and optional review an entrant gives a campsite after staying there
 * (US 01.13.01, US 01.13.02, US 03.09.01, US 03.10.01).
 * Stored in the Firestore "ratings" collection.
 * Known issues: none.
 */
package com.example.vipers.domain.model

/**
 * A 1–5 star rating and optional written review. Its ID is "campsiteId_userId", so rating
 * again replaces the old rating and review (US 01.13.01, US 01.13.02).
 *
 * @property id "campsiteId_userId".
 * @property campsiteId The campsite rated.
 * @property userId Device ID of the entrant who rated it.
 * @property stars 1 to 5.
 * @property reviewText Optional written review of the stay (US 01.13.02).
 * @property createdAt Timestamp when this rating/review was saved (ms since epoch).
 * @property reviewRemoved True if this review was removed by an administrator (US 03.10.01).
 * @property ratingRemoved True if removed by an admin (US 03.09.01).
 */
data class Rating(
    val id: String = "",
    val campsiteId: String = "",
    val userId: String = "",
    val stars: Int = 5,
    val reviewText: String? = null,
    val createdAt: Long = 0L,
    val reviewRemoved: Boolean = false,
    val ratingRemoved: Boolean = false,
) {
    /** True if this rating contains a non-empty review that has not been removed. */
    val hasVisibleReview: Boolean
        get() = !ratingRemoved && !reviewRemoved && !reviewText.isNullOrBlank()

    /** True if this review can be removed by an administrator (US 03.10.01). */
    fun canReviewBeRemovedBy(isAdmin: Boolean): Boolean = isAdmin && hasVisibleReview

    /** Whether this rating can be removed by an admin (US 03.09.01). */
    fun canBeRemovedBy(isAdmin: Boolean): Boolean = isAdmin && !ratingRemoved

    /** Turns a [Rating] into document fields for Firestore. */
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "campsiteId" to campsiteId,
        "userId" to userId,
        "stars" to stars,
        "reviewText" to reviewText,
        "createdAt" to createdAt,
        "reviewRemoved" to reviewRemoved,
        "ratingRemoved" to ratingRemoved,
    )

    companion object {
        /** Document ID in Firestore: "campsiteId_userId" (US 01.13.01). */
        fun docId(campsiteId: String, userId: String): String = "${campsiteId}_$userId"

        /** Returns true if [text] is a valid non-empty review (US 01.13.02). */
        fun isValidReview(text: String?): Boolean = !text.isNullOrBlank()
    }
}
