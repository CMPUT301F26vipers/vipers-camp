/*
 * Lottery.kt
 * A lottery an owner runs for one or more of their campsites over a set of nights.
 * Stored in the Firestore "lotteries" collection; its entries are in "lotteryEntries".
 * Known issues: none. The registration and booking periods are times (not just dates) so
 * registration can close at a set time and the draw can run soon after (US 02.04.03, 02.05.01b).
 */
package com.example.vipers.domain.model

import java.time.LocalDate

/**
 * A lottery for some nights at one or more campsites.
 * Period start and end times are milliseconds since 1970; nights are "yyyy-MM-dd" strings.
 *
 * @property id Firestore document ID.
 * @property ownerId Device ID of the owner who created it (immutable).
 * @property ownerIds Device IDs of participating owners (creator plus owners of accepted campsites).
 * @property campsiteIds The accepted campsites it covers.
 * @property pendingCampsiteIds Invited campsite IDs awaiting their owners' acceptance (US 02.04.08).
 * @property nightsOffered The concrete ISO "yyyy-MM-dd" nights winners can reserve.
 * @property nightsDescription Optional human-readable description (e.g. "May 2027 weekends").
 * @property registrationStart When entrants can start joining.
 * @property registrationEnd When joining closes; the draw runs after this.
 * @property bookingStart When winners can start reserving.
 * @property bookingEnd When reserving closes; unused wins expire after this.
 * @property winnersCount How many entrants the draw picks; at least 1.
 * @property waitlistCapacity Most entrants allowed to join, or null for no limit.
 * @property drawnAt When the draw ran, or null if it hasn't.
 * @property creatorRevoked True once an admin removes the lottery's creator on a surviving lottery,
 * revoking their creator and owner access while keeping [ownerId] as historical identity.
 * @property removed True once an admin removes it.
 * @property waitingUserIds Device IDs of entrants currently on the waiting list.
 * @property entriesVersion Counter incremented on waiting-list membership changes.
 * @property committedDrawId ID of the authoritative draw manifest, or null if not yet drawn.
 * @property manifestChunkCount Number of manifest chunks saved for this draw.
 * @property participantCount Total eligible participants in this draw.
 * @property winnerCount Total winners selected in this draw.
 */
data class Lottery(
    val id: String = "",
    val ownerId: String = "",
    val ownerIds: List<String> = emptyList(),
    val campsiteIds: List<String> = emptyList(),
    val pendingCampsiteIds: List<String> = emptyList(),
    val nightsOffered: List<String> = emptyList(),
    val nightsDescription: String? = null,
    val registrationStart: Long = 0,
    val registrationEnd: Long = 0,
    val bookingStart: Long = 0,
    val bookingEnd: Long = 0,
    val winnersCount: Int = 1,
    val waitlistCapacity: Int? = null,
    val drawnAt: Long? = null,
    val creatorRevoked: Boolean = false,
    val removed: Boolean = false,
    val waitingUserIds: List<String> = emptyList(),
    val entriesVersion: Long = 0L,
    val committedDrawId: String? = null,
    val manifestChunkCount: Int = 0,
    val participantCount: Int = 0,
    val winnerCount: Int = 0,
) {

    /**
     * Participating owner IDs for this lottery (US 02.04.08): includes [ownerId] unless
     * [creatorRevoked] is true (falling back to [ownerId] for legacy records that predate
     * [ownerIds]), plus distinct non-blank IDs in [ownerIds].
     */
    val effectiveOwnerIds: List<String>
        get() = if (creatorRevoked) {
            ownerIds.filter { it.isNotBlank() && it != ownerId }.distinct()
        } else {
            (listOf(ownerId) + ownerIds).filter { it.isNotBlank() }.distinct()
        }

    /** True if [userId] is a participating owner (creator unless revoked, or owner of an accepted campsite). */
    fun isOwnedBy(userId: String): Boolean =
        userId.isNotBlank() && userId in effectiveOwnerIds

    /** True if [userId] is the immutable historical creator of this lottery. */
    fun isCreatedBy(userId: String): Boolean =
        userId.isNotBlank() && ownerId == userId

    /** True if [userId] created this lottery and their creator access has not been revoked. */
    fun hasCreatorAccess(userId: String): Boolean =
        isCreatedBy(userId) && !creatorRevoked

    /**
     * The lottery's stage at time [now] (milliseconds since 1970), worked out from its
     * periods and whether it has been drawn. A lottery with no times set counts as CLOSED.
     */
    fun status(now: Long = System.currentTimeMillis()): LotteryStatus = when {
        removed -> LotteryStatus.CLOSED
        now > bookingEnd && bookingEnd > 0L -> LotteryStatus.CLOSED
        drawnAt != null -> LotteryStatus.DRAWN
        registrationStart <= 0L || registrationEnd <= 0L -> LotteryStatus.CLOSED
        registrationEnd <= registrationStart -> LotteryStatus.CLOSED
        now < registrationStart -> LotteryStatus.UPCOMING
        now <= registrationEnd -> LotteryStatus.OPEN
        else -> LotteryStatus.CLOSED
    }

    /**
     * Whether the owner can run the draw at time [now] (US 02.05.01b): registration has started,
     * it hasn't been drawn or removed, and the booking period hasn't ended (winners couldn't
     * reserve anything). Registration can still be open, since the owner may draw early.
     * Not at the exact start time: closing registration then would make its end equal its start,
     * and a failed draw could never be tried again.
     */
    fun canOwnerDraw(now: Long = System.currentTimeMillis()): Boolean =
        !removed &&
            drawnAt == null &&
            registrationStart > 0L &&
            registrationEnd > registrationStart &&
            now > registrationStart &&
            !(bookingEnd > 0L && now > bookingEnd)

    /**
     * Whether the app should draw this lottery on its own at time [now] (US 02.05.01b): the owner
     * could draw it and registration has ended. Never true while registration is open.
     */
    fun isDueForDraw(now: Long = System.currentTimeMillis()): Boolean =
        canOwnerDraw(now) && now > registrationEnd

    /**
     * Checks if registration is currently open for entrants at time [now] (milliseconds since 1970).
     * Registration is open between [registrationStart] and [registrationEnd] (inclusive).
     */
    fun canEntrantJoin(now: Long = System.currentTimeMillis()): Boolean =
        status(now) == LotteryStatus.OPEN

    /**
     * Returns the user-facing reason why this lottery can no longer be edited at time [now],
     * or null if editing is allowed (US 02.04.06).
     */
    fun editBlockedReason(now: Long = System.currentTimeMillis()): String? {
        if (removed) return "Cannot edit a removed lottery"
        val currentStatus = status(now)
        if (drawnAt != null || currentStatus == LotteryStatus.DRAWN) {
            return "Cannot edit a lottery that has already been drawn"
        }
        if (currentStatus == LotteryStatus.CLOSED) {
            return "Registration has closed; this lottery can no longer be edited."
        }
        return null
    }

    /**
     * Checks if the booking period is currently open at time [now] (milliseconds since 1970).
     * Reserving is open between [bookingStart] and [bookingEnd] (inclusive) when the lottery has
     * not been removed and booking timestamps are valid ([bookingEnd] > [bookingStart] > 0).
     */
    fun isBookingOpen(now: Long = System.currentTimeMillis()): Boolean =
        !removed && bookingStart > 0L && bookingEnd > 0L && bookingEnd > bookingStart && now in bookingStart..bookingEnd

    /**
     * Checks if the booking period has expired at time [now] (milliseconds since 1970).
     * Expired when a valid booking period exists ([bookingStart] > 0 and [bookingEnd] > [bookingStart]),
     * the lottery has not been removed, and [now] is strictly after [bookingEnd].
     */
    fun isBookingExpired(now: Long = System.currentTimeMillis()): Boolean =
        !removed && bookingStart > 0L && bookingEnd > bookingStart && now > bookingEnd

    /**
     * The nights this lottery offers that a winner can still pick at one campsite, in date order
     * (US 01.04.01): nights in [nightsOffered] that are open and not booked in [calendar], and not
     * before [today].
     */
    fun freeNights(calendar: AvailabilityCalendar, today: LocalDate): List<String> =
        nightsOffered
            .filter { calendar.isFree(it) && !calendar.isPast(it, today) }
            .distinct()
            .sorted()
}
