/*
 * CampsiteRepository.kt
 * What the app can do with campsites, without saying how they are stored (Repository pattern).
 * FirestoreCampsiteRepository stores them in Firestore; FakeCampsiteRepository keeps them in
 * memory for tests.
 * Known issues: only the methods needed for the half-way checkpoint. Search, ratings and
 * removal from the CRC card are added by the stories that need them.
 */
package com.example.vipers.domain.repository

import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import kotlinx.coroutines.flow.Flow

/** Saves and loads [Campsite]s. */
interface CampsiteRepository {

    /**
     * Saves a new [campsite] and returns its ID: [campsite]'s own ID if it has one (e.g. from
     * [newCampsiteId]), or a new one. Offline, the campsite is saved on the phone first and
     * uploaded once it reconnects.
     */
    suspend fun addCampsite(campsite: Campsite): String

    /**
     * Makes a new, unused campsite ID without saving anything, so a photo can be saved for a
     * campsite before the campsite itself (US 02.01.02b).
     */
    fun newCampsiteId(): String

    /** Loads the campsite with this [id], or returns null if there is none. */
    suspend fun getCampsite(id: String): Campsite?

    /**
     * Saves the details an owner can edit (name, address, region, description, maxOccupancy, tags,
     * pricePerNightCents, rules, cancellationPolicy, the map location lat and lng, and the photo's
     * imageId) to the campsite with [campsite]'s ID (US 02.01.03, 02.01.02c, 02.01.02b). Every
     * other stored field keeps its saved value, whatever [campsite] holds.
     *
     * @throws NoSuchElementException if there is no campsite with that ID.
     */
    suspend fun updateCampsite(campsite: Campsite)

    /**
     * Persists and awaits `deleting = true` on [id] before removal cleanup begins, so concurrent
     * lottery creation, editing, or invite acceptance cannot newly attach this campsite while keeping
     * it reachable for deletion retries. Does nothing if there is none.
     */
    suspend fun markCampsiteDeleting(id: String)

    /**
     * Marks the campsite with this [id] as removed (`removed = true`, `deleting = false`) and
     * awaits the write, so it's hidden everywhere (e.g. when its owner deletes their profile,
     * US 01.08.01). Does nothing if there is none.
     */
    suspend fun removeCampsite(id: String)

    /** Loads the campsites listed by [ownerId] that haven't been removed (My Campsites). */
    suspend fun getCampsitesByOwner(ownerId: String): List<Campsite>

    /** Loads every campsite that hasn't been removed (Home search). */
    suspend fun getAllCampsites(): List<Campsite>

    /** Loads the open and booked nights of [campsiteId], or an empty calendar if none are set. */
    suspend fun getAvailability(campsiteId: String): AvailabilityCalendar

    /** Emits the current availability for [campsiteId] and changes while collected. */
    fun observeAvailability(campsiteId: String): Flow<AvailabilityCalendar>

    /** Applies owner edits to the latest calendar atomically, preserving all booking holds. */
    suspend fun saveOpenNights(
        campsiteId: String,
        opened: Set<String>,
        closed: Set<String>,
    ): AvailabilityCalendar

    /** Saves [calendar] for its campsite, replacing the old one. */
    suspend fun saveAvailability(calendar: AvailabilityCalendar)

    /**
     * Clears [Campsite.imageId] on [campsiteId] only if it currently matches [imageId], and deletes
     * the image [imageId], atomically (US 03.03.01). Preserves all other campsite fields, and leaves
     * any replacement photo untouched.
     */
    suspend fun clearImageIfMatches(campsiteId: String, imageId: String)
}
