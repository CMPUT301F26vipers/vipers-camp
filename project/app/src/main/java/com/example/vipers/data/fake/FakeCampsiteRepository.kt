/*
 * FakeCampsiteRepository.kt
 * An in-memory CampsiteRepository for unit and intent tests (a test double for the Repository
 * pattern). Nothing is saved to Firestore, and everything is lost when the app closes.
 * Known issues: none. Lives in main (not test) so both unit tests and intent tests can use it.
 */
package com.example.vipers.data.fake

import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.ImageRepository

/** Keeps campsites in a map instead of Firestore. Pass [initial] to start with some campsites. */
class FakeCampsiteRepository(
    initial: List<Campsite> = emptyList(),
    private val images: ImageRepository? = null,
) : CampsiteRepository {

    // Campsites by ID, like documents in a Firestore collection.
    private val campsites = initial.associateBy { it.id }.toMutableMap()
    private val calendars = mutableMapOf<String, AvailabilityCalendar>()
    private var nextId = 1

    override suspend fun addCampsite(campsite: Campsite): String {
        val id = campsite.id.ifEmpty { "campsite-${nextId++}" }
        campsites[id] = campsite.copy(id = id)
        return id
    }

    override fun newCampsiteId(): String = "campsite-${nextId++}"

    override suspend fun getCampsite(id: String): Campsite? = campsites[id]

    override suspend fun updateCampsite(campsite: Campsite) {
        val saved = campsites[campsite.id]
            ?: throw NoSuchElementException("No campsite with ID ${campsite.id}")
        // Copies only what the owner can edit, like the Firestore version.
        campsites[campsite.id] = saved.copy(
            name = campsite.name,
            address = campsite.address,
            region = campsite.region,
            description = campsite.description,
            maxOccupancy = campsite.maxOccupancy,
            tags = campsite.tags,
            pricePerNightCents = campsite.pricePerNightCents,
            rules = campsite.rules,
            cancellationPolicy = campsite.cancellationPolicy,
            lat = campsite.lat,
            lng = campsite.lng,
            imageId = campsite.imageId,
        )
    }

    override suspend fun markCampsiteDeleting(id: String) {
        val saved = campsites[id] ?: return
        campsites[id] = saved.copy(deleting = true)
    }

    override suspend fun removeCampsite(id: String) {
        val saved = campsites[id] ?: return
        campsites[id] = saved.copy(removed = true, deleting = false)
    }

    override suspend fun getCampsitesByOwner(ownerId: String): List<Campsite> =
        campsites.values.filter { it.ownerId == ownerId && !it.removed }

    override suspend fun getAllCampsites(): List<Campsite> =
        campsites.values.filter { !it.removed }

    override suspend fun getAvailability(campsiteId: String): AvailabilityCalendar =
        calendars[campsiteId] ?: AvailabilityCalendar(campsiteId = campsiteId)

    override suspend fun saveAvailability(calendar: AvailabilityCalendar) {
        calendars[calendar.campsiteId] = calendar
    }

    override suspend fun clearImageIfMatches(campsiteId: String, imageId: String) {
        val saved = campsites[campsiteId]
        if (saved != null && saved.imageId == imageId) {
            campsites[campsiteId] = saved.copy(imageId = null)
        }
        images?.deleteImage(imageId)
    }

    /** Updates the campsite's rating totals after an entrant rates it (US 01.13.01). */
    fun updateRatingStats(campsiteId: String, ratingSum: Int, ratingCount: Int) {
        val saved = campsites[campsiteId] ?: return
        campsites[campsiteId] = saved.copy(ratingSum = ratingSum, ratingCount = ratingCount)
    }
}
