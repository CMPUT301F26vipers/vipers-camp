/*
 * DeletionService.kt
 * Deletes a user's profile and cleans up everything that points to it (US 01.08.01): their
 * waiting-list entries are marked Removed, their active reservations are cancelled (giving the
 * nights back; past stays are kept), and the campsites they own are removed, with their photos,
 * the reservations at them and the owner's lotteries for them; on drawn shared lotteries that
 * survive, the user's creator access is revoked.
 * Known issues: these are separate writes, not one transaction, so each part is marked done
 * last (the campsite after its lotteries, the profile after everything): if a step fails the
 * user still has a profile and can try again, and the steps already done are skipped. Removing
 * a winner's entry doesn't draw a replacement winner (T-12 runs when a winner declines). The
 * profile ID is the device ID, so a new profile made on the same phone keeps its old Removed
 * entries and can't join those lotteries again.
 */
package com.example.vipers.domain.service

import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.ImageAsset
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.ImageRepository
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.ProfileRepository
import com.example.vipers.domain.repository.RemoveCampsiteFromLotteryResult
import com.example.vipers.domain.repository.ReservationRepository
import java.time.LocalDate

/**
 * Deletes profiles and removes campsites, along with the data that points to them.
 * [notificationService] decides who gets told that their reservation was cancelled.
 */
class DeletionService(
    private val profileRepository: ProfileRepository,
    private val campsiteRepository: CampsiteRepository,
    private val lotteryRepository: LotteryRepository,
    private val reservationRepository: ReservationRepository,
    private val imageRepository: ImageRepository,
    private val notificationService: NotificationService,
) {

    /**
     * Deletes the profile of [userId] and its photo (US 01.08.01). First takes them off every
     * lottery they're still in, cancels their active reservations (not past stays, as of
     * [today]) without a notice, removes the campsites they own, and revokes their creator
     * access on any surviving drawn shared lottery they made. Does nothing if they have no
     * profile.
     *
     * @throws Exception from the repositories if a step fails; the profile is then kept.
     */
    suspend fun deleteProfile(
        userId: String,
        now: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now(),
    ) {
        deleteProfile(userId, now, today, sendCancellationNotices = true)
    }

    /**
     * Removes a policy-violating owner [userId] (US 03.07.01): notifies affected active reservation
     * holders and waiting-list/lottery entrants at their owned campsites with
     * [com.example.vipers.domain.model.NotificationType.CAMPSITE_REMOVED] (and optional [reason]),
     * cancels active reservations (keeping past stays as of [today]), removes affected lotteries
     * and entries, revokes creator/owner access on surviving drawn lotteries, removes all owned
     * campsites, and deletes the owner's profile and photo.
     * Preserves existing message logs and unaffected lotteries.
     *
     * Notifications are sent before modifying records using deterministic IDs so a failed removal
     * can be retried safely without losing or duplicating notifications.
     */
    suspend fun removeOwner(
        userId: String,
        reason: String? = null,
        now: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now(),
    ) {
        profileRepository.getProfile(userId) ?: return

        val ownedCampsites = campsiteRepository.getCampsitesByOwner(userId)
        val ownerReservations = reservationRepository.getReservationsForOwner(userId)

        for (campsite in ownedCampsites) {
            val reservationHolders = ownerReservations
                .filter { it.campsiteId == campsite.id && it.isActive(today) && it.userId != userId }
                .map { it.userId }

            val lotteryEntrants = lotteryRepository.getLotteriesForCampsite(campsite.id)
                .flatMap { lottery ->
                    lotteryRepository.getEntries(lottery.id)
                        .filter { it.status in STILL_IN_LOTTERY && it.userId != userId }
                        .map { it.userId }
                }

            val affectedUserIds = (reservationHolders + lotteryEntrants).distinct()
            notificationService.sendCampsiteRemovedNotices(
                campsite = campsite,
                recipientIds = affectedUserIds,
                reason = reason,
                now = now,
            )
        }

        deleteProfile(userId, now, today, sendCancellationNotices = false)
    }

    private suspend fun deleteProfile(
        userId: String,
        now: Long,
        today: LocalDate,
        sendCancellationNotices: Boolean,
    ) {
        val profile = profileRepository.getProfile(userId) ?: return

        for (entry in lotteryRepository.getEntriesForUser(userId)) {
            if (entry.status in STILL_IN_LOTTERY) {
                lotteryRepository.removeEntry(entry.lotteryId, userId)
            }
        }
        for (reservation in reservationRepository.getReservationsForUser(userId)) {
            if (reservation.isActive(today)) {
                // they're deleting their profile, so there's no one to tell
                reservationRepository.changeStatus(
                    reservation.id, ReservationStatus.CANCELLED, now = now, sendNotice = false,
                )
            }
        }
        for (campsite in campsiteRepository.getCampsitesByOwner(userId)) {
            removeCampsite(campsite, now, today, sendCancellationNotices)
        }
        // every deletion path (self-delete, admin Remove Profile, Remove Owner and its retries)
        // revokes the creator, since the profile ID is the device ID
        revokeSurvivingCreatorLotteries(userId)

        profileRepository.deleteProfile(userId, profile.imageId)
    }

    private suspend fun revokeSurvivingCreatorLotteries(userId: String) {
        for (lottery in lotteryRepository.getLotteriesByCreator(userId)) {
            if (lottery.drawnAt == null) {
                val hasActiveCreatorSite = lottery.campsiteIds.any { cid ->
                    val site = campsiteRepository.getCampsite(cid)
                    site != null && !site.removed && !site.deleting && site.ownerId == userId
                }
                if (!hasActiveCreatorSite) {
                    removeLottery(lottery)
                }
            } else {
                lotteryRepository.revokeCreatorAccess(lottery.id, userId)
            }
        }
        val stillAuthorized = lotteryRepository.getLotteriesByCreator(userId)
            .any { it.hasCreatorAccess(userId) || it.isOwnedBy(userId) }
        if (stillAuthorized) {
            throw IllegalStateException("Unable to revoke creator access on surviving lottery.")
        }
    }

    /**
     * Removes [campsite] (US 01.08.01, 03.01.01): cancels the active reservations at it (past
     * stays, as of [today], are kept), with a notice to entrants who get notifications, removes
     * its owner's lotteries once all of their campsites are gone (taking everyone off them),
     * deletes its photo, and marks it removed.
     * Lotteries made by another owner have it detached and are kept if another active campsite remains.
     */
    suspend fun removeCampsite(
        campsite: Campsite,
        now: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now(),
    ) {
        removeCampsite(campsite, now, today, sendCancellationNotices = true)
    }

    private suspend fun removeCampsite(
        campsite: Campsite,
        now: Long,
        today: LocalDate,
        sendCancellationNotices: Boolean,
    ) {
        // Persist and await deletion-in-progress before cleanup so concurrent lottery writes
        // cannot newly attach or invite this campsite while retries still find it.
        campsiteRepository.markCampsiteDeleting(campsite.id)

        val active = reservationRepository.getReservationsForOwner(campsite.ownerId).filter {
            it.campsiteId == campsite.id && it.isActive(today)
        }
        val wantsNotices = if (sendCancellationNotices) {
            notificationService.optedIn(active.map { it.userId }).toSet()
        } else {
            emptySet()
        }
        for (reservation in active) {
            reservationRepository.changeStatus(
                reservation.id,
                ReservationStatus.CANCELLED,
                now = now,
                sendNotice = reservation.userId in wantsNotices,
            )
        }

        val acceptedLotteries = lotteryRepository.getLotteriesForCampsiteDeletion(campsite.id)
        val handledIds = mutableSetOf<String>()
        for (lottery in acceptedLotteries) {
            handledIds.add(lottery.id)
            if (shouldRetireLottery(lottery, campsite)) {
                removeLottery(lottery)
            } else {
                detachCampsiteFromLottery(lottery.id, campsite, now)
            }
        }
        for (lottery in lotteryRepository.getLotteriesWithPendingCampsite(campsite.id)) {
            if (lottery.id !in handledIds) {
                detachCampsiteFromLottery(lottery.id, campsite, now)
            }
        }
        if (
            lotteryRepository.getLotteriesForCampsiteDeletion(campsite.id).isNotEmpty() ||
            lotteryRepository.getLotteriesWithPendingCampsite(campsite.id).isNotEmpty()
        ) {
            throw IllegalStateException("Unable to remove campsite from shared lottery.")
        }
        campsite.imageId?.let { imageRepository.deleteImage(it) }
        // last, so a retry still finds this campsite and finishes the steps above
        campsiteRepository.removeCampsite(campsite.id)
    }

    private suspend fun detachCampsiteFromLottery(
        lotteryId: String,
        campsite: Campsite,
        now: Long,
    ) {
        val cleanup = lotteryRepository.removeCampsiteFromLottery(
            lotteryId = lotteryId,
            campsiteId = campsite.id,
            callerId = campsite.ownerId,
            now = now,
            enforceEditable = false,
        )
        if (cleanup is RemoveCampsiteFromLotteryResult.Error) {
            throw IllegalStateException("Unable to remove campsite from shared lottery.")
        }
    }

    /**
     * Removes [image] (US 03.03.01): for campsite and profile images, atomically clears the
     * owner's `imageId` if it still matches [image.id] and deletes [image.id] (including outdated
     * or orphaned images).
     */
    suspend fun removeImage(image: ImageAsset) {
        if (image.id.isBlank()) return
        when (image.ownerType) {
            ImageAsset.OWNER_CAMPSITE -> campsiteRepository.clearImageIfMatches(image.ownerId, image.id)
            ImageAsset.OWNER_PROFILE -> profileRepository.clearImageIfMatches(image.ownerId, image.id)
            else -> imageRepository.deleteImage(image.id)
        }
    }

    // Retire a lottery when no other active campsite remains, or when an undrawn lottery loses
    // its creator's last active campsite (drawn lotteries with remaining sites stay usable for winners).
    private suspend fun shouldRetireLottery(lottery: Lottery, removing: Campsite): Boolean {
        val remainingActive = lottery.campsiteIds
            .filter { it != removing.id }
            .mapNotNull { id -> campsiteRepository.getCampsite(id)?.takeIf { !it.removed && !it.deleting } }
        if (remainingActive.isEmpty()) return true
        return lottery.drawnAt == null &&
            lottery.isCreatedBy(removing.ownerId) &&
            remainingActive.none { it.ownerId == lottery.ownerId }
    }

    // Takes everyone off [lottery], then marks it removed so it's never drawn or shown as open.
    private suspend fun removeLottery(lottery: Lottery) {
        for (entry in lotteryRepository.getEntries(lottery.id)) {
            if (entry.status in STILL_IN_LOTTERY) {
                lotteryRepository.removeEntry(lottery.id, entry.userId)
            }
        }
        lotteryRepository.removeLottery(lottery.id)
    }

    companion object {
        // Entries that still count in a lottery; the others are already finished
        // (RESERVED keeps its reservation, which is cancelled on its own).
        private val STILL_IN_LOTTERY = setOf(EntryStatus.WAITING, EntryStatus.WON, EntryStatus.LOST)
    }
}
