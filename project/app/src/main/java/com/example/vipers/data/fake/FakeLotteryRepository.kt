/*
 * FakeLotteryRepository.kt
 * An in-memory LotteryRepository for unit and intent tests (a test double for the Repository pattern).
 * Known issues: none.
 */
package com.example.vipers.data.fake

import com.example.vipers.data.firestore.normalizeLotteryOwnerIds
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
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.DeclineTransactionResult
import com.example.vipers.domain.repository.DrawTransactionResult
import com.example.vipers.domain.repository.JoinWaitingListResult
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.NotificationRepository
import com.example.vipers.domain.repository.RemoveCampsiteFromLotteryResult
import com.example.vipers.domain.repository.UpdateLotteryResult
import com.example.vipers.domain.service.NotificationService
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps lotteries, entries, and manifests in maps instead of Firestore. */
class FakeLotteryRepository(
    initialLotteries: List<Lottery> = emptyList(),
    initialEntries: List<LotteryEntry> = emptyList(),
    var notificationRepository: NotificationRepository? = null,
    var campsiteRepository: CampsiteRepository? = null,
) : LotteryRepository {

    private val mutex = Mutex()
    private val lotteries = initialLotteries.associateBy { it.id }.toMutableMap()
    private val entries = initialEntries.associateBy { it.id }.toMutableMap()
    private val manifestChunks = mutableMapOf<String, MutableList<DrawManifestChunk>>()
    private var nextId = 1

    /** Every entry, sent again after each change so [observeEntries] behaves like a Firestore listener. */
    private val allEntries = MutableStateFlow(entries.values.toList())

    /** Every lottery by ID, sent again after each change so [observeLottery] behaves like Firestore. */
    private val allLotteries = MutableStateFlow<Map<String, Lottery>>(emptyMap())

    init {
        for (entry in initialEntries) {
            if (entry.status == EntryStatus.WAITING) {
                val lottery = lotteries[entry.lotteryId]
                if (lottery != null && entry.userId !in lottery.waitingUserIds) {
                    lotteries[entry.lotteryId] = lottery.copy(
                        waitingUserIds = (lottery.waitingUserIds + entry.userId).distinct()
                    )
                }
            }
        }
        allLotteries.value = lotteries.toMap()
    }

    /** Loads a stored record as-is for tests that exercise legacy or invalid data. */
    suspend fun seedLottery(lottery: Lottery): Unit = mutex.withLock {
        lotteries[lottery.id] = lottery
        publishLotteries()
    }

    override suspend fun addLottery(lottery: Lottery): String = mutex.withLock {
        val id = "lottery-${nextId++}"
        val cleanCampsiteIds = lottery.campsiteIds.filter { it.isNotBlank() }.distinct()
        val cleanPendingIds = lottery.pendingCampsiteIds
            .filter { it.isNotBlank() && it !in cleanCampsiteIds }
            .distinct()
        val normalized = lottery.copy(
            id = id,
            ownerIds = listOf(lottery.ownerId).filter { it.isNotBlank() },
            campsiteIds = cleanCampsiteIds,
            pendingCampsiteIds = cleanPendingIds,
            creatorRevoked = false,
        )
        val campsitesRepoForSelected = campsiteRepository
        if (campsitesRepoForSelected != null) {
            if (cleanCampsiteIds.isEmpty()) {
                throw IllegalStateException("Select a campsite")
            }
            for (cid in cleanCampsiteIds) {
                val site = campsitesRepoForSelected.getCampsite(cid)
                if (site == null || site.removed || site.deleting || site.ownerId != normalized.ownerId) {
                    throw IllegalStateException(
                        "One or more selected campsites are no longer available or you do not own them.",
                    )
                }
            }
        }
        if (cleanPendingIds.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val campsitesRepo = campsiteRepository
                ?: throw IllegalStateException("campsiteRepository must be configured when inviting campsites")
            val notifsRepo = notificationRepository
                ?: throw IllegalStateException("notificationRepository must be configured when inviting campsites")
            val invitedSites = cleanPendingIds.map { cid ->
                val site = campsitesRepo.getCampsite(cid)
                if (site == null || site.removed || site.deleting || site.ownerId == normalized.ownerId) {
                    throw IllegalStateException("One or more invited campsites are no longer available.")
                }
                site
            }
            for (site in invitedSites) {
                notifsRepo.saveNotification(NotificationService.lotteryInviteNotice(normalized, site, now))
            }
        }
        lotteries[id] = normalized
        publishLotteries()
        id
    }

    override suspend fun getLottery(id: String): Lottery? = mutex.withLock {
        lotteries[id]
    }

    override suspend fun getLotteriesForCampsite(campsiteId: String): List<Lottery> = mutex.withLock {
        lotteries.values.filter { campsiteId in it.campsiteIds && !it.removed }
    }

    override suspend fun getLotteriesWithPendingCampsite(campsiteId: String): List<Lottery> = mutex.withLock {
        lotteries.values.filter { campsiteId in it.pendingCampsiteIds && !it.removed }
    }

    override suspend fun getLotteriesByCreator(ownerId: String): List<Lottery> = mutex.withLock {
        if (ownerId.isBlank()) return@withLock emptyList()
        lotteries.values.filter { !it.removed && it.ownerId == ownerId }
    }

    override suspend fun revokeCreatorAccess(lotteryId: String, creatorId: String): Unit = mutex.withLock {
        if (lotteryId.isBlank() || creatorId.isBlank()) return@withLock
        val lottery = lotteries[lotteryId] ?: return@withLock
        if (lottery.removed || !lottery.isCreatedBy(creatorId)) return@withLock
        val remainingOwners = normalizeLotteryOwnerIds(
            ownerId = lottery.ownerId,
            candidateOwnerIds = lottery.effectiveOwnerIds,
            creatorRevoked = true,
        )
        if (!lottery.creatorRevoked || lottery.ownerIds != remainingOwners) {
            lotteries[lotteryId] = lottery.copy(
                creatorRevoked = true,
                ownerIds = remainingOwners,
            )
            publishLotteries()
        }
    }

    override suspend fun updateLottery(
        lottery: Lottery,
        callerId: String,
        now: Long,
        zone: ZoneId,
    ): UpdateLotteryResult = mutex.withLock {
        val stored = lotteries[lottery.id]
            ?: return@withLock UpdateLotteryResult.Error("Lottery not found")

        if (callerId.isBlank() || !stored.hasCreatorAccess(callerId)) {
            return@withLock UpdateLotteryResult.Error("You do not own this lottery")
        }

        val blockedReason = stored.editBlockedReason(now)
        if (blockedReason != null) {
            return@withLock UpdateLotteryResult.ReadOnly(blockedReason)
        }

        val submittedIds = lottery.campsiteIds.filter { it.isNotBlank() }.distinct()
        val requestedPendingIds = lottery.pendingCampsiteIds.filter { it.isNotBlank() }.distinct()
        val currentWaitingCount = stored.waitingUserIds.size

        val finalCampsiteIds: List<String>
        val finalPendingIds: List<String>
        val finalOwnerIds: List<String>
        val newlyInvitedSites: List<Campsite>
        val calendarsByCampsiteId: Map<String, AvailabilityCalendar>?

        val campsites = campsiteRepository
        if (campsites != null) {
            val allReferencedIds = (stored.campsiteIds + submittedIds + requestedPendingIds + stored.pendingCampsiteIds)
                .filter { it.isNotBlank() }
                .distinct()
            val siteById = allReferencedIds.associateWith { cid -> campsites.getCampsite(cid) }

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
                    return@withLock UpdateLotteryResult.Error(
                        "One or more selected campsites are no longer available or you do not own them.",
                    )
                }
            }
            if (creatorSubmittedIds.isEmpty()) {
                return@withLock UpdateLotteryResult.Error("Select a campsite")
            }

            finalCampsiteIds = (creatorSubmittedIds + preservedCoOwnerIds).distinct()
            finalOwnerIds = normalizeLotteryOwnerIds(
                ownerId = stored.ownerId,
                candidateOwnerIds = finalCampsiteIds.mapNotNull { cid ->
                    siteById[cid]?.takeIf { !it.removed && !it.deleting }?.ownerId
                },
                creatorRevoked = stored.creatorRevoked,
            )

            // Preserve already-pending sites not yet accepted, and validate only new invite targets.
            val retainedPending = stored.pendingCampsiteIds.filter { cid ->
                cid !in finalCampsiteIds &&
                    siteById[cid]?.let { !it.removed && !it.deleting && it.ownerId != stored.ownerId } == true
            }
            val addedPending = requestedPendingIds.filter { cid ->
                cid !in finalCampsiteIds && cid !in stored.pendingCampsiteIds
            }
            for (cid in addedPending) {
                val site = siteById[cid]
                if (site == null || site.removed || site.deleting || site.ownerId == stored.ownerId) {
                    return@withLock UpdateLotteryResult.Error(
                        "One or more invited campsites are no longer available.",
                    )
                }
            }
            finalPendingIds = (retainedPending + addedPending).distinct()
            newlyInvitedSites = addedPending.mapNotNull { siteById[it] }

            val storedIds = stored.campsiteIds.filter { it.isNotBlank() }.toSet()
            val storedNights = stored.nightsOffered.toSet()
            val hasAddedNight = lottery.nightsOffered.any { it !in storedNights }
            val idsNeedingCalendars = finalCampsiteIds.filter { cid ->
                cid !in storedIds || hasAddedNight
            }
            calendarsByCampsiteId = if (idsNeedingCalendars.isNotEmpty()) {
                idsNeedingCalendars.associateWith { cid -> campsites.getAvailability(cid) }
            } else {
                null
            }
        } else {
            finalCampsiteIds = submittedIds
            finalPendingIds = (stored.pendingCampsiteIds + requestedPendingIds)
                .filter { it.isNotBlank() && it !in finalCampsiteIds }
                .distinct()
            finalOwnerIds = stored.effectiveOwnerIds
            newlyInvitedSites = emptyList()
            calendarsByCampsiteId = null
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
            return@withLock UpdateLotteryResult.Error(validationErrors.first())
        }

        if (newlyInvitedSites.isNotEmpty()) {
            val notifsRepo = notificationRepository
                ?: return@withLock UpdateLotteryResult.Error("Unable to send campsite invites.")
            for (site in newlyInvitedSites) {
                notifsRepo.saveNotification(NotificationService.lotteryInviteNotice(normalizedLottery, site, now))
            }
        }

        val updated = stored.copy(
            ownerIds = finalOwnerIds,
            campsiteIds = normalizedLottery.campsiteIds,
            pendingCampsiteIds = normalizedLottery.pendingCampsiteIds,
            nightsOffered = normalizedLottery.nightsOffered,
            nightsDescription = normalizedLottery.nightsDescription,
            registrationStart = normalizedLottery.registrationStart,
            registrationEnd = normalizedLottery.registrationEnd,
            bookingStart = normalizedLottery.bookingStart,
            bookingEnd = normalizedLottery.bookingEnd,
            winnersCount = normalizedLottery.winnersCount,
            waitlistCapacity = normalizedLottery.waitlistCapacity,
        )
        lotteries[lottery.id] = updated
        publishLotteries()
        UpdateLotteryResult.Success
    }

    override suspend fun getLotteriesToDraw(now: Long): List<Lottery> = mutex.withLock {
        lotteries.values.filter { it.isDueForDraw(now) }
    }

    override suspend fun closeRegistration(lotteryId: String, now: Long, callerId: String?): Boolean = mutex.withLock {
        val lottery = lotteries[lotteryId] ?: return@withLock false
        if (callerId != null && !lottery.hasCreatorAccess(callerId)) return@withLock false
        if (!lottery.canOwnerDraw(now)) return@withLock false
        val newRegEnd = if (now < lottery.registrationEnd) now else lottery.registrationEnd
        val newBookingStart =
            if (now < lottery.bookingStart && now < lottery.bookingEnd) now else lottery.bookingStart
        if (newRegEnd != lottery.registrationEnd || newBookingStart != lottery.bookingStart) {
            lotteries[lotteryId] = lottery.copy(
                registrationEnd = newRegEnd,
                bookingStart = newBookingStart,
            )
            publishLotteries()
        }
        true
    }

    override suspend fun acceptInvite(
        lotteryId: String,
        campsiteId: String,
        callerId: String,
        now: Long,
    ): AcceptInviteResult = mutex.withLock {
        if (callerId.isBlank()) {
            return@withLock AcceptInviteResult.Error("User ID is required.")
        }
        val lottery = lotteries[lotteryId]?.takeIf { !it.removed }
            ?: return@withLock AcceptInviteResult.Error("Lottery not found.")
        val notifsRepo = notificationRepository
            ?: return@withLock AcceptInviteResult.Error("Unable to verify invitation.")
        val campsitesRepo = campsiteRepository
            ?: return@withLock AcceptInviteResult.Error("Unable to verify campsite.")

        val inviteId = NotificationService.lotteryInviteNoticeId(lotteryId, campsiteId)
        val invite = notifsRepo.getAllNotifications().firstOrNull { it.id == inviteId }
        if (
            invite == null ||
            invite.type != NotificationType.LOTTERY_INVITE ||
            invite.lotteryId != lotteryId ||
            invite.campsiteId != campsiteId
        ) {
            return@withLock AcceptInviteResult.Error("Invitation not found.")
        }
        if (invite.recipientId != callerId) {
            return@withLock AcceptInviteResult.Error("Only the invited campsite owner can accept this invitation.")
        }

        val campsite = campsitesRepo.getCampsite(campsiteId)
        if (campsite == null || campsite.removed || campsite.deleting || campsite.ownerId != callerId) {
            return@withLock AcceptInviteResult.Error("This campsite is no longer available or you do not own it.")
        }

        if (campsiteId in lottery.campsiteIds) {
            val cleanedPending = lottery.pendingCampsiteIds.filter { it != campsiteId }
            val updatedOwners = normalizeLotteryOwnerIds(
                ownerId = lottery.ownerId,
                candidateOwnerIds = lottery.effectiveOwnerIds + callerId,
                creatorRevoked = lottery.creatorRevoked,
            )
            if (cleanedPending != lottery.pendingCampsiteIds || updatedOwners != lottery.ownerIds) {
                lotteries[lotteryId] = lottery.copy(
                    pendingCampsiteIds = cleanedPending,
                    ownerIds = updatedOwners,
                )
                publishLotteries()
            }
            if (!invite.read) notifsRepo.markRead(invite.id)
            return@withLock AcceptInviteResult.AlreadyAccepted
        }

        if (lottery.creatorRevoked || campsiteId !in lottery.pendingCampsiteIds) {
            return@withLock AcceptInviteResult.Error("This invitation is no longer pending.")
        }

        val blockedReason = lottery.editBlockedReason(now)
        if (blockedReason != null) {
            return@withLock AcceptInviteResult.Error(blockedReason)
        }

        val existingEntry = entries[LotteryEntry.idFor(lotteryId, callerId)]
        if (existingEntry?.status == EntryStatus.WAITING || callerId in lottery.waitingUserIds) {
            return@withLock AcceptInviteResult.Error(
                "Please leave the waiting list before accepting this lottery invite.",
            )
        }

        val calendar = campsitesRepo.getAvailability(campsiteId)
        val hasUnavailableNights = lottery.nightsOffered.distinct().any { night -> !calendar.isFree(night) }
        if (hasUnavailableNights) {
            return@withLock AcceptInviteResult.Error(
                "One or more offered nights are no longer open and available at ${campsite.name}.",
            )
        }

        lotteries[lotteryId] = lottery.copy(
            campsiteIds = (lottery.campsiteIds + campsiteId).distinct(),
            pendingCampsiteIds = lottery.pendingCampsiteIds.filter { it != campsiteId },
            ownerIds = normalizeLotteryOwnerIds(
                ownerId = lottery.ownerId,
                candidateOwnerIds = lottery.effectiveOwnerIds + callerId,
                creatorRevoked = lottery.creatorRevoked,
            ),
        )
        publishLotteries()
        if (!invite.read) notifsRepo.markRead(invite.id)
        AcceptInviteResult.Accepted
    }

    override suspend fun removeCampsiteFromLottery(
        lotteryId: String,
        campsiteId: String,
        callerId: String,
        now: Long,
        enforceEditable: Boolean,
    ): RemoveCampsiteFromLotteryResult = mutex.withLock {
        val lottery = lotteries[lotteryId]?.takeIf { !it.removed }
            ?: return@withLock RemoveCampsiteFromLotteryResult.Error("Lottery not found.")

        if (enforceEditable) {
            if (callerId.isBlank() || !lottery.isOwnedBy(callerId)) {
                return@withLock RemoveCampsiteFromLotteryResult.Error(
                    "You do not have permission to modify this lottery.",
                )
            }
            val blockedReason = lottery.editBlockedReason(now)
            if (blockedReason != null) {
                return@withLock RemoveCampsiteFromLotteryResult.Error(blockedReason)
            }
        }

        if (campsiteId !in lottery.campsiteIds) {
            return@withLock if (!enforceEditable) {
                if (campsiteId in lottery.pendingCampsiteIds) {
                    lotteries[lotteryId] = lottery.copy(
                        pendingCampsiteIds = lottery.pendingCampsiteIds.filter { it != campsiteId },
                    )
                    publishLotteries()
                }
                RemoveCampsiteFromLotteryResult.Removed
            } else {
                RemoveCampsiteFromLotteryResult.Error("This campsite is not in this lottery.")
            }
        }

        val campsitesRepo = campsiteRepository
        val siteById = if (campsitesRepo != null) {
            lottery.campsiteIds.distinct().associateWith { cid -> campsitesRepo.getCampsite(cid) }
        } else {
            emptyMap()
        }

        val targetSite = siteById[campsiteId]
        if (targetSite != null && targetSite.ownerId != callerId) {
            return@withLock RemoveCampsiteFromLotteryResult.Error(
                "You can only remove your own campsites from this lottery.",
            )
        }
        if (targetSite == null && enforceEditable && !lottery.hasCreatorAccess(callerId)) {
            return@withLock RemoveCampsiteFromLotteryResult.Error(
                "You can only remove your own campsites from this lottery.",
            )
        }

        val remainingCampsiteIds = lottery.campsiteIds.filter { it != campsiteId }
        if (enforceEditable) {
            if (remainingCampsiteIds.isEmpty()) {
                return@withLock RemoveCampsiteFromLotteryResult.Error("A lottery must cover at least one campsite.")
            }
            if (lottery.hasCreatorAccess(callerId)) {
                val hasCreatorSiteLeft = if (campsitesRepo != null) {
                    remainingCampsiteIds.any { cid ->
                        val site = siteById[cid]
                        site != null && !site.removed && !site.deleting && site.ownerId == lottery.ownerId
                    }
                } else {
                    false
                }
                if (!hasCreatorSiteLeft) {
                    return@withLock RemoveCampsiteFromLotteryResult.Error(
                        "You cannot remove your last campsite from a lottery you created.",
                    )
                }
            }
        }

        val updatedOwnerIds = if (campsitesRepo != null) {
            normalizeLotteryOwnerIds(
                ownerId = lottery.ownerId,
                candidateOwnerIds = remainingCampsiteIds.mapNotNull { cid ->
                    siteById[cid]?.takeIf { !it.removed }?.ownerId
                },
                creatorRevoked = lottery.creatorRevoked,
            )
        } else {
            normalizeLotteryOwnerIds(
                ownerId = lottery.ownerId,
                candidateOwnerIds = lottery.effectiveOwnerIds.filter { it == lottery.ownerId || it != callerId },
                creatorRevoked = lottery.creatorRevoked,
            )
        }

        lotteries[lotteryId] = lottery.copy(
            campsiteIds = remainingCampsiteIds,
            pendingCampsiteIds = lottery.pendingCampsiteIds.filter { it != campsiteId },
            ownerIds = updatedOwnerIds,
        )
        publishLotteries()
        RemoveCampsiteFromLotteryResult.Removed
    }

    override suspend fun joinWaitingList(entry: LotteryEntry, now: Long): JoinWaitingListResult = mutex.withLock {
        val lottery = lotteries[entry.lotteryId]
            ?: return@withLock JoinWaitingListResult.Error("No lottery with ID ${entry.lotteryId}")

        if (lottery.isOwnedBy(entry.userId)) {
            return@withLock JoinWaitingListResult.Error("Owners cannot join their own lottery")
        }

        if (lottery.removed || !lottery.canEntrantJoin(now)) {
            return@withLock JoinWaitingListResult.Error("Registration is closed")
        }

        if (lottery.drawnAt != null) {
            return@withLock JoinWaitingListResult.Error("Lottery already drawn")
        }

        val id = LotteryEntry.idFor(entry.lotteryId, entry.userId)
        val existing = entries[id]
        if (existing != null) {
            return@withLock if (existing.status == EntryStatus.WAITING) {
                JoinWaitingListResult.AlreadyJoined
            } else {
                JoinWaitingListResult.Error("Cannot join with existing ${existing.status} entry")
            }
        }

        if (entry.userId in lottery.waitingUserIds) {
            return@withLock JoinWaitingListResult.AlreadyJoined
        }

        if (lottery.waitlistCapacity != null && lottery.waitingUserIds.size >= lottery.waitlistCapacity) {
            return@withLock JoinWaitingListResult.WaitlistFull
        }

        val saved = entry.copy(id = id, status = EntryStatus.WAITING)
        entries[id] = saved
        lotteries[entry.lotteryId] = lottery.copy(
            entriesVersion = lottery.entriesVersion + 1,
            waitingUserIds = (lottery.waitingUserIds + entry.userId).distinct()
        )
        publishLotteries()
        publish()
        JoinWaitingListResult.Success
    }

    override suspend fun leaveWaitingList(lotteryId: String, userId: String): Unit = mutex.withLock {
        val lottery = lotteries[lotteryId] ?: throw NoSuchElementException("Lottery not found")
        if (lottery.drawnAt != null) throw IllegalStateException("Lottery already drawn")

        val id = LotteryEntry.idFor(lotteryId, userId)
        val entry = entries[id] ?: throw NoSuchElementException("Entry not found")
        if (entry.status != EntryStatus.WAITING) throw IllegalStateException("Entry is not WAITING")

        entries.remove(id)
        lotteries[lotteryId] = lottery.copy(
            entriesVersion = lottery.entriesVersion + 1,
            waitingUserIds = lottery.waitingUserIds.filter { it != userId }
        )
        publishLotteries()
        publish()
    }

    override suspend fun updateEntry(entry: LotteryEntry): Unit = mutex.withLock {
        if (entry.status == EntryStatus.WAITING) {
            throw IllegalArgumentException("Cannot update status to WAITING via updateEntry; use joinWaitingList")
        }
        val id = LotteryEntry.idFor(entry.lotteryId, entry.userId)
        val existing = entries[id] ?: throw NoSuchElementException("Entry not found")
        if (existing.status == EntryStatus.WAITING) {
            throw IllegalStateException("Cannot transition entry from WAITING via updateEntry; use leaveWaitingList or draw reconciliation")
        }
        entries[id] = entry.copy(id = id)
        publish()
    }

    override suspend fun getEntriesForUser(userId: String): List<LotteryEntry> = mutex.withLock {
        entries.values.filter { it.userId == userId }
    }

    override suspend fun removeLottery(id: String): Unit = mutex.withLock {
        val lottery = lotteries[id] ?: return@withLock
        lotteries[id] = lottery.copy(removed = true)
        publishLotteries()
    }

    override suspend fun removeEntry(lotteryId: String, userId: String): Boolean = mutex.withLock {
        val id = LotteryEntry.idFor(lotteryId, userId)
        val entry = entries[id]
        if (entry == null || entry.status == EntryStatus.REMOVED) return@withLock false
        entries[id] = entry.copy(status = EntryStatus.REMOVED)
        val lottery = lotteries[lotteryId]
        if (entry.status == EntryStatus.WAITING && lottery != null) {
            lotteries[lotteryId] = lottery.copy(
                entriesVersion = lottery.entriesVersion + 1,
                waitingUserIds = lottery.waitingUserIds.filter { it != userId },
            )
            publishLotteries()
        }
        publish()
        true
    }

    override suspend fun declineTransaction(
        lotteryId: String,
        userId: String,
        candidateUserId: String?,
        replacementNotice: Notification?,
        now: Long,
    ): DeclineTransactionResult = mutex.withLock {
        if (candidateUserId == null) {
            require(replacementNotice == null) {
                "replacementNotice must be null when no replacement candidate is specified"
            }
        } else if (replacementNotice != null) {
            require(notificationRepository != null) {
                "notificationRepository must be configured when replacementNotice is non-null"
            }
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

        val lottery = lotteries[lotteryId] ?: return@withLock DeclineTransactionResult.NotDeclined
        val id = LotteryEntry.idFor(lotteryId, userId)
        val entry = entries[id] ?: return@withLock DeclineTransactionResult.NotDeclined
        if (entry.lotteryId != lotteryId || !entry.canDecline(lottery, now)) {
            return@withLock DeclineTransactionResult.NotDeclined
        }

        if (candidateUserId != null) {
            if (candidateUserId == userId) return@withLock DeclineTransactionResult.CandidateStale
            val candidate = entries[LotteryEntry.idFor(lotteryId, candidateUserId)]
            if (candidate == null || candidate.lotteryId != lotteryId || candidate.status != EntryStatus.LOST) {
                return@withLock DeclineTransactionResult.CandidateStale
            }
            // Persist notice before mutating entries so a notification write failure leaves WON/LOST intact.
            if (replacementNotice != null) {
                notificationRepository!!.addAll(listOf(replacementNotice))
            }
            entries[id] = entry.copy(status = EntryStatus.DECLINED)
            entries[candidate.id] = candidate.copy(status = EntryStatus.WON)
            publish()
            return@withLock DeclineTransactionResult.Declined(promotedUserId = candidate.userId)
        }

        entries[id] = entry.copy(status = EntryStatus.DECLINED)
        publish()
        DeclineTransactionResult.Declined(promotedUserId = null)
    }

    override suspend fun seedEntry(entry: LotteryEntry): Unit = mutex.withLock {
        val id = LotteryEntry.idFor(entry.lotteryId, entry.userId)
        entries[id] = entry.copy(id = id)
        val lottery = lotteries[entry.lotteryId]
        if (lottery != null) {
            val updatedWaitingIds = if (entry.status == EntryStatus.WAITING) {
                (lottery.waitingUserIds + entry.userId).distinct()
            } else {
                lottery.waitingUserIds.filter { it != entry.userId }
            }
            lotteries[entry.lotteryId] = lottery.copy(waitingUserIds = updatedWaitingIds)
            publishLotteries()
        }
        publish()
    }

    override suspend fun getEntry(lotteryId: String, userId: String): LotteryEntry? = mutex.withLock {
        entries[LotteryEntry.idFor(lotteryId, userId)]
    }

    override suspend fun getEntries(lotteryId: String): List<LotteryEntry> = mutex.withLock {
        entries.values.filter { it.lotteryId == lotteryId }
    }

    override suspend fun stageManifestChunks(lotteryId: String, chunks: List<DrawManifestChunk>): Unit = mutex.withLock {
        if (chunks.isEmpty()) return@withLock
        val key = "${lotteryId}_${chunks[0].drawId}"
        val list = manifestChunks.getOrPut(key) { mutableListOf() }
        list.addAll(chunks)
    }

    override suspend fun loadManifestChunks(lotteryId: String, drawId: String): List<DrawManifestChunk> = mutex.withLock {
        manifestChunks["${lotteryId}_$drawId"]?.toList() ?: emptyList()
    }

    override suspend fun runDrawTransaction(
        lotteryId: String,
        candidateDrawId: String,
        expectedVersion: Long,
        chunkCount: Int,
        participantCount: Int,
        winnerCount: Int,
        drawnAt: Long,
        now: Long,
    ): DrawTransactionResult = mutex.withLock {
        val lottery = lotteries[lotteryId] ?: return@withLock DrawTransactionResult.Error("Lottery not found")
        if (lottery.drawnAt != null) return@withLock DrawTransactionResult.AlreadyDrawn(lottery)
        if (lottery.entriesVersion != expectedVersion) return@withLock DrawTransactionResult.VersionMismatch
        if (now <= lottery.registrationEnd) return@withLock DrawTransactionResult.Error("Registration is still open")

        val updated = lottery.copy(
            drawnAt = drawnAt,
            committedDrawId = candidateDrawId,
            manifestChunkCount = chunkCount,
            participantCount = participantCount,
            winnerCount = winnerCount,
        )
        lotteries[lotteryId] = updated
        publishLotteries()
        DrawTransactionResult.Committed(updated)
    }

    override suspend fun reconcileEntryStatuses(lotteryId: String, committedDrawId: String): Unit = mutex.withLock {
        val lottery = lotteries[lotteryId] ?: throw NoSuchElementException("Lottery not found")
        if (lottery.drawnAt == null) throw IllegalStateException("Lottery has not been drawn")
        if (lottery.committedDrawId != committedDrawId) throw IllegalStateException("Mismatched draw ID")

        val chunks = manifestChunks["${lotteryId}_$committedDrawId"] ?: emptyList()

        if (lottery.participantCount == 0) {
            if (lottery.winnerCount != 0) {
                throw IllegalStateException("Empty draw cannot have non-zero winner count: ${lottery.winnerCount}")
            }
            if (lottery.manifestChunkCount != 0) {
                throw IllegalStateException("Empty draw cannot have manifest chunks: ${lottery.manifestChunkCount}")
            }
            if (chunks.isNotEmpty()) {
                throw IllegalStateException("Empty draw cannot have manifest chunks in database")
            }
            return@withLock
        }

        if (lottery.manifestChunkCount <= 0) {
            throw IllegalStateException("Non-empty draw must have manifest chunks: ${lottery.manifestChunkCount}")
        }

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

        val currentEntries = entries.values.filter { it.lotteryId == lotteryId }
        for (entry in currentEntries) {
            if (entry.status == EntryStatus.WAITING) {
                if (entry.userId in winnerSet) {
                    entries[entry.id] = entry.copy(status = EntryStatus.WON)
                } else if (entry.userId in loserSet) {
                    entries[entry.id] = entry.copy(status = EntryStatus.LOST)
                }
            }
        }
        val updatedWaitingUserIds = lottery.waitingUserIds.filter { it !in winnerSet && it !in loserSet }
        lotteries[lotteryId] = lottery.copy(waitingUserIds = updatedWaitingUserIds)
        publishLotteries()
        publish()
    }

    override fun observeLottery(lotteryId: String): Flow<Lottery?> =
        allLotteries.map { it[lotteryId] }.distinctUntilChanged()

    override fun observeEntries(lotteryId: String): Flow<List<LotteryEntry>> =
        allEntries.map { all -> all.filter { it.lotteryId == lotteryId } }

    /** Sends the current lotteries to [observeLottery] listeners; call after every change to [lotteries]. */
    private fun publishLotteries() {
        allLotteries.value = lotteries.toMap()
    }

    /** Sends the current entries to [observeEntries] listeners; call after every change to [entries]. */
    private fun publish() {
        allEntries.value = entries.values.toList()
    }
}
