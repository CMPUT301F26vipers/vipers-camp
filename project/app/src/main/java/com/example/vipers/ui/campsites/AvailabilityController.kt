/*
 * AvailabilityController.kt
 * The controller (a ViewModel) behind the owner's Availability screen (mockup O07, T-10). It loads
 * and observes one campsite's calendar, opens and closes nights as the owner taps them, and saves
 * edits without changing reservations.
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
import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.repository.CampsiteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/**
 * Loads, changes and saves the availability of the campsite with [campsiteId].
 * Takes the [campsiteRepository] in its constructor so tests can pass a fake one.
 * When [currentUserId] is provided, only the campsite's owner may view or edit its calendar.
 */
class AvailabilityController(
    private val campsiteRepository: CampsiteRepository,
    private val campsiteId: String,
    private val currentUserId: String? = null,
) : ViewModel() {

    /** The calendar with the owner's unsaved changes, or null until it loads. */
    var calendar by mutableStateOf<AvailabilityCalendar?>(null)
        private set

    /** The month the screen shows. */
    var month by mutableStateOf(YearMonth.now())
        private set

    /** True while the owner is choosing a date range: the next two taps are its ends. */
    var pickingRange by mutableStateOf(false)
        private set

    /** True if the date range being chosen opens its nights, false if it closes them. */
    var rangeOpens by mutableStateOf(true)
        private set

    /** The first night of the date range being chosen, or null before it's tapped. */
    var rangeStart by mutableStateOf<String?>(null)
        private set

    /** A short note for the owner, e.g. why a night didn't change or that saving worked. */
    var message by mutableStateOf<String?>(null)
        private set

    /** True while the calendar is loading. */
    var loading by mutableStateOf(true)
        private set

    /** True while the calendar is being saved. */
    var saving by mutableStateOf(false)
        private set

    /** A message to show if loading failed, e.g. because the phone is offline. */
    var error by mutableStateOf<String?>(null)
        private set

    private var savedCalendar: AvailabilityCalendar? = null
    private var watchingAvailability = false
    private val draftEdits = mutableMapOf<String, Boolean>()

    /**
     * Observes the calendar while the screen is active. The first snapshot shows the month of
     * [today]. Later snapshots update the saved calendar without changing the local draft.
     */
    suspend fun watchAvailability(today: LocalDate = LocalDate.now()) {
        watchingAvailability = true
        if (calendar == null) {
            loading = true
            error = null
        }
        try {
            if (!currentUserId.isNullOrBlank()) {
                val campsite = campsiteRepository.getCampsite(campsiteId)
                if (campsite == null || campsite.removed || campsite.deleting || !campsite.isOwnedBy(currentUserId)) {
                    calendar = null
                    savedCalendar = null
                    error = "You do not own this campsite."
                    return
                }
            }
            campsiteRepository.observeAvailability(campsiteId).collect { latest ->
                if (savedCalendar == null) month = YearMonth.from(today)
                savedCalendar = latest
                showDraft()
                loading = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (calendar == null) error = "Unable to load availability."
        } finally {
            watchingAvailability = false
            loading = false
        }
    }

    private fun showDraft() {
        calendar = savedCalendar?.withOpenNightEdits(
            opened = draftEdits.filterValues { it }.keys,
            closed = draftEdits.filterValues { !it }.keys,
        )
    }

    private fun recordEdits(before: AvailabilityCalendar, after: AvailabilityCalendar) {
        val saved = savedCalendar ?: return
        val beforeOpen = before.openNights.toSet()
        val afterOpen = after.openNights.toSet()
        for (night in (afterOpen - beforeOpen) + (beforeOpen - afterOpen)) {
            val open = night in afterOpen
            if (open == saved.isOpen(night)) draftEdits.remove(night)
            else draftEdits[night] = open
        }
        showDraft()
    }

    /** Shows the month before the current one. */
    fun showPreviousMonth() {
        month = month.minusMonths(1)
    }

    /** Shows the month after the current one. */
    fun showNextMonth() {
        month = month.plusMonths(1)
    }

    /**
     * Starts choosing a date range that opens its nights, or closes them if [open] is false. The
     * owner then taps its first and last nights.
     */
    fun startRange(open: Boolean) {
        pickingRange = true
        rangeOpens = open
        rangeStart = null
        message = if (open) {
            "Tap the first night, then the last night, to open them."
        } else {
            "Tap the first night, then the last night, to close them."
        }
    }

    /** Stops choosing a date range without changing anything. */
    fun cancelRange() {
        pickingRange = false
        rangeStart = null
        message = null
    }

    /**
     * Handles a tap on [night] ("yyyy-MM-dd"). Normally it opens or closes that night; while
     * [pickingRange] it records the range's first night, then opens or closes the whole range.
     * Past nights (before [today]) and booked nights don't change, and [message] says why.
     */
    fun onNightTap(night: String, today: LocalDate = LocalDate.now()) {
        if (saving) return
        val current = calendar ?: return
        if (current.isPast(night, today)) {
            message = "Past nights can't be changed."
            return
        }
        if (pickingRange) {
            val start = rangeStart
            if (start == null) {
                rangeStart = night
                message = "Now tap the last night."
            } else {
                finishRange(current, start, night, today)
            }
            return
        }
        if (current.isHeld(night)) {
            message = "This night is booked. Reject the reservation first to close it."
            return
        }
        recordEdits(current, current.toggle(night, today))
        message = null
    }

    // Opens or closes every night from start to end, then stops choosing the range. Booked nights
    // stay open, so when closing a range that has some, the message says so.
    private fun finishRange(
        current: AvailabilityCalendar,
        start: String,
        end: String,
        today: LocalDate,
    ) {
        val closing = !rangeOpens
        val edited = if (closing) {
            current.closeRange(start, end, today)
        } else {
            current.openRange(start, end, today)
        }
        recordEdits(current, edited)
        cancelRange()
        // "yyyy-MM-dd" strings sort in date order, so they can be compared directly
        val first = minOf(start, end)
        val last = maxOf(start, end)
        if (closing && current.heldNights.any { it >= first && it <= last }) {
            message = "Booked nights in that range stay open."
        }
    }

    /** Saves the open nights in the background. The Save button calls this. */
    fun save() {
        viewModelScope.launch { saveCalendar() }
    }

    /**
     * Applies the owner's edits to the latest saved calendar. A closure blocked by a reservation
     * stays in the draft so it can be saved if the night is released.
     */
    suspend fun saveCalendar() {
        if (saving || savedCalendar == null) return
        saving = true
        try {
            if (!currentUserId.isNullOrBlank()) {
                val campsite = campsiteRepository.getCampsite(campsiteId)
                if (campsite == null || campsite.removed || campsite.deleting || !campsite.isOwnedBy(currentUserId)) {
                    message = "You do not own this campsite."
                    return
                }
            }
            val closed = draftEdits.filterValues { !it }.keys
            val saved = campsiteRepository.saveOpenNights(
                campsiteId,
                opened = draftEdits.filterValues { it }.keys,
                closed = closed,
            )
            val blockedClosures = closed.intersect(saved.heldNights.toSet())
            draftEdits.keys.retainAll(blockedClosures)
            // With a listener, its snapshots may already include newer reservation changes.
            if (!watchingAvailability) savedCalendar = saved
            showDraft()
            message = if (blockedClosures.isEmpty()) {
                "Availability saved"
            } else {
                "Availability saved. Booked nights couldn't be closed."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Couldn't save. Check your connection and try again."
        } finally {
            saving = false
        }
    }

    companion object {
        /** Makes the controller for [campsiteId] with the app's real repository. */
        fun factory(campsiteId: String) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CampApp
                AvailabilityController(
                    campsiteRepository = app.container.campsiteRepository,
                    campsiteId = campsiteId,
                    currentUserId = app.container.deviceId,
                )
            }
        }
    }
}
