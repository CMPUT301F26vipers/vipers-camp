/*
 * FirestoreCampsiteRepository.kt
 * The real CampsiteRepository: saves and loads campsites in the Firestore "campsites" collection,
 * and their open and booked nights in "availability" (Repository pattern).
 * Known issues: fields are mapped by hand because Firestore can't fill in Kotlin `val` properties.
 */
package com.example.vipers.data.firestore

import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.Region
import com.example.vipers.domain.repository.CampsiteRepository
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Stores campsites in Firestore. */
class FirestoreCampsiteRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) : CampsiteRepository {

    private val collection = db.collection("campsites")
    private val availability = db.collection("availability")

    override suspend fun addCampsite(campsite: Campsite): String {
        // keeps a given ID (from newCampsiteId), like the fake; otherwise Firestore makes a new one
        val doc = if (campsite.id.isNotEmpty()) {
            collection.document(campsite.id)
        } else {
            collection.document()
        }
        // Not awaited: offline, set() only finishes once the phone reconnects, so Publish would
        // hang. Firestore keeps the write on the phone and sends it when it's back online.
        doc.set(campsite.copy(id = doc.id).toMap())
        return doc.id
    }

    // Firestore makes the random ID on the phone, without saving or going online.
    override fun newCampsiteId(): String = collection.document().id

    override suspend fun getCampsite(id: String): Campsite? {
        val snapshot = collection.document(id).get().await()
        return if (snapshot.exists()) snapshot.toCampsite() else null
    }

    override suspend fun updateCampsite(campsite: Campsite) {
        val doc = collection.document(campsite.id)
        if (!doc.get().await().exists()) {
            throw NoSuchElementException("No campsite with ID ${campsite.id}")
        }
        // Not awaited, for the same reason as addCampsite: offline, Save would hang.
        doc.update(campsite.toEditableFields())
    }

    override suspend fun markCampsiteDeleting(id: String) {
        val doc = collection.document(id)
        if (!doc.get(Source.SERVER).await().exists()) return
        doc.update("deleting", true).await()
    }

    override suspend fun removeCampsite(id: String) {
        val doc = collection.document(id)
        if (!doc.get(Source.SERVER).await().exists()) return
        doc.update(mapOf("removed" to true, "deleting" to false)).await()
    }

    override suspend fun getCampsitesByOwner(ownerId: String): List<Campsite> =
        collection
            .whereEqualTo("ownerId", ownerId)
            .whereEqualTo("removed", false)
            .get().await()
            .documents.map { it.toCampsite() }

    override suspend fun getAllCampsites(): List<Campsite> =
        collection
            .whereEqualTo("removed", false)
            .get().await()
            .documents.map { it.toCampsite() }

    override suspend fun getAvailability(campsiteId: String): AvailabilityCalendar =
        availability.document(campsiteId).get().await().toAvailabilityCalendar()

    override fun observeAvailability(campsiteId: String): Flow<AvailabilityCalendar> = callbackFlow {
        val listener = availability.document(campsiteId).addSnapshotListener { snapshot, error ->
            if (error != null) close(error)
            else if (snapshot != null) trySend(snapshot.toAvailabilityCalendar())
        }
        awaitClose { listener.remove() }
    }

    override suspend fun saveOpenNights(
        campsiteId: String,
        opened: Set<String>,
        closed: Set<String>,
    ): AvailabilityCalendar {
        val doc = availability.document(campsiteId)
        return db.runTransaction { transaction ->
            val latest = transaction.get(doc).toAvailabilityCalendar()
            val saved = latest.withOpenNightEdits(opened, closed)
            transaction.set(
                doc,
                mapOf("campsiteId" to campsiteId, "openNights" to saved.openNights),
                SetOptions.merge(),
            )
            saved
        }.await()
    }

    override suspend fun saveAvailability(calendar: AvailabilityCalendar) {
        availability.document(calendar.campsiteId).set(
            mapOf(
                "campsiteId" to calendar.campsiteId,
                "openNights" to calendar.openNights,
                "heldNights" to calendar.heldNights,
            )
        ).await()
    }

    override suspend fun clearImageIfMatches(campsiteId: String, imageId: String) {
        val campsiteRef = collection.document(campsiteId)
        val imageRef = db.collection("images").document(imageId)
        db.runTransaction { tx ->
            val snap = tx.get(campsiteRef)
            if (snap.exists() && snap.getString("imageId") == imageId) {
                tx.update(campsiteRef, "imageId", null)
            }
            tx.delete(imageRef)
            null
        }.await()
    }
}

private fun DocumentSnapshot.toAvailabilityCalendar() = AvailabilityCalendar(
    campsiteId = id,
    openNights = getStringList("openNights"),
    heldNights = getStringList("heldNights"),
)

/** Turns a campsite into the fields saved in its Firestore document. */
fun Campsite.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "ownerId" to ownerId,
    "name" to name,
    "address" to address,
    "region" to region.name,
    "description" to description,
    "maxOccupancy" to maxOccupancy,
    "tags" to tags,
    "pricePerNightCents" to pricePerNightCents,
    "rules" to rules,
    "cancellationPolicy" to cancellationPolicy,
    "imageId" to imageId,
    "lat" to lat,
    "lng" to lng,
    "ratingSum" to ratingSum,
    "ratingCount" to ratingCount,
    "deleting" to deleting,
    "removed" to removed,
)

/**
 * The fields an owner can edit, which are all that updateCampsite writes (US 02.01.03), including
 * the map location (US 02.01.02c) and the photo's imageId (US 02.01.02b); null clears them. Leaving
 * out ownerId, ratingSum, ratingCount and removed keeps their saved values.
 */
fun Campsite.toEditableFields(): Map<String, Any?> = mapOf(
    "name" to name,
    "address" to address,
    "region" to region.name,
    "description" to description,
    "maxOccupancy" to maxOccupancy,
    "tags" to tags,
    "pricePerNightCents" to pricePerNightCents,
    "rules" to rules,
    "cancellationPolicy" to cancellationPolicy,
    "lat" to lat,
    "lng" to lng,
    "imageId" to imageId,
)

/** Builds a campsite from its Firestore document. Missing fields get the model's defaults. */
fun DocumentSnapshot.toCampsite(): Campsite = Campsite(
    id = id,
    ownerId = getString("ownerId") ?: "",
    name = getString("name") ?: "",
    address = getString("address") ?: "",
    region = getString("region")?.let { Region.valueOf(it) } ?: Region.BANFF,
    description = getString("description") ?: "",
    maxOccupancy = getInt("maxOccupancy") ?: 1,
    tags = getStringList("tags"),
    pricePerNightCents = getLong("pricePerNightCents") ?: 0,
    rules = getString("rules") ?: "",
    cancellationPolicy = getString("cancellationPolicy") ?: "",
    imageId = getString("imageId"),
    lat = getDouble("lat"),
    lng = getDouble("lng"),
    ratingSum = getInt("ratingSum") ?: 0,
    ratingCount = getInt("ratingCount") ?: 0,
    deleting = getBoolean("deleting") ?: false,
    removed = getBoolean("removed") ?: false,
)
