/*
 * CampsiteDetailsController.kt
 * The controller (a ViewModel) behind the entrant's Campsite Details screen (mockup E05,
 * US 01.01.05, US 01.01.06, US 03.09.01). It loads one campsite, finds its lottery that is open
 * for registration, tracks waitlist eligibility, and manages admin rating removal.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.vipers.CampApp
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeRatingRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.ProfileRepository
import com.example.vipers.domain.repository.RatingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A rating item displayed on Campsite Details for admins (US 03.09.01).
 *
 * @property id The rating document ID ("campsiteId_userId").
 * @property userId Device ID of the entrant who rated.
 * @property authorName The author's display name from [ProfileRepository.getDisplayName].
 * @property stars The star rating (1 to 5).
 * @property removed Whether the rating was marked removed.
 */
data class CampsiteRatingItem(
    val id: String = "",
    val userId: String = "",
    val authorName: String = "",
    val stars: Int = 5,
    val removed: Boolean = false,
)

/**
 * Loads one campsite, its active lottery, and its ratings for the Campsite Details screen.
 * Takes repositories in its constructor so unit tests can pass fake ones.
 */
class CampsiteDetailsController(
    private val campsiteRepository: CampsiteRepository,
    private val lotteryRepository: LotteryRepository,
    private val campsiteId: String,
    private val currentUserId: String = "",
    private val ratingRepository: RatingRepository = FakeRatingRepository(),
    private val profileRepository: ProfileRepository = FakeProfileRepository(),
) : ViewModel() {

    /** The campsite, or null until it loads, or if it wasn't found or was removed. */
    var campsite by mutableStateOf<Campsite?>(null)
        private set

    /** The campsite's lottery that entrants can join right now, or null if there is none. */
    var activeLottery by mutableStateOf<Lottery?>(null)
        private set

    /** The current user's entry in [activeLottery], if any. */
    var userEntry by mutableStateOf<LotteryEntry?>(null)
        private set

    /** The ratings for this campsite (US 03.09.01). */
    var ratings by mutableStateOf<List<CampsiteRatingItem>>(emptyList())
        private set

    /** True while a rating is being removed by an admin. */
    var isRemovingRating by mutableStateOf(false)
        private set

    /** Error message if removing a rating failed. */
    var removeRatingError by mutableStateOf<String?>(null)
        private set

    /**
     * How many spots remain on the active lottery's waiting list, or null if capacity is unlimited
     * or there is no active lottery.
     */
    val spotsLeft: Int?
        get() {
            if (activeLottery?.drawnAt != null) return null
            val capacity = activeLottery?.waitlistCapacity ?: return null
            val count = activeLottery?.waitingUserIds?.size ?: 0
            return maxOf(0, capacity - count)
        }

    /** True if the current user is already on the waiting list. */
    val isJoined: Boolean
        get() = userEntry?.status == EntryStatus.WAITING ||
            (currentUserId.isNotBlank() &&
                activeLottery?.waitingUserIds?.contains(currentUserId) == true)

    /** True if the active lottery has a waitlist limit and it has reached or exceeded it. */
    val isFull: Boolean
        get() {
            if (activeLottery?.drawnAt != null) return false
            val capacity = activeLottery?.waitlistCapacity ?: return false
            val count = activeLottery?.waitingUserIds?.size ?: 0
            return count >= capacity
        }

    /** True if the current user is the owner who created this campsite or active lottery. */
    val isOwner: Boolean
        get() = currentUserId.isNotBlank() &&
            (campsite?.ownerId == currentUserId || activeLottery?.ownerId == currentUserId)

    /** True if the entrant is eligible to join the active lottery. */
    val canJoin: Boolean
        get() = activeLottery != null && activeLottery?.drawnAt == null &&
            !isOwner && !isJoined && !isFull

    /** True while the campsite is loading. */
    var loading by mutableStateOf(true)
        private set

    /** A message to show if the last load failed, e.g. because the phone is offline. */
    var error by mutableStateOf<String?>(null)
        private set

    /** Loads the campsite and its active lottery in the background, when the screen opens. */
    fun loadData() {
        viewModelScope.launch { fetchData() }
    }

    /**
     * Gets the campsite, active lottery and ratings at time [now] (ms since epoch), and
     * sets [loading] and [error].
     */
    suspend fun fetchData(now: Long = System.currentTimeMillis()) {
        loading = true
        error = null
        try {
            val found = campsiteRepository.getCampsite(campsiteId)?.takeIf { !it.removed }
            val candidateLotteries = if (found == null) {
                emptyList()
            } else {
                lotteryRepository.getLotteriesForCampsite(campsiteId).filter { !it.removed }
            }

            val activeWin = if (currentUserId.isNotBlank()) {
                candidateLotteries
                    .filter { it.drawnAt != null }
                    .mapNotNull { lottery ->
                        val entry = lotteryRepository.getEntry(lottery.id, currentUserId)
                        if (entry != null && entry.status == EntryStatus.WON &&
                            (entry.canReserve(lottery, now) || !entry.isExpired(lottery, now))
                        ) {
                            lottery to entry
                        } else {
                            null
                        }
                    }
                    .maxByOrNull { it.first.drawnAt ?: 0L }
            } else {
                null
            }

            if (activeWin != null) {
                activeLottery = activeWin.first
                userEntry = activeWin.second
            } else {
                val active = candidateLotteries
                    .filter { it.canEntrantJoin(now) }
                    .minByOrNull { it.registrationEnd }

                if (active != null) {
                    activeLottery = active
                    userEntry = if (currentUserId.isNotBlank()) {
                        lotteryRepository.getEntry(active.id, currentUserId)
                    } else {
                        null
                    }
                } else {
                    val drawnWithEntry = if (currentUserId.isNotBlank()) {
                        candidateLotteries
                            .filter { it.drawnAt != null }
                            .mapNotNull { lottery ->
                                val entry = lotteryRepository.getEntry(lottery.id, currentUserId)
                                if (entry != null &&
                                    (entry.status == EntryStatus.WON ||
                                        entry.status == EntryStatus.LOST)
                                ) {
                                    lottery to entry
                                } else {
                                    null
                                }
                            }
                            .maxByOrNull { it.first.drawnAt ?: 0L }
                    } else {
                        null
                    }
                    activeLottery = drawnWithEntry?.first
                    userEntry = drawnWithEntry?.second
                }
            }
            campsite = found

            // Load ratings for this campsite (US 03.09.01)
            val allRatings = ratingRepository.getRatingsForCampsite(campsiteId)
            ratings = allRatings.map { rating ->
                CampsiteRatingItem(
                    id = rating.id,
                    userId = rating.userId,
                    authorName = profileRepository.getDisplayName(rating.userId),
                    stars = rating.stars,
                    removed = rating.removed,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Unable to load details."
        } finally {
            loading = false
        }
    }

    /** Removes an entrant's rating for this campsite (US 03.09.01). */
    fun removeRating(userId: String) {
        viewModelScope.launch { fetchRemoveRating(userId) }
    }

    /**
     * Removes the rating for [userId] via [ratingRepository] in a transaction,
     * updates campsite rating totals, and refreshes the local ratings list.
     */
    suspend fun fetchRemoveRating(userId: String): Boolean {
        isRemovingRating = true
        removeRatingError = null
        try {
            val success = ratingRepository.removeRating(campsiteId, userId)
            if (success) {
                campsite = campsiteRepository.getCampsite(campsiteId)?.takeIf { !it.removed }
                ratings = ratings.filter { it.userId != userId }
            }
            return success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            removeRatingError = "Couldn't remove rating. Check your connection and try again."
            return false
        } finally {
            isRemovingRating = false
        }
    }

    companion object {
        /** Makes the controller for [campsiteId] with the app's real repositories. */
        fun factory(campsiteId: String) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CampApp
                CampsiteDetailsController(
                    campsiteRepository = app.container.campsiteRepository,
                    lotteryRepository = app.container.lotteryRepository,
                    campsiteId = campsiteId,
                    currentUserId = app.container.deviceId,
                    ratingRepository = app.container.ratingRepository,
                    profileRepository = app.container.profileRepository,
                )
            }
        }
    }
}
