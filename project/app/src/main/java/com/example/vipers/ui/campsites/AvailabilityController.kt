/*
 * AvailabilityController.kt
 * The controller (a ViewModel) behind the owner's Availability screen (mockup O07, T-10). It loads
 * one campsite's calendar, opens and closes nights as the owner taps them (one at a time or a whole
 * date range), and saves the open nights.
 * Known issues: saving re-reads the calendar first so a booking made in the meantime isn't lost,
 * but it isn't a Firestore transaction; T-03 could make both writes one transaction.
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/**
 * Loads, changes and saves the availability of the campsite with [campsiteId].
 * Takes the [campsiteRepository] in its constructor so tests can pass a fake one.
 */
class AvailabilityController(
    private val campsiteRepository: CampsiteRepository,
    private val campsiteId: String,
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

    private var activeLoad: Any? = null
    private var refreshAfterSave = false

    /** Loads or refreshes the calendar in the background when the screen resumes. */
    fun loadData() {
        viewModelScope.launch { fetchData() }
    }

    /**
     * Loads the calendar and shows the month of [today] on the first visit. Later reads refresh
     * booked nights while keeping the displayed month and the owner's unsaved edits.
     */
    suspend fun fetchData(today: LocalDate = LocalDate.now()) {
        if (saving) {
            refreshAfterSave = true
            return
        }
        val request = Any()
        activeLoad = request
        if (calendar == null) {
            loading = true
            error = null
        }
        try {
            val latest = campsiteRepository.getAvailability(campsiteId)
            if (activeLoad !== request) return
            val current = calendar
            if (current == null) {
                calendar = latest
                month = YearMonth.from(today)
            } else {
                calendar = current.copy(
                    openNights = (current.openNights + latest.heldNights).distinct().sorted(),
                    heldNights = latest.heldNights,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (activeLoad === request && calendar == null) {
                error = "Unable to load availability."
            }
        } finally {
            if (activeLoad === request) {
                activeLoad = null
                loading = false
            }
        }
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
        calendar = current.toggle(night, today)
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
        calendar = if (closing) {
            current.closeRange(start, end, today)
        } else {
            current.openRange(start, end, today)
        }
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
     * Saves the owner's open nights. It reads the calendar again first and keeps its booked nights
     * booked and open, so a reservation made while the owner was editing isn't lost, even on a
     * night the owner just closed. [save] runs this in the background; unit tests call it directly.
     */
    suspend fun saveCalendar() {
        if (saving) return
        val edited = calendar ?: return
        saving = true
        refreshAfterSave = activeLoad != null
        activeLoad = null
        try {
            val latest = campsiteRepository.getAvailability(campsiteId)
            // a booked night is always open, even if the owner closed it before it was booked
            val open = (edited.openNights + latest.heldNights).distinct().sorted()
            val toSave = latest.copy(campsiteId = campsiteId, openNights = open)
            campsiteRepository.saveAvailability(toSave)
            calendar = toSave
            message = "Availability saved"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Couldn't save. Check your connection and try again."
        } finally {
            saving = false
            if (refreshAfterSave) {
                refreshAfterSave = false
                if (currentCoroutineContext().isActive) fetchData()
            }
        }
    }

    companion object {
        /** Makes the controller for [campsiteId] with the app's real repository. */
        fun factory(campsiteId: String) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CampApp
                AvailabilityController(app.container.campsiteRepository, campsiteId)
            }
        }
    }
}
