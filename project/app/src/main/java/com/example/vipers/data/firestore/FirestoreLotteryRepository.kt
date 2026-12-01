/*
 * FirestoreLotteryRepository.kt
 * The real LotteryRepository: lotteries in the Firestore "lotteries" collection and their
 * waiting-list entries in "lotteryEntries" (Repository pattern).
 * Known issues: fields are mapped by hand because Firestore can't fill in Kotlin `val` properties.
 * Draw transaction not tested against real Firestore yet.
 */
package com.example.vipers.data.firestore

import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.DrawManifestChunk
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.Notification
import com.example.vipers.domain.model.NotificationType
import com.example.vipers.domain.model.validateLottery
import com.example.vipers.domain.repository.AcceptInviteResult
import com.example.vipers.domain.repository.DeclineTransactionResult
import com.example.vipers.domain.repository.DrawTransactionResult
import com.example.vipers.domain.repository.JoinWaitingListResult
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.RemoveCampsiteFromLotteryResult
import com.example.vipers.domain.repository.UpdateLotteryResult
import com.example.vipers.domain.service.NotificationService
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Stores lotteries and their entries in Firestore. */
class FirestoreLotteryRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) : LotteryRepository {

    private val lotteries = db.collection("lotteries")
    private val entries = db.collection("lotteryEntries")
    private val notifications = db.collection("notifications")
    private val campsites = db.collection("campsites")
    private val availability = db.collection("availability")

    override suspend fun addLottery(lottery: Lottery): String {
        val doc = lotteries.document()
        val cleanCampsiteIds = lottery.campsiteIds.filter { it.isNotBlank() }.distinct()
        val cleanPendingIds = lottery.pendingCampsiteIds
            .filter { it.isNotBlank() && it !in cleanCampsiteIds }
            .distinct()
        val normalized = lottery.copy(
            id = doc.id,
            ownerIds = listOf(lottery.ownerId).filter { it.isNotBlank() },
            campsiteIds = cleanCampsiteIds,
            pendingCampsiteIds = cleanPendingIds,
            creatorRevoked = false,
        )
        val now = System.currentTimeMillis()
        db.runTransaction { tx ->
            if (cleanCampsiteIds.isEmpty()) {
                throw IllegalStateException("Select a campsite")
            }
            for (cid in cleanCampsiteIds) {
                val siteSnap = tx.get(campsites.document(cid))
                if (!siteSnap.exists()) {
                    throw IllegalStateException(
                        "One or more selected campsites are no longer available or you do not own them.",
                    )
                }
                val site = siteSnap.toCampsite()
                if (site.removed || site.deleting || site.ownerId != normalized.ownerId) {
                    throw IllegalStateException(
                        "One or more selected campsites are no longer available or you do not own them.",
                    )
                }
            }
            val invitedSites = cleanPendingIds.map { cid ->
                val siteSnap = tx.get(campsites.document(cid))
                if (!siteSnap.exists()) {
                    throw IllegalStateException("One or more invited campsites are no longer available.")
                }
                val site = siteSnap.toCampsite()
                if (site.removed || site.deleting || site.ownerId == normalized.ownerId) {
                    throw IllegalStateException("One or more invited campsites are no longer available.")
                }
                site
            }
            tx.set(doc, normalized.toMap())
            for (site in invitedSites) {
                val noticeRef = notifications.document(NotificationService.lotteryInviteNoticeId(doc.id, site.id))
                val notice = NotificationService.lotteryInviteNotice(normalized, site, now)
                tx.set(noticeRef, notice.toMap())
            }
            doc.id
        }.await()
        return doc.id
    }

    override suspend fun getLottery(id: String): Lottery? {
        val snapshot = lotteries.document(id).get().await()
        return if (snapshot.exists()) snapshot.toLottery() else null
    }

    override suspend fun getLotteriesForCampsite(campsiteId: String): List<Lottery> =
        getLotteriesForCampsite(campsiteId, Source.DEFAULT)

    override suspend fun getLotteriesForCampsiteDeletion(campsiteId: String): List<Lottery> =
        getLotteriesForCampsite(campsiteId, Source.SERVER)

    private suspend fun getLotteriesForCampsite(campsiteId: String, source: Source): List<Lottery> =
        lotteries
            .whereArrayContains("campsiteIds", campsiteId)
            .whereEqualTo("removed", false)
            .get(source).await()
            .documents.map { it.toLottery() }

    // filters removed on the device so the query needs no composite index
    override suspend fun getLotteriesWithPendingCampsite(campsiteId: String): List<Lottery> =
        lotteries
            .whereArrayContains("pendingCampsiteIds", campsiteId)
            .get(Source.SERVER).await()
            .documents.map { it.toLottery() }
            .filter { !it.removed }

    override suspend fun getLotteriesByCreator(ownerId: String): List<Lottery> {
        if (ownerId.isBlank()) return emptyList()
        return lotteries
            .whereEqualTo("ownerId", ownerId)
            .get(Source.SERVER).await()
            .documents.map { it.toLottery() }
            .filter { !it.removed }
    }

    override suspend fun revokeCreatorAccess(lotteryId: String, creatorId: String) {
        if (lotteryId.isBlank() || creatorId.isBlank()) return
        val lotteryRef = lotteries.document(lotteryId)
        db.runTransaction { tx ->
            val snap = tx.get(lotteryRef)
            if (!snap.exists()) return@runTransaction
            val lottery = snap.toLottery()
            if (lottery.removed || !lottery.isCreatedBy(creatorId)) return@runTransaction
            val remainingOwners = normalizeLotteryOwnerIds(
                ownerId = lottery.ownerId,
                candidateOwnerIds = lottery.effectiveOwnerIds,
                creatorRevoked = true,
            )
            if (!lottery.creatorRevoked || snap.getStringList("ownerIds") != remainingOwners) {
                tx.update(
                    lotteryRef,
                    mapOf(
                        "creatorRevoked" to true,
                        "ownerIds" to remainingOwners,
                    ),
                )
            }
        }.await()
    }

    override suspend fun getLotteriesToDraw(now: Long): List<Lottery> =
        // only asks for undrawn lotteries and checks the dates here, so Firestore doesn't need a
        // composite index for drawnAt and registrationEnd together
        lotteries
            .whereEqualTo("drawnAt", null)
            .get().await()
            .documents.map { it.toLottery() }
            .filter { it.isDueForDraw(now) }

    override suspend fun closeRegistration(lotteryId: String, now: Long, callerId: String?): Boolean {
        val lotteryDoc = lotteries.document(lotteryId)
        return db.runTransaction { tx ->
            val snap = tx.get(lotteryDoc)
            if (!snap.exists()) return@runTransaction false
            val lottery = snap.toLottery()
            if (callerId != null && !lottery.hasCreatorAccess(callerId)) return@runTransaction false
            if (!lottery.canOwnerDraw(now)) return@runTransaction false
            val updates = mutableMapOf<String, Any>()
            if (now < lottery.registrationEnd) {
                updates["registrationEnd"] = now
            }
            if (now < lottery.bookingStart && now < lottery.bookingEnd) {
                updates["bookingStart"] = now
            }
            if (updates.isNotEmpty()) {
                tx.update(lotteryDoc, updates)
            }
            true
        }.await()
    }

    override suspend fun acceptInvite(
        lotteryId: String,
        campsiteId: String,
        callerId: String,
        now: Long,
    ): AcceptInviteResult {
        if (callerId.isBlank()) {
            return AcceptInviteResult.Error("User ID is required.")
        }
        val lotteryRef = lotteries.document(lotteryId)
        val inviteRef = notifications.document(NotificationService.lotteryInviteNoticeId(lotteryId, campsiteId))
        val campsiteRef = campsites.document(campsiteId)
        val entryRef = entries.document(LotteryEntry.idFor(lotteryId, callerId))
        val availRef = availability.document(campsiteId)

        return try {
            db.runTransaction { tx ->
                // All reads first (Firestore transaction requirement)
                val lotterySnap = tx.get(lotteryRef)
                val inviteSnap = tx.get(inviteRef)
                val campsiteSnap = tx.get(campsiteRef)
                val entrySnap = tx.get(entryRef)
                val availSnap = tx.get(availRef)

                if (!lotterySnap.exists()) {
                    return@runTransaction AcceptInviteResult.Error("Lottery not found.")
                }
                val lottery = lotterySnap.toLottery()
                if (lottery.removed) {
                    return@runTransaction AcceptInviteResult.Error("Lottery not found.")
                }

                if (!inviteSnap.exists()) {
                    return@runTransaction AcceptInviteResult.Error("Invitation not found.")
                }
                val invite = inviteSnap.toNotification()
                if (
                    invite.type != NotificationType.LOTTERY_INVITE ||
                    invite.lotteryId != lotteryId ||
                    invite.campsiteId != campsiteId
                ) {
                    return@runTransaction AcceptInviteResult.Error("Invitation not found.")
                }
                if (invite.recipientId != callerId) {
                    return@runTransaction AcceptInviteResult.Error(
                        "Only the invited campsite owner can accept this invitation.",
                    )
                }

                if (!campsiteSnap.exists()) {
                    return@runTransaction AcceptInviteResult.Error(
                        "This campsite is no longer available or you do not own it.",
                    )
                }
                val campsite = campsiteSnap.toCampsite()
                if (campsite.removed || campsite.deleting || campsite.ownerId != callerId) {
                    return@runTransaction AcceptInviteResult.Error(
                        "This campsite is no longer available or you do not own it.",
                    )
                }

                if (campsiteId in lottery.campsiteIds) {
                    val cleanedPending = lottery.pendingCampsiteIds.filter { it != campsiteId }
                    val updatedOwners = normalizeLotteryOwnerIds(
                        ownerId = lottery.ownerId,
                        candidateOwnerIds = lottery.effectiveOwnerIds + callerId,
                        creatorRevoked = lottery.creatorRevoked,
                    )
                    if (cleanedPending != lottery.pendingCampsiteIds || updatedOwners != lottery.ownerIds) {
                        tx.update(
                            lotteryRef,
                            mapOf(
                                "pendingCampsiteIds" to cleanedPending,
                                "ownerIds" to updatedOwners,
                            ),
                        )
                    }
                    if (!invite.read) {
                        tx.update(inviteRef, "read", true)
                    }
                    return@runTransaction AcceptInviteResult.AlreadyAccepted
                }

                if (lottery.creatorRevoked || campsiteId !in lottery.pendingCampsiteIds) {
                    return@runTransaction AcceptInviteResult.Error("This invitation is no longer pending.")
                }

                val blockedReason = lottery.editBlockedReason(now)
                if (blockedReason != null) {
                    return@runTransaction AcceptInviteResult.Error(blockedReason)
                }

                val existingEntryStatus = if (entrySnap.exists()) entrySnap.getString("status") else null
                if (existingEntryStatus == EntryStatus.WAITING.name || callerId in lottery.waitingUserIds) {
                    return@runTransaction AcceptInviteResult.Error(
                        "Please leave the waiting list before accepting this lottery invite.",
                    )
                }

                val calendar = AvailabilityCalendar(
                    campsiteId = campsiteId,
                    openNights = availSnap.getStringList("openNights"),
                    heldNights = availSnap.getStringList("heldNights"),
                )
                val hasUnavailableNights = lottery.nightsOffered.distinct().any { night -> !calendar.isFree(night) }
                if (hasUnavailableNights) {
                    return@runTransaction AcceptInviteResult.Error(
                        "One or more offered nights are no longer open and available at ${campsite.name}.",
                    )
                }

                tx.update(
                    lotteryRef,
                    mapOf(
                        "campsiteIds" to (lottery.campsiteIds + campsiteId).distinct(),
                        "pendingCampsiteIds" to lottery.pendingCampsiteIds.filter { it != campsiteId },
                        "ownerIds" to normalizeLotteryOwnerIds(
                            ownerId = lottery.ownerId,
                            candidateOwnerIds = lottery.effectiveOwnerIds + callerId,
                            creatorRevoked = lottery.creatorRevoked,
                        ),
                    ),
                )
                if (!invite.read) {
                    tx.update(inviteRef, "read", true)
                }
                AcceptInviteResult.Accepted
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AcceptInviteResult.Error("Couldn't accept the invitation. Check your connection and try again.")
        }
    }

    override suspend fun removeCampsiteFromLottery(
        lotteryId: String,
        campsiteId: String,
        callerId: String,
        now: Long,
        enforceEditable: Boolean,
    ): RemoveCampsiteFromLotteryResult {
        val lotteryRef = lotteries.document(lotteryId)
        return try {
            db.runTransaction { tx ->
                val lotterySnap = tx.get(lotteryRef)
                if (!lotterySnap.exists()) {
                    return@runTransaction RemoveCampsiteFromLotteryResult.Error("Lottery not found.")
                }
                val lottery = lotterySnap.toLottery()
                if (lottery.removed) {
                    return@runTransaction RemoveCampsiteFromLotteryResult.Error("Lottery not found.")
                }

                if (enforceEditable) {
                    if (callerId.isBlank() || !lottery.isOwnedBy(callerId)) {
                        return@runTransaction RemoveCampsiteFromLotteryResult.Error(
                            "You do not have permission to modify this lottery.",
                        )
                    }
                    val blockedReason = lottery.editBlockedReason(now)
                    if (blockedReason != null) {
                        return@runTransaction RemoveCampsiteFromLotteryResult.Error(blockedReason)
                    }
                }

                if (campsiteId !in lottery.campsiteIds) {
                    if (!enforceEditable) {
                        if (campsiteId in lottery.pendingCampsiteIds) {
                            tx.update(
                                lotteryRef,
                                "pendingCampsiteIds",
                                lottery.pendingCampsiteIds.filter { it != campsiteId },
                            )
                        }
                        return@runTransaction RemoveCampsiteFromLotteryResult.Removed
                    }
                    return@runTransaction RemoveCampsiteFromLotteryResult.Error(
                        "This campsite is not in this lottery.",
                    )
                }

                val siteById = lottery.campsiteIds.distinct().associateWith { cid ->
                    val snap = tx.get(campsites.document(cid))
                    if (snap.exists()) snap.toCampsite() else null
                }

                val targetSite = siteById[campsiteId]
                if (targetSite == null || targetSite.ownerId != callerId) {
                    return@runTransaction RemoveCampsiteFromLotteryResult.Error(
                        "You can only remove your own campsites from this lottery.",
                    )
                }

                val remainingCampsiteIds = lottery.campsiteIds.filter { it != campsiteId }
                if (enforceEditable) {
                    if (remainingCampsiteIds.isEmpty()) {
                        return@runTransaction RemoveCampsiteFromLotteryResult.Error(
                            "A lottery must cover at least one campsite.",
                        )
                    }
                    if (lottery.hasCreatorAccess(callerId)) {
                        val hasCreatorSiteLeft = remainingCampsiteIds.any { cid ->
                            val site = siteById[cid]
                            site != null && !site.removed && !site.deleting && site.ownerId == lottery.ownerId
                        }
                        if (!hasCreatorSiteLeft) {
                            return@runTransaction RemoveCampsiteFromLotteryResult.Error(
                                "You cannot remove your last campsite from a lottery you created.",
                            )
                        }
                    }
                }

                val updatedOwnerIds = normalizeLotteryOwnerIds(
                    ownerId = lottery.ownerId,
                    candidateOwnerIds = remainingCampsiteIds.mapNotNull { cid ->
                        siteById[cid]?.takeIf { !it.removed }?.ownerId
                    },
                    creatorRevoked = lottery.creatorRevoked,
                )

                tx.update(
                    lotteryRef,
                    mapOf(
                        "campsiteIds" to remainingCampsiteIds,
                        "pendingCampsiteIds" to lottery.pendingCampsiteIds.filter { it != campsiteId },
                        "ownerIds" to updatedOwnerIds,
                    ),
                )
                RemoveCampsiteFromLotteryResult.Removed
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RemoveCampsiteFromLotteryResult.Error("Couldn't remove the campsite. Check your connection and try again.")
        }
    }

    override suspend fun updateLottery(
        lottery: Lottery,
        callerId: String,
        now: Long,
        zone: ZoneId,
    ): UpdateLotteryResult {
        val lotteryRef = lotteries.document(lottery.id)
        return try {
            db.runTransaction { tx ->
                val snapshot = tx.get(lotteryRef)
                if (!snapshot.exists()) {
                    return@runTransaction UpdateLotteryResult.Error("Lottery not found")
                }
                val stored = snapshot.toLottery()

                if (callerId.isBlank() || !stored.hasCreatorAccess(callerId)) {
                    return@runTransaction UpdateLotteryResult.Error("You do not own this lottery")
                }

                val blockedReason = stored.editBlockedReason(now)
                if (blockedReason != null) {
                    return@runTransaction UpdateLotteryResult.ReadOnly(blockedReason)
                }

                val submittedIds = lottery.campsiteIds.filter { it.isNotBlank() }.distinct()
                val requestedPendingIds = lottery.pendingCampsiteIds.filter { it.isNotBlank() }.distinct()
                val currentWaitingCount = stored.waitingUserIds.size

                // Perform all campsite, availability, and existing notice reads before writes.
                val allReferencedIds = (stored.campsiteIds + submittedIds + requestedPendingIds + stored.pendingCampsiteIds)
                    .filter { it.isNotBlank() }
                    .distinct()
                val siteById = allReferencedIds.associateWith { cid ->
                    val snap = tx.get(campsites.document(cid))
                    if (snap.exists()) snap.toCampsite() else null
                }

                val storedCoOwnerIds = stored.effectiveOwnerIds.filter { it != stored.ownerId }.toSet()
                val preservedCoOwnerIds = stored.campsiteIds.filter { cid ->
                    val site = siteById[cid]
                    site != null &&
                        !site.removed &&
                        !site.deleting &&
                        site.ownerId != stored.ownerId &&
                        site.ownerId in storedCoOwnerIds
                }

                val creatorSubmittedIds = submittedIds.filter { it !in preservedCoOwnerIds }
                for (cid in creatorSubmittedIds) {
                    val site = siteById[cid]
                    if (site == null || site.removed || site.deleting || site.ownerId != stored.ownerId) {
                        return@runTransaction UpdateLotteryResult.Error(
                            "One or more selected campsites are no longer available or you do not own them.",
                        )
                    }
                }
                if (creatorSubmittedIds.isEmpty()) {
                    return@runTransaction UpdateLotteryResult.Error("Select a campsite")
                }

                val finalCampsiteIds = (creatorSubmittedIds + preservedCoOwnerIds).distinct()
                val finalOwnerIds = normalizeLotteryOwnerIds(
                    ownerId = stored.ownerId,
                    candidateOwnerIds = finalCampsiteIds.mapNotNull { cid ->
                        siteById[cid]?.takeIf { !it.removed && !it.deleting }?.ownerId
                    },
                    creatorRevoked = stored.creatorRevoked,
                )

                val retainedPending = stored.pendingCampsiteIds.filter { cid ->
                    cid !in finalCampsiteIds &&
                        siteById[cid]?.let { !it.removed && !it.deleting && it.ownerId != stored.ownerId } == true
                }
                val addedPending = requestedPendingIds.filter { cid ->
                    cid !in finalCampsiteIds && cid !in stored.pendingCampsiteIds
                }
                val addedPendingSites = mutableListOf<Campsite>()
                for (cid in addedPending) {
                    val site = siteById[cid]
                    if (site == null || site.removed || site.deleting || site.ownerId == stored.ownerId) {
                        return@runTransaction UpdateLotteryResult.Error(
                            "One or more invited campsites are no longer available.",
                        )
                    }
                    addedPendingSites.add(site)
                }
                val finalPendingIds = (retainedPending + addedPending).distinct()

                val storedIds = stored.campsiteIds.filter { it.isNotBlank() }.toSet()
                val storedNights = stored.nightsOffered.toSet()
                val hasAddedNight = lottery.nightsOffered.any { it !in storedNights }
                val idsNeedingCalendars = finalCampsiteIds.filter { cid ->
                    cid !in storedIds || hasAddedNight
                }
                val calendarsByCampsiteId = if (idsNeedingCalendars.isNotEmpty()) {
                    idsNeedingCalendars.associateWith { cid ->
                        val calSnap = tx.get(availability.document(cid))
                        AvailabilityCalendar(
                            campsiteId = cid,
                            openNights = calSnap.getStringList("openNights"),
                            heldNights = calSnap.getStringList("heldNights"),
                        )
                    }
                } else {
                    null
                }

                val normalizedLottery = lottery.copy(
                    campsiteIds = finalCampsiteIds,
                    pendingCampsiteIds = finalPendingIds,
                    ownerIds = finalOwnerIds,
                )

                val validationErrors = validateLottery(
                    lottery = normalizedLottery,
                    now = now,
                    storedLottery = stored,
                    currentWaitingCount = currentWaitingCount,
                    zone = zone,
                    calendarsByCampsiteId = calendarsByCampsiteId,
                )
                if (validationErrors.isNotEmpty()) {
                    return@runTransaction UpdateLotteryResult.Error(validationErrors.first())
                }

                tx.update(
                    lotteryRef,
                    normalizedLottery.toEditableFields() + mapOf(
                        "ownerIds" to finalOwnerIds,
                        "pendingCampsiteIds" to finalPendingIds,
                    ),
                )
                for (site in addedPendingSites) {
                    val ref = notifications.document(NotificationService.lotteryInviteNoticeId(stored.id, site.id))
                    val notice = NotificationService.lotteryInviteNotice(normalizedLottery, site, now)
                    tx.set(ref, notice.toMap())
                }
                UpdateLotteryResult.Success
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UpdateLotteryResult.Error("Couldn't save. Check your connection and try again.")
        }
    }

    override suspend fun joinWaitingList(entry: LotteryEntry, now: Long): JoinWaitingListResult {
        val lotteryRef = lotteries.document(entry.lotteryId)
        val entryRef = entries.document(LotteryEntry.idFor(entry.lotteryId, entry.userId))

        // Preload/initialize waitingUserIds if a legacy document in Firestore didn't have it
        val preloadedSnapshot = lotteryRef.get().await()
        if (preloadedSnapshot.exists() && preloadedSnapshot.get("waitingUserIds") == null) {
            val existingWaitingIds = entries
                .whereEqualTo("lotteryId", entry.lotteryId)
                .whereEqualTo("status", EntryStatus.WAITING.name)
                .get().await()
                .documents.mapNotNull { it.getString("userId") }
            lotteryRef.update("waitingUserIds", existingWaitingIds).await()
        }

        return db.runTransaction { transaction ->
            val lotterySnap = transaction.get(lotteryRef)
            if (!lotterySnap.exists()) {
                return@runTransaction JoinWaitingListResult.Error("No lottery with ID ${entry.lotteryId}")
            }
            val lottery = lotterySnap.toLottery()

            if (lottery.removed || !lottery.canEntrantJoin(now)) {
                return@runTransaction JoinWaitingListResult.Error("Registration is closed")
            }

            if (lottery.isOwnedBy(entry.userId)) {
                return@runTransaction JoinWaitingListResult.Error("Owners cannot join their own lottery")
            }

            if (lottery.drawnAt != null) {
                return@runTransaction JoinWaitingListResult.Error("Lottery already drawn")
            }

            val entrySnap = transaction.get(entryRef)
            if (entrySnap.exists()) {
                val status = entrySnap.getString("status")
                return@runTransaction if (status == EntryStatus.WAITING.name) {
                    JoinWaitingListResult.AlreadyJoined
                } else {
                    JoinWaitingListResult.Error("Cannot join with existing $status entry")
                }
            }

            val currentWaitingUserIds = lotterySnap.getStringList("waitingUserIds")
            if (entry.userId in currentWaitingUserIds) {
                return@runTransaction JoinWaitingListResult.AlreadyJoined
            }

            if (lottery.waitlistCapacity != null && currentWaitingUserIds.size >= lottery.waitlistCapacity) {
                return@runTransaction JoinWaitingListResult.WaitlistFull
            }

            val updatedWaitingUserIds = (currentWaitingUserIds + entry.userId).distinct()
            transaction.update(
                lotteryRef,
                mapOf(
                    "waitingUserIds" to updatedWaitingUserIds,
                    "entriesVersion" to (lottery.entriesVersion + 1)
                )
            )
            transaction.set(entryRef, entry.copy(id = entryRef.id, status = EntryStatus.WAITING).toMap())

            JoinWaitingListResult.Success
        }.await()
    }

    override suspend fun leaveWaitingList(lotteryId: String, userId: String) {
        val lotteryDoc = lotteries.document(lotteryId)
        val entryId = LotteryEntry.idFor(lotteryId, userId)
        val entryDoc = entries.document(entryId)

        db.runTransaction { tx ->
            val lotterySnap = tx.get(lotteryDoc)
            if (!lotterySnap.exists()) throw NoSuchElementException("Lottery not found")
            val lottery = lotterySnap.toLottery()
            if (lottery.drawnAt != null) throw IllegalStateException("Lottery already drawn")

            val entrySnap = tx.get(entryDoc)
            if (!entrySnap.exists()) throw NoSuchElementException("Entry not found")
            if (entrySnap.getString("status") != EntryStatus.WAITING.name) {
                throw IllegalStateException("Entry is not WAITING")
            }

            val currentWaitingUserIds = lotterySnap.getStringList("waitingUserIds")
            val updatedWaitingUserIds = currentWaitingUserIds.filter { it != userId }

            tx.delete(entryDoc)
            tx.update(
                lotteryDoc,
                mapOf(
                    "waitingUserIds" to updatedWaitingUserIds,
                    "entriesVersion" to (lottery.entriesVersion + 1)
                )
            )
        }.await()
    }

    override suspend fun updateEntry(entry: LotteryEntry) {
        if (entry.status == EntryStatus.WAITING) {
            throw IllegalArgumentException("Cannot update status to WAITING via updateEntry; use joinWaitingList")
        }
        val id = LotteryEntry.idFor(entry.lotteryId, entry.userId)
        val entryDoc = entries.document(id)

        db.runTransaction { tx ->
            val snap = tx.get(entryDoc)
            if (!snap.exists()) throw NoSuchElementException("Entry not found")
            val currentStatus = snap.getString("status")
            if (currentStatus == EntryStatus.WAITING.name) {
                throw IllegalStateException("Cannot transition entry from WAITING via updateEntry; use leaveWaitingList or draw reconciliation")
            }
            tx.set(entryDoc, entry.copy(id = id).toMap())
        }.await()
    }

    override suspend fun getEntriesForUser(userId: String): List<LotteryEntry> =
        entries.whereEqualTo("userId", userId).get().await().documents.map { it.toLotteryEntry() }

    override suspend fun removeLottery(id: String) {
        val doc = lotteries.document(id)
        if (!doc.get().await().exists()) return
        doc.update("removed", true).await()
    }

    override suspend fun removeEntry(lotteryId: String, userId: String): Boolean {
        val lotteryDoc = lotteries.document(lotteryId)
        val entryDoc = entries.document(LotteryEntry.idFor(lotteryId, userId))

        return db.runTransaction { tx ->
            val entrySnap = tx.get(entryDoc)
            val status = entrySnap.getString("status")
            if (!entrySnap.exists() || status == EntryStatus.REMOVED.name) {
                return@runTransaction false
            }
            val lotterySnap = tx.get(lotteryDoc)
            tx.update(entryDoc, "status", EntryStatus.REMOVED.name)
            if (status == EntryStatus.WAITING.name && lotterySnap.exists()) {
                val lottery = lotterySnap.toLottery()
                tx.update(
                    lotteryDoc,
                    mapOf(
                        "waitingUserIds" to lottery.waitingUserIds.filter { it != userId },
                        "entriesVersion" to (lottery.entriesVersion + 1),
                    )
                )
            }
            true
        }.await()
    }

    override suspend fun declineTransaction(
        lotteryId: String,
        userId: String,
        candidateUserId: String?,
        replacementNotice: Notification?,
        now: Long,
    ): DeclineTransactionResult {
        if (candidateUserId == null) {
            require(replacementNotice == null) {
                "replacementNotice must be null when no replacement candidate is specified"
            }
        } else if (replacementNotice != null) {
            require(replacementNotice.id == NotificationService.replacementNoticeId(lotteryId, candidateUserId)) {
                "replacementNotice id must match replacement_<lotteryId>_<candidateUserId>"
            }
            require(replacementNotice.lotteryId == lotteryId) {
                "replacementNotice lotteryId must match $lotteryId"
            }
            require(replacementNotice.recipientId == candidateUserId) {
                "replacementNotice recipientId must match $candidateUserId"
            }
            require(replacementNotice.type == NotificationType.WON) {
                "replacementNotice type must be WON"
            }
        }

        val lotteryDoc = lotteries.document(lotteryId)
        val decliningEntryDoc = entries.document(LotteryEntry.idFor(lotteryId, userId))
        val candidateDoc = candidateUserId?.let { entries.document(LotteryEntry.idFor(lotteryId, it)) }
        val noticeDoc = replacementNotice?.let { notifications.document(it.id) }

        return db.runTransaction { tx ->
            // All reads first (Firestore requirement)
            val lotterySnap = tx.get(lotteryDoc)
            if (!lotterySnap.exists()) {
                return@runTransaction DeclineTransactionResult.NotDeclined
            }
            val lottery = lotterySnap.toLottery()

            val decliningSnap = tx.get(decliningEntryDoc)
            if (!decliningSnap.exists()) {
                return@runTransaction DeclineTransactionResult.NotDeclined
            }
            val decliningEntry = decliningSnap.toLotteryEntry()
            if (decliningEntry.lotteryId != lotteryId || !decliningEntry.canDecline(lottery, now)) {
                return@runTransaction DeclineTransactionResult.NotDeclined
            }

            if (candidateUserId != null) {
                if (candidateUserId == userId || candidateDoc == null) {
                    return@runTransaction DeclineTransactionResult.CandidateStale
                }
                val candidateSnap = tx.get(candidateDoc)
                if (!candidateSnap.exists()) {
                    return@runTransaction DeclineTransactionResult.CandidateStale
                }
                val candidateEntry = candidateSnap.toLotteryEntry()
                if (candidateEntry.lotteryId != lotteryId || candidateEntry.status != EntryStatus.LOST) {
                    return@runTransaction DeclineTransactionResult.CandidateStale
                }
            }

            val existingNoticeSnap = noticeDoc?.let { tx.get(it) }

            // Writes commit together; only the necessary fields change
            tx.update(decliningEntryDoc, "status", EntryStatus.DECLINED.name)
            if (candidateDoc != null) {
                tx.update(candidateDoc, "status", EntryStatus.WON.name)
            }
            if (replacementNotice != null && noticeDoc != null && existingNoticeSnap != null) {
                tx.set(noticeDoc, replacementNotice.keepingStateOf(existingNoticeSnap).toMap())
            }

            DeclineTransactionResult.Declined(promotedUserId = candidateUserId)
        }.await()
    }

    override suspend fun seedEntry(entry: LotteryEntry) {
        val id = LotteryEntry.idFor(entry.lotteryId, entry.userId)
        val entryRef = entries.document(id)
        val lotteryRef = lotteries.document(entry.lotteryId)

        db.runTransaction { transaction ->
            val lotterySnap = transaction.get(lotteryRef)
            transaction.set(entryRef, entry.copy(id = id).toMap())

            if (lotterySnap.exists()) {
                val currentWaitingUserIds = lotterySnap.getStringList("waitingUserIds")
                val newWaitingUserIds = if (entry.status == EntryStatus.WAITING) {
                    (currentWaitingUserIds + entry.userId).distinct()
                } else {
                    currentWaitingUserIds.filter { it != entry.userId }
                }
                if (newWaitingUserIds != currentWaitingUserIds) {
                    transaction.update(lotteryRef, "waitingUserIds", newWaitingUserIds)
                }
            }
            null
        }.await()
    }

    override suspend fun getEntry(lotteryId: String, userId: String): LotteryEntry? {
        val snapshot = entries.document(LotteryEntry.idFor(lotteryId, userId)).get().await()
        return if (snapshot.exists()) snapshot.toLotteryEntry() else null
    }

    override suspend fun getEntries(lotteryId: String): List<LotteryEntry> =
        entries
            .whereEqualTo("lotteryId", lotteryId)
            .get().await()
            .documents.map { it.toLotteryEntry() }

    override suspend fun stageManifestChunks(lotteryId: String, chunks: List<DrawManifestChunk>) {
        if (chunks.isEmpty()) return
        val manifestCollection = lotteries.document(lotteryId).collection("drawManifest")
        chunks.chunked(400).forEach { batchList ->
            val batch = db.batch()
            for (chunk in batchList) {
                val docId = "${chunk.drawId}_chunk_${chunk.chunkIndex}"
                batch.set(manifestCollection.document(docId), chunk.toMap())
            }
            batch.commit().await()
        }
    }

    override suspend fun loadManifestChunks(lotteryId: String, drawId: String): List<DrawManifestChunk> =
        lotteries
            .document(lotteryId)
            .collection("drawManifest")
            .whereEqualTo("drawId", drawId)
            .get().await()
            .documents.map { it.toDrawManifestChunk() }
            .sortedBy { it.chunkIndex }

    override suspend fun runDrawTransaction(
        lotteryId: String,
        candidateDrawId: String,
        expectedVersion: Long,
        chunkCount: Int,
        participantCount: Int,
        winnerCount: Int,
        drawnAt: Long,
        now: Long,
    ): DrawTransactionResult {
        val lotteryDoc = lotteries.document(lotteryId)
        return db.runTransaction { tx ->
            val snap = tx.get(lotteryDoc)
            if (!snap.exists()) return@runTransaction DrawTransactionResult.Error("Lottery not found")
            val current = snap.toLottery()
            if (current.drawnAt != null) return@runTransaction DrawTransactionResult.AlreadyDrawn(current)
            if (current.entriesVersion != expectedVersion) return@runTransaction DrawTransactionResult.VersionMismatch
            if (now <= current.registrationEnd) return@runTransaction DrawTransactionResult.Error("Registration is still open")

            tx.update(
                lotteryDoc,
                mapOf(
                    "drawnAt" to drawnAt,
                    "committedDrawId" to candidateDrawId,
                    "manifestChunkCount" to chunkCount,
                    "participantCount" to participantCount,
                    "winnerCount" to winnerCount,
                )
            )

            val updated = current.copy(
                drawnAt = drawnAt,
                committedDrawId = candidateDrawId,
                manifestChunkCount = chunkCount,
                participantCount = participantCount,
                winnerCount = winnerCount,
            )
            DrawTransactionResult.Committed(updated)
        }.await()
    }

    override suspend fun reconcileEntryStatuses(lotteryId: String, committedDrawId: String) {
        val lottery = getLottery(lotteryId) ?: throw NoSuchElementException("Lottery not found")
        if (lottery.drawnAt == null) throw IllegalStateException("Lottery has not been drawn")
        if (lottery.committedDrawId != committedDrawId) throw IllegalStateException("Mismatched draw ID")

        if (lottery.participantCount == 0) {
            if (lottery.winnerCount != 0) {
                throw IllegalStateException("Empty draw cannot have non-zero winner count: ${lottery.winnerCount}")
            }
            if (lottery.manifestChunkCount != 0) {
                throw IllegalStateException("Empty draw cannot have manifest chunks: ${lottery.manifestChunkCount}")
            }
            val chunks = loadManifestChunks(lotteryId, committedDrawId)
            if (chunks.isNotEmpty()) {
                throw IllegalStateException("Empty draw cannot have manifest chunks in database")
            }
            return
        }

        if (lottery.manifestChunkCount <= 0) {
            throw IllegalStateException("Non-empty draw must have manifest chunks: ${lottery.manifestChunkCount}")
        }

        val chunks = loadManifestChunks(lotteryId, committedDrawId)
        if (chunks.isEmpty()) {
            throw IllegalStateException("No manifest chunks found for committed draw $committedDrawId")
        }
        if (chunks.size != lottery.manifestChunkCount) {
            throw IllegalStateException("Manifest chunk count mismatch: expected ${lottery.manifestChunkCount}, got ${chunks.size}")
        }

        for (chunk in chunks) {
            if (chunk.drawId != committedDrawId) {
                throw IllegalStateException("Manifest chunk has mismatched draw ID: expected $committedDrawId, got ${chunk.drawId}")
            }
            if (chunk.lotteryId != lotteryId) {
                throw IllegalStateException("Manifest chunk has mismatched lottery ID: expected $lotteryId, got ${chunk.lotteryId}")
            }
        }

        val allWinners = mutableListOf<String>()
        val allLosers = mutableListOf<String>()
        for (chunk in chunks) {
            allWinners.addAll(chunk.winnerUserIds)
            allLosers.addAll(chunk.loserUserIds)
        }
        val winnerSet = allWinners.toSet()
        val loserSet = allLosers.toSet()

        if (winnerSet.size != allWinners.size) {
            throw IllegalStateException("Duplicate winner user IDs in manifest")
        }
        if (loserSet.size != allLosers.size) {
            throw IllegalStateException("Duplicate loser user IDs in manifest")
        }
        if (winnerSet.intersect(loserSet).isNotEmpty()) {
            throw IllegalStateException("Winner and loser sets must be disjoint")
        }
        if (winnerSet.size != lottery.winnerCount) {
            throw IllegalStateException("Manifest winner count mismatch: expected ${lottery.winnerCount}, got ${winnerSet.size}")
        }
        if (winnerSet.size + loserSet.size != lottery.participantCount) {
            throw IllegalStateException("Manifest participant count mismatch: expected ${lottery.participantCount}, got ${winnerSet.size + loserSet.size}")
        }

        val currentEntries = getEntries(lotteryId)
        val updates = mutableListOf<Pair<String, EntryStatus>>()
        for (entry in currentEntries) {
            if (entry.status == EntryStatus.WAITING) {
                if (entry.userId in winnerSet) {
                    updates.add(entry.id to EntryStatus.WON)
                } else if (entry.userId in loserSet) {
                    updates.add(entry.id to EntryStatus.LOST)
                }
            }
        }

        if (updates.isNotEmpty()) {
            updates.chunked(400).forEach { batchList ->
                val batch = db.batch()
                for ((entryId, newStatus) in batchList) {
                    batch.update(entries.document(entryId), "status", newStatus.name)
                }
                batch.commit().await()
            }
        }

        val winnerOrLoserUserIds = winnerSet + loserSet
        val currentWaiting = lottery.waitingUserIds
        val newWaiting = currentWaiting.filter { it !in winnerOrLoserUserIds }
        if (newWaiting != currentWaiting) {
            lotteries.document(lotteryId).update("waitingUserIds", newWaiting).await()
        }
    }

    /** Listens to [lotteryId]'s document with a Firestore snapshot listener; stops when collection ends. */
    override fun observeLottery(lotteryId: String): Flow<Lottery?> = callbackFlow {
        val registration = lotteries.document(lotteryId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                trySend(if (snapshot != null && snapshot.exists()) snapshot.toLottery() else null)
            }
        awaitClose { registration.remove() }
    }

    /** Listens to [lotteryId]'s entries with a Firestore snapshot listener; stops when collection ends. */
    override fun observeEntries(lotteryId: String): Flow<List<LotteryEntry>> = callbackFlow {
        val registration = entries
            .whereEqualTo("lotteryId", lotteryId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                trySend(snapshot?.documents?.map { it.toLotteryEntry() }.orEmpty())
            }
        awaitClose { registration.remove() }
    }
}

/** Turns a lottery into the fields saved in its Firestore document. */
fun Lottery.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "ownerId" to ownerId,
    "ownerIds" to effectiveOwnerIds,
    "campsiteIds" to campsiteIds,
    "pendingCampsiteIds" to pendingCampsiteIds,
    "nightsOffered" to nightsOffered,
    "nightsDescription" to nightsDescription,
    "registrationStart" to registrationStart,
    "registrationEnd" to registrationEnd,
    "bookingStart" to bookingStart,
    "bookingEnd" to bookingEnd,
    "winnersCount" to winnersCount,
    "waitlistCapacity" to waitlistCapacity,
    "drawnAt" to drawnAt,
    "creatorRevoked" to creatorRevoked,
    "removed" to removed,
    "waitingUserIds" to waitingUserIds,
    "entriesVersion" to entriesVersion,
    "committedDrawId" to committedDrawId,
    "manifestChunkCount" to manifestChunkCount,
    "participantCount" to participantCount,
    "winnerCount" to winnerCount,
)

/**
 * The fields an owner can edit directly in a lottery (US 02.04.02, 02.04.06).
 * Leaving out id, ownerId, ownerIds, pendingCampsiteIds, drawnAt, creatorRevoked, removed,
 * waitingUserIds, entriesVersion, and draw metadata preserves their saved values in Firestore
 * unless updated explicitly in a transaction.
 */
fun Lottery.toEditableFields(): Map<String, Any?> = mapOf(
    "campsiteIds" to campsiteIds.filter { it.isNotBlank() }.distinct(),
    "nightsOffered" to nightsOffered,
    "nightsDescription" to nightsDescription,
    "registrationStart" to registrationStart,
    "registrationEnd" to registrationEnd,
    "bookingStart" to bookingStart,
    "bookingEnd" to bookingEnd,
    "winnersCount" to winnersCount,
    "waitlistCapacity" to waitlistCapacity,
)

/**
 * Computes normalized participating [Lottery.ownerIds], including [ownerId] unless [creatorRevoked]
 * is true, while keeping all remaining non-blank co-owner IDs distinct.
 */
internal fun normalizeLotteryOwnerIds(
    ownerId: String,
    candidateOwnerIds: Iterable<String>,
    creatorRevoked: Boolean,
): List<String> = if (creatorRevoked) {
    candidateOwnerIds.filter { it.isNotBlank() && it != ownerId }.distinct()
} else {
    (listOf(ownerId) + candidateOwnerIds).filter { it.isNotBlank() }.distinct()
}

/** Builds a lottery from its Firestore document. Missing fields get the model's defaults. */
fun DocumentSnapshot.toLottery(): Lottery {
    val owner = getString("ownerId") ?: ""
    val creatorRevoked = getBoolean("creatorRevoked") ?: false
    val normalizedOwners = normalizeLotteryOwnerIds(owner, getStringList("ownerIds"), creatorRevoked)
    return Lottery(
        id = id,
        ownerId = owner,
        ownerIds = normalizedOwners,
        campsiteIds = getStringList("campsiteIds"),
        pendingCampsiteIds = getStringList("pendingCampsiteIds").filter { it.isNotBlank() }.distinct(),
        nightsOffered = getStringList("nightsOffered"),
        nightsDescription = getString("nightsDescription"),
        registrationStart = getLong("registrationStart") ?: 0,
        registrationEnd = getLong("registrationEnd") ?: 0,
        bookingStart = getLong("bookingStart") ?: 0,
        bookingEnd = getLong("bookingEnd") ?: 0,
        winnersCount = getInt("winnersCount") ?: 1,
        waitlistCapacity = getInt("waitlistCapacity"),
        drawnAt = getLong("drawnAt"),
        creatorRevoked = creatorRevoked,
        removed = getBoolean("removed") ?: false,
        waitingUserIds = getStringList("waitingUserIds"),
        entriesVersion = getLong("entriesVersion") ?: 0L,
        committedDrawId = getString("committedDrawId"),
        manifestChunkCount = getInt("manifestChunkCount") ?: 0,
        participantCount = getInt("participantCount") ?: 0,
        winnerCount = getInt("winnerCount") ?: 0,
    )
}

/** Turns a manifest chunk into the fields saved in its Firestore document. */
fun DrawManifestChunk.toMap(): Map<String, Any?> = mapOf(
    "drawId" to drawId,
    "lotteryId" to lotteryId,
    "chunkIndex" to chunkIndex,
    "winnerUserIds" to winnerUserIds,
    "loserUserIds" to loserUserIds,
)

/** Builds a manifest chunk from its Firestore document. */
fun DocumentSnapshot.toDrawManifestChunk(): DrawManifestChunk = DrawManifestChunk(
    drawId = getString("drawId") ?: "",
    lotteryId = getString("lotteryId") ?: "",
    chunkIndex = getInt("chunkIndex") ?: 0,
    winnerUserIds = getStringList("winnerUserIds"),
    loserUserIds = getStringList("loserUserIds"),
)

/** Turns an entry into the fields saved in its Firestore document. */
fun LotteryEntry.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "lotteryId" to lotteryId,
    "userId" to userId,
    "groupSize" to groupSize,
    "joinedAt" to joinedAt,
    "status" to status.name,
)

/** Builds an entry from its Firestore document. Missing fields get the model's defaults. */
fun DocumentSnapshot.toLotteryEntry(): LotteryEntry = LotteryEntry(
    id = id,
    lotteryId = getString("lotteryId") ?: "",
    userId = getString("userId") ?: "",
    groupSize = getInt("groupSize") ?: 1,
    joinedAt = getLong("joinedAt") ?: 0,
    status = getString("status")?.let { EntryStatus.valueOf(it) } ?: EntryStatus.WAITING,
)
