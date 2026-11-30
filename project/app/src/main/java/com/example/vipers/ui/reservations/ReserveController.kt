/*
 * ReserveController.kt
 * The controller (a ViewModel) behind the Reserve screen (mockup E11, US 01.04.01, US 01.04.02).
 * It loads the won lottery, its active campsites and the chosen campsite's calendar, works out
 * which of the lottery's nights are still free, lets the winner choose among campsites in a
 * multi-site lottery, pick nights in a row, select their group size, confirm campsite rules
 * acceptance (US 02.11.01), reserve the nights (T-03), and adds up the total. The winner can also
 * decline the win and draw a replacement winner through LotteryDrawer (US 01.04.03, T-12).
 * This is the "Load the Reserve screen", "Reserve" and "Decline a win" parts of the
 * ReservationController CRC card; it is its own class because ReservationController already runs
 * the owner's reservation list (02.07.01).
 * Known issues: none.
 */
package com.example.vipers.ui.reservations

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.vipers.CampApp
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.ReservationRepository
import com.example.vipers.domain.repository.ReserveResult
import com.example.vipers.ui.lottery.LotteryDrawer
import com.example.vipers.ui.lottery.ReplacementDrawResult
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Where the user's win stands on the Reserve screen (US 01.04.01). */
enum class OfferState {
    /** The user won and the booking period is open, so they can pick nights. */
    OPEN,

    /** The user won, but the booking period hasn't started yet. */
    NOT_YET_OPEN,

    /** The booking period ended before the user reserved, so the offer expired. */
    EXPIRED,

    /** The win was already used: the user reserved or declined it. */
    USED,

    /** The user didn't win this lottery (still waiting, lost, or never joined). */
    NO_WIN,
}

/**
 * Loads the Reserve screen for [userId]'s win in the lottery [lotteryId] with optional route hint
 * [campsiteId] (preselecting a valid site in multi-site lotteries; when absent or invalid, the
 * winner chooses a site first, while single-site lotteries auto-select the sole active site),
 * handles reserving the chosen nights (T-03), and declines a win through [lotteryDrawer]
 * (US 01.04.03, T-12).
 * Takes the repositories and drawer in its constructor so tests can pass fake ones.
 */
class ReserveController(
    private val campsiteRepository: CampsiteRepository,
    private val lotteryRepository: LotteryRepository,
    private val userId: String,
    private val lotteryId: String,
    private val campsiteId: String? = null,
    private val reservationRepository: ReservationRepository,
    private val lotteryDrawer: LotteryDrawer,
) : ViewModel() {

    /** The won lottery, or null until it loads, or if it wasn't found or was removed. */
    var lottery by mutableStateOf<Lottery?>(null)
        private set

    /** Distinct active campsites covered by [lottery], in stored order (US 01.04.02). */
    var availableCampsites by mutableStateOf(emptyList<Campsite>())
        private set

    /** True when the lottery covers more than one active campsite (US 01.04.02). */
    val isMultiSite: Boolean
        get() = availableCampsites.size > 1 ||
            (campsiteLoadError != null && (lottery?.campsiteIds?.distinct()?.size ?: 0) > 1)

    /** The campsite being reserved, or null until chosen or if none are available. */
    var campsite by mutableStateOf<Campsite?>(null)
        private set

    /** Where the user's win stands. */
    var offerState by mutableStateOf(OfferState.NO_WIN)
        private set

    /** Every night the lottery offers, in date order; the screen shows all of them. */
    var nights by mutableStateOf(emptyList<String>())
        private set

    /** The offered nights that are open, not booked and not past, so they can be picked. */
    var freeNights by mutableStateOf(emptyList<String>())
        private set

    /** The nights the winner picked, in a row and in date order. */
    var selectedNights by mutableStateOf(emptyList<String>())
        private set

    /** Number of guests in the group (US 01.04.01, T-03). Defaults to entry groupSize. */
    var groupSize by mutableStateOf(1)
        private set

    /** The time the entrant accepted the rules (US 02.11.01). */
    var rulesAcceptedAt by mutableStateOf<Long?>(null)
        private set

    /** True when the entrant has confirmed reading and accepting campsite rules (US 02.11.01). */
    val rulesAccepted: Boolean
        get() = rulesAcceptedAt != null

    /** True while the screen is loading. */
    var loading by mutableStateOf(true)
        private set

    /** True while the selected campsite's availability calendar is loading (US 01.04.02). */
    var loadingAvailability by mutableStateOf(false)
        private set

    /** Fixed error message when loading the selected campsite's calendar fails (US 01.04.02). */
    var availabilityError by mutableStateOf<String?>(null)
        private set

    /** Fixed error message when one or more campsite lookups fail (US 01.04.02). */
    var campsiteLoadError by mutableStateOf<String?>(null)
        private set

    /** True when the selected [campsite]'s lookup threw during refresh and has not yet reloaded. */
    var selectedCampsiteLoadFailed by mutableStateOf(false)
        private set

    /** True while the reservation request is being processed. */
    var isReserving by mutableStateOf(false)
        private set

    /** The confirmed reservation after a successful reserve (T-03, US 01.05.01). */
    var confirmedReservation by mutableStateOf<Reservation?>(null)
        private set

    /** A message to show if loading failed. */
    var error by mutableStateOf<String?>(null)
        private set

    /** Error message from a reserve attempt, if any (T-03). */
    var reserveError by mutableStateOf<String?>(null)
        private set

    /** The user's entry in the lottery, or null if they never joined or it hasn't loaded. */
    var entry by mutableStateOf<LotteryEntry?>(null)
        private set

    /**
     * True if the user can decline this win now, so the screen offers Decline (US 01.04.03): the
     * entry is WON and booking is open. False once it's reserved, declined or expired.
     */
    var canDecline by mutableStateOf(false)
        private set

    /** True while a decline is being saved, so a second tap does nothing (US 01.04.03). */
    var isDeclining by mutableStateOf(false)
        private set

    /**
     * A message to show if declining failed, e.g. because the phone is offline (US 01.04.03). Kept
     * apart from [error] so the rest of the screen stays on show.
     */
    var declineError by mutableStateOf<String?>(null)
        private set

    private var availabilityJob: Job? = null
    private var isRefreshing = false
    private var refreshGeneration = 0L
    private var selectionGeneration = 0L
    private var initialSelectionDone = false
    private var groupSizeInitialized = false
    private var lastEffectiveCampsiteId: String? = campsiteId

    /** True if the winner can pick nights now at a chosen campsite, but none are left to pick. */
    val noNightsLeft: Boolean
        get() = offerState == OfferState.OPEN &&
            campsite != null &&
            !loadingAvailability &&
            availabilityError == null &&
            freeNights.isEmpty()

    /** The price line, e.g. "2 nights × $50", or null until a campsite is selected. */
    val nightsTimesPriceText: String?
        get() {
            val site = campsite ?: return null
            val count = selectedNights.size
            val word = if (count == 1) "night" else "nights"
            return "$count $word × $${site.priceInDollars()}"
        }

    /** The total for the picked nights, e.g. "Total $100", or null until a campsite is selected. */
    val totalText: String?
        get() = campsite?.let { "Total ${it.totalPriceText(selectedNights.size)}" }

    /** Loads the screen in the background. The screen calls this when it opens. */
    fun loadData() {
        if (isRefreshing || isReserving || isDeclining) return
        viewModelScope.launch { fetchData() }
    }

    /** Retries loading campsites after a partial or full campsite lookup failure (US 01.04.02). */
    fun retryCampsiteLoad() {
        if (isRefreshing || isReserving || isDeclining) return
        loadData()
    }

    /**
     * Gets the lottery, its distinct active campsites, the user's entry and the chosen campsite's
     * calendar at time [now] (milliseconds since 1970), then works out [offerState] and
     * [freeNights]. Preserves the current campsite on refresh if it remains active; otherwise
     * auto-selects the sole active campsite or preselects a valid route hint, resetting rules
     * acceptance whenever the effective campsite ID changes. [loadData] runs this in the
     * background; unit tests call it directly and pass their own [now].
     */
    suspend fun fetchData(now: Long = System.currentTimeMillis()) {
        availabilityJob?.cancel()
        availabilityJob = null
        val refreshGen = ++refreshGeneration
        val calendarGen = ++selectionGeneration
        isRefreshing = true
        loading = true
        loadingAvailability = false
        error = null
        campsiteLoadError = null
        availabilityError = null
        try {
            // a removed lottery counts as not found
            val found = lotteryRepository.getLottery(lotteryId)?.takeIf { !it.removed }
            if (refreshGen != refreshGeneration) return
            if (found == null) {
                lottery = null
                availableCampsites = emptyList()
                campsite = null
                selectedCampsiteLoadFailed = false
                lastEffectiveCampsiteId = null
                rulesAcceptedAt = null
                nights = emptyList()
                freeNights = emptyList()
                selectedNights = emptyList()
                offerState = OfferState.NO_WIN
                entry = null
                canDecline = false
                return
            }

            // Load distinct active campsites in stored order, isolating per-site lookup failures.
            val failedCampsiteIds = mutableSetOf<String>()
            val sites = mutableListOf<Campsite>()
            val distinctCampsiteIds = found.campsiteIds.distinct()
            for (id in distinctCampsiteIds) {
                if (refreshGen != refreshGeneration) return
                try {
                    val loadedSite = campsiteRepository.getCampsite(id)?.takeIf { !it.removed }
                    if (refreshGen != refreshGeneration) return
                    if (loadedSite != null) {
                        sites += loadedSite
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (refreshGen != refreshGeneration) return
                    failedCampsiteIds.add(id)
                }
            }

            val loadedEntry = lotteryRepository.getEntry(found.id, userId)
            if (refreshGen != refreshGeneration) return

            val previousSite = campsite
            val previousId = previousSite?.id
            val keepUnverifiedPreviousSite =
                previousSite != null &&
                    previousSite.id in distinctCampsiteIds &&
                    previousSite.id in failedCampsiteIds
            val chosenSite: Campsite? = when {
                keepUnverifiedPreviousSite -> previousSite
                sites.isEmpty() -> null
                sites.size == 1 -> sites.first()
                previousId != null -> sites.firstOrNull { it.id == previousId }
                !initialSelectionDone && campsiteId != null -> sites.firstOrNull { it.id == campsiteId }
                else -> null
            }
            initialSelectionDone = true

            if (!groupSizeInitialized && loadedEntry != null && loadedEntry.groupSize > 0) {
                groupSize = loadedEntry.groupSize
                groupSizeInitialized = true
            }
            if (lastEffectiveCampsiteId != chosenSite?.id) {
                selectedNights = emptyList()
                rulesAcceptedAt = null
                lastEffectiveCampsiteId = chosenSite?.id
            } else if (previousId != chosenSite?.id) {
                selectedNights = emptyList()
            }

            lottery = found
            availableCampsites = sites
            selectedCampsiteLoadFailed = keepUnverifiedPreviousSite
            campsiteLoadError = if (failedCampsiteIds.isNotEmpty()) {
                "Unable to load all campsites. Please try again."
            } else {
                null
            }
            campsite = chosenSite
            nights = found.nightsOffered.distinct().sorted()
            entry = loadedEntry
            offerState = stateOf(loadedEntry, found, now)
            canDecline = loadedEntry?.canDecline(found, now) == true

            if (keepUnverifiedPreviousSite) {
                return
            }
            if (chosenSite == null) {
                freeNights = emptyList()
                selectedNights = emptyList()
                return
            }
            loadAvailabilityFor(chosenSite, found, now, calendarGen)
        } catch (e: CancellationException) {
            // the load was stopped on purpose (the controller is gone), so it didn't fail
            throw e
        } catch (e: Exception) {
            if (refreshGen != refreshGeneration) return
            error = "Unable to load your win."
        } finally {
            if (refreshGen == refreshGeneration) {
                isRefreshing = false
                loading = false
            }
        }
    }

    /** Selects [selectedCampsiteId] in the background (US 01.04.02). */
    fun onCampsiteSelect(selectedCampsiteId: String) {
        if (isRefreshing || isReserving || isDeclining) return
        if (campsite?.id == selectedCampsiteId && !loadingAvailability && availabilityError == null) {
            return
        }
        availabilityJob?.cancel()
        availabilityJob = viewModelScope.launch { selectCampsite(selectedCampsiteId) }
    }

    /** Retries loading the selected campsite's availability calendar (US 01.04.02). */
    fun retryAvailability() {
        if (isRefreshing || isReserving || isDeclining) return
        campsite?.id?.let { onCampsiteSelect(it) }
    }

    /**
     * Switches to [selectedCampsiteId] and loads its free nights at time [now] (US 01.04.02).
     * On a real switch, clears picked nights, rules acceptance, stale availability, and
     * campsite-specific errors while preserving [groupSize]. Stale responses from superseded
     * selections are ignored.
     */
    suspend fun selectCampsite(
        selectedCampsiteId: String,
        now: Long = System.currentTimeMillis(),
    ) {
        val currentLottery = lottery ?: return
        if (isRefreshing || isReserving || isDeclining) return
        val target = availableCampsites.firstOrNull { it.id == selectedCampsiteId } ?: return
        val isSwitch = campsite?.id != target.id
        if (!isSwitch && !loadingAvailability && availabilityError == null) return

        val generation = ++selectionGeneration
        if (isSwitch) {
            campsite = target
            selectedCampsiteLoadFailed = false
            lastEffectiveCampsiteId = target.id
            selectedNights = emptyList()
            freeNights = emptyList()
            reserveError = null
            rulesAcceptedAt = null
        }
        loadAvailabilityFor(target, currentLottery, now, generation)
    }

    private suspend fun loadAvailabilityFor(
        site: Campsite,
        currentLottery: Lottery,
        now: Long,
        generation: Long,
    ) {
        loadingAvailability = true
        availabilityError = null
        try {
            // the day of "now" on this phone's clock, to leave out nights that are already past
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            val calendar = campsiteRepository.getAvailability(site.id)
            if (generation != selectionGeneration || campsite?.id != site.id) return
            val free = currentLottery.freeNights(calendar, today)
            freeNights = free
            // if a picked night was taken in the meantime, the rest may not be in a row any more
            if (selectedNights.any { it !in free }) selectedNights = emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (generation != selectionGeneration || campsite?.id != site.id) return
            freeNights = emptyList()
            selectedNights = emptyList()
            availabilityError = "Unable to load campsite availability. Please try again."
        } finally {
            if (generation == selectionGeneration) {
                loadingAvailability = false
            }
        }
    }

    /** Declines the win in the background (US 01.04.03). The screen calls this on Confirm. */
    fun declineWin() {
        if (isRefreshing || isReserving || isDeclining) return
        viewModelScope.launch { decline() }
    }

    /**
     * Declines the user's win at time [now] (milliseconds since 1970) and atomically promotes one
     * replacement winner and commits their notice through [LotteryDrawer.declineAndDrawReplacement]
     * (US 01.04.03, T-12). Checks [LotteryEntry.canDecline] again first, so a win that was reserved
     * or expired since the screen loaded is left alone, then reloads so [canDecline] becomes false
     * and [offerState] becomes [OfferState.USED]. A second call while one is saving does nothing.
     * If saving or notice persistence fails, the original win stays intact and [declineError] says
     * so, allowing retry. [declineWin] runs this in the background; unit tests call it directly
     * and pass their own [now].
     */
    suspend fun decline(now: Long = System.currentTimeMillis()) {
        val currentLottery = lottery ?: return
        val currentEntry = entry ?: return
        if (isRefreshing || isDeclining || isReserving || !currentEntry.canDecline(currentLottery, now)) {
            return
        }
        val wasLoadingAvailability = loadingAvailability
        availabilityJob?.cancel()
        availabilityJob = null
        selectionGeneration++
        loadingAvailability = false
        isDeclining = true
        declineError = null
        try {
            val drawResult = try {
                lotteryDrawer.declineAndDrawReplacement(currentLottery.id, userId, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (wasLoadingAvailability && campsite != null) {
                    availabilityError = "Unable to load campsite availability. Please try again."
                }
                declineError = "Unable to decline your win. Please try again."
                return
            }
            fetchData(now)
            if (error != null && drawResult is ReplacementDrawResult.Declined) {
                // Decline already committed; ensure the local offer stays unusable if refresh fails.
                entry = currentEntry.copy(status = EntryStatus.DECLINED)
                offerState = OfferState.USED
                canDecline = false
                selectedNights = emptyList()
            }
        } finally {
            isDeclining = false
        }
    }

    /** Sets group size within 1..maxOccupancy (T-03). */
    fun onGroupSizeChange(newSize: Int) {
        if (isRefreshing || isReserving || isDeclining) return
        val max = campsite?.maxOccupancy ?: 1
        if (newSize in 1..max) {
            groupSize = newSize
        }
    }

    /** Increments group size by 1 up to campsite.maxOccupancy (T-03). */
    fun incrementGroupSize() {
        if (isRefreshing || isReserving || isDeclining) return
        val max = campsite?.maxOccupancy ?: 1
        if (groupSize < max) {
            groupSize++
        }
    }

    /** Decrements group size by 1 down to 1 (T-03). */
    fun decrementGroupSize() {
        if (isRefreshing || isReserving || isDeclining) return
        if (groupSize > 1) {
            groupSize--
        }
    }

    /**
     * Updates whether the entrant accepted the rules, recording the timestamp when accepted
     * (US 02.11.01).
     */
    fun onRulesAcceptedChange(accepted: Boolean, now: Long = System.currentTimeMillis()) {
        if (isRefreshing || isReserving || isDeclining || selectedCampsiteLoadFailed) return
        if (initialSelectionDone && campsite == null) return
        rulesAcceptedAt = if (accepted) now else null
    }

    /** Clears the current reservation error message. */
    fun clearReserveError() {
        reserveError = null
    }

    /** Dismisses the confirmed reservation after viewing (US 01.05.01). */
    fun dismissConfirmation() {
        confirmedReservation = null
    }

    /** Reserves the picked nights in the background (T-03). */
    fun reserve() {
        if (isRefreshing || isReserving || isDeclining) return
        viewModelScope.launch { reserveNights() }
    }

    /**
     * Reserves the picked nights at the chosen [campsite] for [groupSize] at time [now] (T-03).
     * Enforces that the winner has an unused win during the booking period, a campsite is chosen
     * and its availability is loaded, groupSize <= maxOccupancy, and selected nights are not
     * already held. If another winner reserved any of the same nights first, fails with a clear
     * message and refreshes the calendar so the taken nights are greyed out (AC 4).
     */
    suspend fun reserveNights(now: Long = System.currentTimeMillis()): ReserveResult {
        if (isRefreshing || isReserving || isDeclining) {
            return ReserveResult.Error("A request is already in progress.")
        }
        val lot = lottery ?: run {
            reserveError = "Lottery is not available."
            return ReserveResult.Error(reserveError!!)
        }
        if (offerState != OfferState.OPEN) {
            reserveError = "Only winners with an open booking period can reserve."
            return ReserveResult.NotEligible
        }
        val site = campsite ?: run {
            reserveError = if (isMultiSite) "Please choose a campsite." else "Campsite is not available."
            return ReserveResult.Error(reserveError!!)
        }
        if (selectedCampsiteLoadFailed) {
            reserveError = campsiteLoadError ?: "Unable to load all campsites. Please try again."
            return ReserveResult.Error(reserveError!!)
        }
        if (loadingAvailability) {
            reserveError = "Campsite availability is still loading."
            return ReserveResult.Error(reserveError!!)
        }
        if (availabilityError != null) {
            reserveError = availabilityError
            return ReserveResult.Error(reserveError!!)
        }
        if (groupSize > site.maxOccupancy) {
            reserveError = "Group size cannot exceed the maximum occupancy of ${site.maxOccupancy}."
            return ReserveResult.CapacityExceeded
        }
        if (selectedNights.isEmpty()) {
            reserveError = "Please pick at least one night."
            return ReserveResult.Error(reserveError!!)
        }
        if (!rulesAccepted) {
            reserveError = "You must accept the rules and policies to reserve."
            return ReserveResult.Error(reserveError!!)
        }

        availabilityJob?.cancel()
        availabilityJob = null
        selectionGeneration++
        isReserving = true
        reserveError = null
        try {
            val result = reservationRepository.createReservation(
                lotteryId = lot.id,
                campsiteId = site.id,
                userId = userId,
                nights = selectedNights,
                groupSize = groupSize,
                rulesAcceptedAt = rulesAcceptedAt!!,
                now = now,
            )
            when (result) {
                is ReserveResult.Success -> {
                    confirmedReservation = result.reservation
                    offerState = OfferState.USED
                    fetchData(now)
                }
                is ReserveResult.Conflict -> {
                    reserveError =
                        "These nights were just booked by another winner. " +
                            "Please pick different nights."
                    fetchData(now)
                }
                is ReserveResult.CapacityExceeded -> {
                    reserveError =
                        "Group size cannot exceed the maximum occupancy of ${site.maxOccupancy}."
                }
                is ReserveResult.NotEligible -> {
                    reserveError = "You are not eligible to reserve this win."
                    fetchData(now)
                }
                is ReserveResult.Error -> {
                    reserveError = result.message
                }
            }
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = "Unable to complete reservation. Please try again."
            reserveError = msg
            return ReserveResult.Error(msg)
        } finally {
            isReserving = false
        }
    }

    /**
     * Picks or un-picks [night]. Nights must be in a row, because a reservation has one check-in
     * and one check-out: a free night next to the picked ones is added, the first or last picked
     * night is removed, and any other free night starts a new pick. Taken nights, and every night
     * while the offer isn't [OfferState.OPEN], do nothing.
     */
    fun onNightTap(night: String) {
        if (
            offerState != OfferState.OPEN ||
            isRefreshing ||
            isReserving ||
            isDeclining ||
            selectedCampsiteLoadFailed ||
            loadingAvailability ||
            availabilityError != null ||
            night !in freeNights
        ) {
            return
        }
        val picked = selectedNights
        if (picked.isEmpty()) {
            selectedNights = listOf(night)
            return
        }
        val first = LocalDate.parse(picked.first())
        val last = LocalDate.parse(picked.last())
        val tapped = LocalDate.parse(night)
        selectedNights = when {
            night == picked.first() || night == picked.last() -> picked - night
            tapped == last.plusDays(1) -> picked + night
            tapped == first.minusDays(1) -> listOf(night) + picked
            else -> listOf(night)
        }
    }

    // Where the win stands, from the user's entry and the lottery's booking period at time now.
    private fun stateOf(entry: LotteryEntry?, lottery: Lottery, now: Long): OfferState = when {
        entry == null -> OfferState.NO_WIN
        entry.status == EntryStatus.RESERVED || entry.status == EntryStatus.DECLINED ->
            OfferState.USED
        entry.status == EntryStatus.EXPIRED || entry.isExpired(lottery, now) -> OfferState.EXPIRED
        entry.canReserve(lottery, now) -> OfferState.OPEN
        entry.status == EntryStatus.WON && now < lottery.bookingStart -> OfferState.NOT_YET_OPEN
        else -> OfferState.NO_WIN
    }

    companion object {
        /** Makes the controller for this device's win in [lotteryId] at [campsiteId]. */
        fun factory(lotteryId: String, campsiteId: String?) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CampApp
                ReserveController(
                    campsiteRepository = app.container.campsiteRepository,
                    lotteryRepository = app.container.lotteryRepository,
                    reservationRepository = app.container.reservationRepository,
                    userId = app.container.deviceId,
                    lotteryId = lotteryId,
                    campsiteId = campsiteId,
                    lotteryDrawer = app.container.lotteryDrawer,
                )
            }
        }
    }
}
