/*
 * AvailabilityControllerTest.kt
 * Unit tests for AvailabilityController (T-10): loading a campsite's calendar, opening and closing
 * nights one at a time or as a date range, and saving, using the fake campsite repository.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.repository.CampsiteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class AvailabilityControllerTest {

    // the tests run as if today is April 28, 2027
    private val today = LocalDate.parse("2027-04-28")

    // the first May weekend is open, and a reservation holds the Saturday
    private val saved = AvailabilityCalendar(
        campsiteId = "hinton",
        openNights = listOf("2027-05-01", "2027-05-02"),
        heldNights = listOf("2027-05-01"),
    )

    private fun loadedController(
        repository: CampsiteRepository = repositoryWith(saved),
        campsiteId: String = "hinton",
    ): AvailabilityController = runBlocking {
        val controller = AvailabilityController(repository, campsiteId)
        launch(start = CoroutineStart.UNDISPATCHED) {
            controller.watchAvailability(today)
        }.cancelAndJoin()
        controller
    }

    private fun repositoryWith(calendar: AvailabilityCalendar) = runBlocking {
        FakeCampsiteRepository().also { it.saveAvailability(calendar) }
    }

    @Test
    fun watchAvailability_loadsTheCalendarAndShowsThisMonth() {
        val controller = loadedController()
        assertEquals(saved, controller.calendar)
        assertEquals(YearMonth.of(2027, 4), controller.month)
        assertFalse(controller.loading)
        assertNull(controller.error)
    }

    @Test
    fun watchAvailability_givesAnEmptyCalendarForANewCampsite() {
        val controller = loadedController(FakeCampsiteRepository(), "new")
        assertEquals(emptyList<String>(), controller.calendar?.openNights)
    }

    @Test
    fun watchAvailability_keepsAnUnsavedClosureAfterABookingIsReleased() = runBlocking {
        val repository = repositoryWith(saved)
        val controller = AvailabilityController(repository, "hinton")
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.watchAvailability(today)
        }
        val newBooking = "2027-05-02"
        val draftNight = "2027-05-08"
        controller.showNextMonth()
        controller.onNightTap(newBooking, today)
        controller.onNightTap(draftNight, today)

        repository.saveAvailability(saved.copy(heldNights = saved.heldNights + newBooking))
        yield()
        assertTrue(controller.calendar!!.isHeld(newBooking))
        assertTrue(controller.calendar!!.isOpen(newBooking))

        repository.saveAvailability(saved)
        yield()
        assertFalse(controller.calendar!!.isHeld(newBooking))
        assertFalse(controller.calendar!!.isOpen(newBooking))
        assertTrue(controller.calendar!!.isOpen(draftNight))
        assertEquals(YearMonth.of(2027, 5), controller.month)
        assertTrue(repository.getAvailability("hinton").isOpen(newBooking))
        watch.cancelAndJoin()
    }

    @Test
    fun watchAvailability_offlineRefreshKeepsTheDraftVisible() = runBlocking {
        val backing = repositoryWith(saved)
        var offline = false
        val repository = object : CampsiteRepository by backing {
            override fun observeAvailability(campsiteId: String): Flow<AvailabilityCalendar> =
                if (offline) flow { throw IllegalStateException("offline") }
                else backing.observeAvailability(campsiteId)
        }
        val controller = loadedController(repository)
        controller.onNightTap("2027-05-08", today)
        val draft = controller.calendar
        offline = true

        controller.watchAvailability(today)

        assertEquals(draft, controller.calendar)
        assertNull(controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun watchAvailability_resubscribingReadsTheLatestCalendarAndKeepsTheDraft() = runBlocking {
        val repository = repositoryWith(saved)
        val controller = loadedController(repository)
        controller.onNightTap("2027-05-02", today)
        repository.saveAvailability(saved.copy(heldNights = emptyList()))
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.watchAvailability(today)
        }

        assertFalse(controller.calendar!!.isHeld("2027-05-01"))
        assertTrue(controller.calendar!!.isFree("2027-05-01"))
        assertFalse(controller.calendar!!.isOpen("2027-05-02"))
        watch.cancelAndJoin()
    }

    @Test
    fun saveCalendar_doesNotOverwriteANewerLiveSnapshot() = runBlocking {
        val backing = repositoryWith(saved)
        val writeStarted = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val repository = object : CampsiteRepository by backing {
            override suspend fun saveOpenNights(
                campsiteId: String,
                opened: Set<String>,
                closed: Set<String>,
            ): AvailabilityCalendar {
                val committed = backing.saveOpenNights(campsiteId, opened, closed)
                writeStarted.complete(Unit)
                finishWrite.await()
                return committed
            }
        }
        val controller = AvailabilityController(repository, "hinton")
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.watchAvailability(today)
        }
        controller.onNightTap("2027-05-08", today)
        val saving = launch { controller.saveCalendar() }
        writeStarted.await()

        val latest = backing.getAvailability("hinton").copy(heldNights = emptyList())
        backing.saveAvailability(latest)
        yield()
        assertFalse(controller.calendar!!.isHeld("2027-05-01"))
        finishWrite.complete(Unit)
        saving.join()

        assertEquals(latest, controller.calendar)
        assertFalse(controller.saving)
        watch.cancelAndJoin()
    }

    @Test
    fun showNextMonth_andShowPreviousMonth_moveOneMonth() {
        val controller = loadedController()
        controller.showNextMonth()
        assertEquals(YearMonth.of(2027, 5), controller.month)
        controller.showPreviousMonth()
        controller.showPreviousMonth()
        assertEquals(YearMonth.of(2027, 3), controller.month)
    }

    @Test
    fun onNightTap_opensAndClosesANight() {
        val controller = loadedController()
        controller.onNightTap("2027-05-08", today)
        assertTrue(controller.calendar!!.isOpen("2027-05-08"))
        controller.onNightTap("2027-05-08", today)
        assertFalse(controller.calendar!!.isOpen("2027-05-08"))
    }

    @Test
    fun onNightTap_explainsThatABookedNightCantBeClosed() {
        val controller = loadedController()
        controller.onNightTap("2027-05-01", today)
        assertTrue(controller.calendar!!.isOpen("2027-05-01"))
        assertEquals(
            "This night is booked. Reject the reservation first to close it.",
            controller.message,
        )
    }

    @Test
    fun onNightTap_explainsThatPastNightsCantChange() {
        val controller = loadedController()
        controller.onNightTap("2027-04-20", today)
        assertFalse(controller.calendar!!.isOpen("2027-04-20"))
        assertEquals("Past nights can't be changed.", controller.message)
    }

    @Test
    fun dateRange_opensEveryNightBetweenTheTwoTaps() {
        val controller = loadedController()
        controller.startRange(open = true)
        assertTrue(controller.pickingRange)
        controller.onNightTap("2027-05-08", today)
        assertEquals("2027-05-08", controller.rangeStart)
        controller.onNightTap("2027-05-10", today)
        assertTrue(controller.calendar!!.isOpen("2027-05-08"))
        assertTrue(controller.calendar!!.isOpen("2027-05-09"))
        assertTrue(controller.calendar!!.isOpen("2027-05-10"))
        // the range is done, so the next tap toggles one night again
        assertFalse(controller.pickingRange)
        assertNull(controller.rangeStart)
        assertNull(controller.message)
    }

    @Test
    fun closeRange_closesEveryNightBetweenTheTwoTaps() {
        val controller = loadedController()
        controller.onNightTap("2027-05-08", today)
        controller.onNightTap("2027-05-09", today)
        controller.startRange(open = false)
        assertFalse(controller.rangeOpens)
        controller.onNightTap("2027-05-09", today)
        controller.onNightTap("2027-05-08", today)
        assertFalse(controller.calendar!!.isOpen("2027-05-08"))
        assertFalse(controller.calendar!!.isOpen("2027-05-09"))
        assertFalse(controller.pickingRange)
        assertNull(controller.message)
    }

    @Test
    fun closeRange_keepsBookedNightsOpenAndSaysSo() {
        val controller = loadedController()
        controller.startRange(open = false)
        controller.onNightTap("2027-04-30", today)
        controller.onNightTap("2027-05-03", today)
        // the Saturday is booked, so it stays; the Sunday closes
        assertEquals(listOf("2027-05-01"), controller.calendar!!.openNights)
        assertEquals("Booked nights in that range stay open.", controller.message)
    }

    @Test
    fun cancelRange_changesNothing() {
        val controller = loadedController()
        controller.startRange(open = true)
        controller.onNightTap("2027-05-08", today)
        controller.cancelRange()
        assertFalse(controller.pickingRange)
        assertEquals(saved, controller.calendar)
    }

    @Test
    fun saveCalendar_savesTheOpenNights() = runBlocking {
        val repository = repositoryWith(saved)
        val controller = loadedController(repository)
        controller.onNightTap("2027-05-08", today)
        controller.saveCalendar()
        assertEquals(
            listOf("2027-05-01", "2027-05-02", "2027-05-08"),
            repository.getAvailability("hinton").openNights,
        )
        assertEquals("Availability saved", controller.message)
        assertFalse(controller.saving)
    }

    @Test
    fun saveCalendar_keepsABookingMadeWhileEditing() = runBlocking {
        val repository = repositoryWith(saved)
        val controller = loadedController(repository)
        controller.onNightTap("2027-05-08", today)
        // someone reserves Sunday the 2nd before the owner taps Save
        repository.saveAvailability(saved.copy(heldNights = listOf("2027-05-01", "2027-05-02")))
        controller.saveCalendar()
        val result = repository.getAvailability("hinton")
        assertEquals(listOf("2027-05-01", "2027-05-02"), result.heldNights)
        assertEquals(listOf("2027-05-01", "2027-05-02", "2027-05-08"), result.openNights)
    }

    @Test
    fun saveCalendar_keepsANightOpenIfItWasBookedAfterTheOwnerClosedIt() = runBlocking {
        val repository = repositoryWith(saved)
        val controller = loadedController(repository)
        // the owner closes Sunday the 2nd, then someone reserves it before the owner taps Save
        controller.onNightTap("2027-05-02", today)
        repository.saveAvailability(saved.copy(heldNights = listOf("2027-05-01", "2027-05-02")))
        controller.saveCalendar()
        val result = repository.getAvailability("hinton")
        assertEquals(listOf("2027-05-01", "2027-05-02"), result.openNights)
        assertEquals(listOf("2027-05-01", "2027-05-02"), result.heldNights)
    }

    @Test
    fun saveCalendar_saysSoWhenSavingFails() = runBlocking {
        // a repository that can't save, like Firestore when the phone goes offline
        val failing = object : CampsiteRepository by repositoryWith(saved) {
            override suspend fun saveOpenNights(
                campsiteId: String,
                opened: Set<String>,
                closed: Set<String>,
            ): AvailabilityCalendar = throw Exception("offline")
        }
        val controller = loadedController(failing)
        controller.saveCalendar()
        assertEquals("Couldn't save. Check your connection and try again.", controller.message)
        assertFalse(controller.saving)
    }

    @Test
    fun watchAvailability_setsErrorWhenTheRepositoryFails() = runBlocking {
        val failing = object : CampsiteRepository by FakeCampsiteRepository() {
            override fun observeAvailability(campsiteId: String): Flow<AvailabilityCalendar> =
                flow { throw Exception("offline") }
        }
        val controller = AvailabilityController(failing, "hinton")
        controller.watchAvailability(today)
        assertEquals("Unable to load availability.", controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun watchAvailability_doesNotSetErrorWhenCancelled() = runBlocking {
        // a repository that never answers, so the load is still running when it's cancelled
        val slow = object : CampsiteRepository by FakeCampsiteRepository() {
            override fun observeAvailability(campsiteId: String): Flow<AvailabilityCalendar> =
                flow { awaitCancellation() }
        }
        val controller = AvailabilityController(slow, "hinton")
        val load = launch { controller.watchAvailability(today) }
        yield() // let the load start
        load.cancelAndJoin()
        assertNull(controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun watchAvailability_rejectsNonOwner() = runBlocking {
        val repository = FakeCampsiteRepository(
            listOf(Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton Ridge")),
        ).also { it.saveAvailability(saved) }
        val controller = AvailabilityController(repository, "hinton", currentUserId = "other-user")

        controller.watchAvailability(today)

        assertNull(controller.calendar)
        assertEquals("You do not own this campsite.", controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun watchAvailability_rejectsRemovedCampsite() = runBlocking {
        val repository = FakeCampsiteRepository(
            listOf(Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton Ridge", removed = true)),
        ).also { it.saveAvailability(saved) }
        val controller = AvailabilityController(repository, "hinton", currentUserId = "owner-priya")

        controller.watchAvailability(today)

        assertNull(controller.calendar)
        assertEquals("You do not own this campsite.", controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun saveCalendar_refusesWhenCampsiteWasRemovedAfterLoad() = runBlocking {
        val repository = FakeCampsiteRepository(
            listOf(Campsite(id = "hinton", ownerId = "owner-priya", name = "Hinton Ridge")),
        ).also { it.saveAvailability(saved) }
        val controller = AvailabilityController(repository, "hinton", currentUserId = "owner-priya")
        launch(start = CoroutineStart.UNDISPATCHED) {
            controller.watchAvailability(today)
        }.cancelAndJoin()
        controller.onNightTap("2027-05-08", today)
        repository.removeCampsite("hinton")

        controller.saveCalendar()

        assertEquals("You do not own this campsite.", controller.message)
        assertFalse(repository.getAvailability("hinton").isOpen("2027-05-08"))
    }
}
