/*
 * DeletionServiceTest.kt
 * Unit tests for deleting a profile (US 01.08.01): the profile and photo are deleted, the user's
 * entries are marked Removed, their reservations are cancelled with the nights given back, their
 * campsites are removed with their photos, the reservations there and the owner's lotteries for
 * them, owners see "Deleted user", and a failed step keeps the profile so trying again finishes
 * the job. Uses the fake repositories.
 * Known issues: none.
 */
package com.example.vipers.domain.service

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakePhotoReader
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.AvailabilityCalendar
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.ImageAsset
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.domain.model.NotificationType
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.AcceptInviteResult
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.ImageRepository
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.ProfileRepository
import com.example.vipers.domain.repository.RemoveCampsiteFromLotteryResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

class DeletionServiceTest {

    private val now = 1_809_000_000_000 // April 2027
    private val today = LocalDate.of(2027, 4, 29)

    private val images = FakeImageRepository()
    private val profiles = FakeProfileRepository(
        listOf(
            UserProfile(id = "sam", name = "Sam Patel", imageId = "sam-photo"),
            UserProfile(id = "alex", name = "Alex Kim"),
            UserProfile(id = "kim", name = "Kim Lee"),
            UserProfile(id = "lee", name = "Lee Wong", notificationsEnabled = false),
        ),
        images,
    )
    private val campsites = FakeCampsiteRepository(
        listOf(
            Campsite(
                id = "sams-site", ownerId = "sam", name = "Sam's Site", imageId = "site-photo",
            ),
            Campsite(id = "sams-lake", ownerId = "sam", name = "Sam's Lake"),
            Campsite(id = "alex-site", ownerId = "alex", name = "Alex's Site"),
        ),
        images,
    )
    private val lotteries = FakeLotteryRepository(
        initialLotteries = listOf(
            // Sam's own lottery for Sam's campsite
            Lottery(id = "sams-lottery", ownerId = "sam", campsiteIds = listOf("sams-site"),
                waitingUserIds = listOf("lee")),
            // Sam's lottery for both of Sam's campsites (US 02.04.02)
            Lottery(id = "sams-two-sites", ownerId = "sam",
                campsiteIds = listOf("sams-site", "sams-lake"), waitingUserIds = listOf("kim")),
            // Alex's lottery, which Sam joined
            Lottery(id = "alex-lottery", ownerId = "alex", campsiteIds = listOf("alex-site"),
                waitingUserIds = listOf("sam", "kim")),
            // an older lottery of Alex's that Sam won and then declined
            Lottery(id = "old-lottery", ownerId = "alex", campsiteIds = listOf("alex-site")),
            // Alex's lottery that also lists Sam's campsite
            Lottery(id = "shared-lottery", ownerId = "alex",
                campsiteIds = listOf("alex-site", "sams-site"), waitingUserIds = listOf("lee")),
        ),
        initialEntries = listOf(
            entry("sams-lottery", "lee", EntryStatus.WAITING),
            entry("sams-lottery", "kim", EntryStatus.WON),
            entry("alex-lottery", "sam", EntryStatus.WAITING),
            entry("alex-lottery", "kim", EntryStatus.WAITING),
            entry("old-lottery", "sam", EntryStatus.DECLINED),
            entry("shared-lottery", "lee", EntryStatus.WAITING),
            entry("sams-two-sites", "kim", EntryStatus.WAITING),
        ),
    )
    private val notifications = FakeNotificationRepository()
    private val reservations = FakeReservationRepository(campsites, lotteries, notifications)

    private val service = serviceWith()

    private fun serviceWith(
        profileRepository: ProfileRepository = profiles,
        campsiteRepository: CampsiteRepository = campsites,
        lotteryRepository: LotteryRepository = lotteries,
    ) = DeletionService(
        profileRepository, campsiteRepository, lotteryRepository, reservations, images,
        NotificationService(notifications, campsiteRepository, profileRepository, lotteryRepository),
    )

    private lateinit var samsBooking: String
    private lateinit var kimsBooking: String
    private lateinit var leesBooking: String
    private lateinit var samsOldBooking: String
    private lateinit var samsPastStay: String
    private lateinit var kimsPastStay: String

    private fun entry(lotteryId: String, userId: String, status: EntryStatus) = LotteryEntry(
        id = LotteryEntry.idFor(lotteryId, userId),
        lotteryId = lotteryId,
        userId = userId,
        status = status,
    )

    private fun booking(userId: String, ownerId: String, campsiteId: String) = Reservation(
        userId = userId,
        ownerId = ownerId,
        campsiteId = campsiteId,
        campsiteName = campsiteId,
        checkIn = "2027-06-01",
        checkOut = "2027-06-03",
    )

    @Before
    fun setUp() = runBlocking {
        images.addImage(
            ImageAsset.fromJpeg(
                FakePhotoReader.SAMPLE_JPEG, "sam", ImageAsset.OWNER_PROFILE, "sam", "Sam Patel",
                now,
            ).copy(id = "sam-photo"),
        )
        images.addImage(
            ImageAsset.fromJpeg(
                FakePhotoReader.SAMPLE_JPEG, "sam", ImageAsset.OWNER_CAMPSITE, "sams-site",
                "Sam's Site", now,
            ).copy(id = "site-photo"),
        )
        // Sam booked at Alex's campsite; Kim and Lee booked at Sam's
        samsBooking = reservations.addReservation(booking("sam", "alex", "alex-site"))
        kimsBooking = reservations.addReservation(booking("kim", "sam", "sams-site"))
        leesBooking = reservations.addReservation(booking("lee", "sam", "sams-site"))
        samsOldBooking = reservations.addReservation(
            booking("sam", "alex", "alex-site").copy(status = ReservationStatus.CANCELLED),
        )
        // stays that are over: still CONFIRMED, like every finished stay
        samsPastStay = reservations.addReservation(
            booking("sam", "alex", "alex-site")
                .copy(checkIn = "2027-03-01", checkOut = "2027-03-03"),
        )
        kimsPastStay = reservations.addReservation(
            booking("kim", "sam", "sams-site")
                .copy(checkIn = "2027-03-01", checkOut = "2027-03-03"),
        )
        val held = listOf("2027-06-01", "2027-06-02")
        campsites.saveAvailability(AvailabilityCalendar("alex-site", held, held))
        campsites.saveAvailability(AvailabilityCalendar("sams-site", held, held))
    }

    private suspend fun statusOf(lotteryId: String, userId: String) =
        lotteries.getEntry(lotteryId, userId)?.status

    @Test
    fun deleteProfile_deletesTheProfileAndItsPhoto() = runBlocking {
        service.deleteProfile("sam", now, today)

        assertNull(profiles.getProfile("sam"))
        assertTrue("sam-photo" in images.deletedIds)
        assertNull(images.getImage("sam-photo"))
        // everyone else is still there
        assertNotNull(profiles.getProfile("alex"))
    }

    @Test
    fun deleteProfile_ownersSeeDeletedUserInsteadOfTheName() = runBlocking {
        service.deleteProfile("sam", now, today)

        assertEquals("Deleted user", profiles.getDisplayName("sam"))
        assertEquals("Alex Kim", profiles.getDisplayName("alex"))
    }

    @Test
    fun deleteProfile_marksTheirEntriesRemovedAndTakesThemOffTheWaitingList() = runBlocking {
        service.deleteProfile("sam", now, today)

        assertEquals(EntryStatus.REMOVED, statusOf("alex-lottery", "sam"))
        assertEquals(listOf("kim"), lotteries.getLottery("alex-lottery")!!.waitingUserIds)
        // a finished entry is left as it was
        assertEquals(EntryStatus.DECLINED, statusOf("old-lottery", "sam"))
        // other entrants keep their place
        assertEquals(EntryStatus.WAITING, statusOf("alex-lottery", "kim"))
    }

    @Test
    fun deleteProfile_cancelsTheirReservationsAndGivesTheNightsBack() = runBlocking {
        service.deleteProfile("sam", now, today)

        val cancelled = reservations.getReservation(samsBooking)!!
        assertEquals(ReservationStatus.CANCELLED, cancelled.status)
        assertEquals(now, cancelled.statusChangedAt)
        assertTrue(campsites.getAvailability("alex-site").heldNights.isEmpty())
        // they're gone, so no notice is written for them
        assertTrue(notifications.getNotificationsFor("sam").isEmpty())
        // an old cancelled one isn't touched again
        assertEquals(0, reservations.getReservation(samsOldBooking)!!.statusChangedAt)
    }

    @Test
    fun deleteProfile_removesTheirCampsites() = runBlocking {
        service.deleteProfile("sam", now, today)

        assertTrue(campsites.getCampsite("sams-site")!!.removed)
        assertTrue(campsites.getCampsite("sams-lake")!!.removed)
        assertTrue(campsites.getCampsitesByOwner("sam").isEmpty())
        assertEquals(listOf("alex-site"), campsites.getAllCampsites().map { it.id })
        assertFalse(campsites.getCampsite("alex-site")!!.removed)
        // and their photos
        assertNull(images.getImage("site-photo"))
    }

    @Test
    fun deleteProfile_cancelsReservationsAtTheirCampsitesAndTellsEntrantsWhoWantNotices() =
        runBlocking {
            service.deleteProfile("sam", now, today)

            val kims = reservations.getReservation(kimsBooking)!!
            val lees = reservations.getReservation(leesBooking)!!
            assertEquals(ReservationStatus.CANCELLED, kims.status)
            assertEquals(ReservationStatus.CANCELLED, lees.status)
            assertTrue(campsites.getAvailability("sams-site").heldNights.isEmpty())
            val kimsNotices = notifications.getNotificationsFor("kim")
            assertEquals(listOf("Reservation cancelled"), kimsNotices.map { it.title })
            // Lee turned notifications off
            assertTrue(notifications.getNotificationsFor("lee").isEmpty())
        }

    @Test
    fun deleteProfile_takesEveryoneOffTheirLotteriesButKeepsOtherOwnersLotteries() =
        runBlocking {
            service.deleteProfile("sam", now, today)

            assertEquals(EntryStatus.REMOVED, statusOf("sams-lottery", "lee"))
            assertEquals(EntryStatus.REMOVED, statusOf("sams-lottery", "kim"))
            assertEquals(EntryStatus.REMOVED, statusOf("sams-two-sites", "kim"))
            assertTrue(lotteries.getLottery("sams-lottery")!!.waitingUserIds.isEmpty())
            // removed, so they're never drawn and show as closed
            assertTrue(lotteries.getLottery("sams-lottery")!!.removed)
            assertTrue(lotteries.getLottery("sams-two-sites")!!.removed)
            // Alex's lottery still has Alex's own campsite in it, with Sam's site detached
            assertEquals(EntryStatus.WAITING, statusOf("shared-lottery", "lee"))
            assertFalse(lotteries.getLottery("shared-lottery")!!.removed)
            assertEquals(listOf("alex-site"), lotteries.getLottery("shared-lottery")!!.campsiteIds)
        }

    @Test
    fun deleteProfile_whenAStepFails_keepsTheProfileAndTryingAgainFinishes() = runBlocking {
        var failOnce = true
        val flaky = object : LotteryRepository by lotteries {
            override suspend fun removeEntry(lotteryId: String, userId: String): Boolean {
                if (failOnce) {
                    failOnce = false
                    throw IOException("offline")
                }
                return lotteries.removeEntry(lotteryId, userId)
            }
        }
        val flakyService = serviceWith(lotteryRepository = flaky)

        try {
            flakyService.deleteProfile("sam", now, today)
            fail("expected the failure to be thrown")
        } catch (e: IOException) {
            // expected
        }
        assertNotNull(profiles.getProfile("sam"))
        assertTrue(images.deletedIds.isEmpty())

        flakyService.deleteProfile("sam", now, today)

        assertNull(profiles.getProfile("sam"))
        assertEquals(EntryStatus.REMOVED, statusOf("alex-lottery", "sam"))
        assertTrue(campsites.getCampsite("sams-site")!!.removed)
    }

    @Test
    fun deleteProfile_withNoProfile_changesNothing() = runBlocking {
        service.deleteProfile("nobody", now, today)

        assertEquals(4, profiles.getAllProfiles().size)
        assertTrue(campsites.getCampsitesByOwner("sam").isNotEmpty())
        assertEquals(EntryStatus.WAITING, statusOf("alex-lottery", "sam"))
        assertTrue(images.deletedIds.isEmpty())
    }

    @Test
    fun removeCampsite_onItsOwn_leavesTheOwnersProfile() = runBlocking {
        service.removeCampsite(campsites.getCampsite("sams-site")!!, now, today)

        assertTrue(campsites.getCampsite("sams-site")!!.removed)
        assertNull(images.getImage("site-photo"))
        assertEquals(EntryStatus.REMOVED, statusOf("sams-lottery", "lee"))
        assertTrue(lotteries.getLottery("sams-lottery")!!.removed)
        assertNotNull(profiles.getProfile("sam"))
        // Sam's own booking at Alex's campsite isn't touched
        assertEquals(ReservationStatus.CONFIRMED, reservations.getReservation(samsBooking)!!.status)
    }

    @Test
    fun removeCampsite_keepsALotteryThatStillHasAnotherCampsite() = runBlocking {
        service.removeCampsite(campsites.getCampsite("sams-site")!!, now, today)

        // Sam's Lake is still there, so its lottery stays open
        assertFalse(lotteries.getLottery("sams-two-sites")!!.removed)
        assertEquals(EntryStatus.WAITING, statusOf("sams-two-sites", "kim"))

        service.removeCampsite(campsites.getCampsite("sams-lake")!!, now, today)

        assertTrue(lotteries.getLottery("sams-two-sites")!!.removed)
        assertEquals(EntryStatus.REMOVED, statusOf("sams-two-sites", "kim"))
    }

    @Test
    fun deleteProfile_whenAGuestsProfileCantBeRead_stillFinishesAndTellsThem() = runBlocking {
        val kimUnreadable = object : ProfileRepository by profiles {
            override suspend fun getProfile(id: String): UserProfile? =
                if (id == "kim") throw IOException("offline") else profiles.getProfile(id)
        }

        serviceWith(profileRepository = kimUnreadable).deleteProfile("sam", now, today)

        assertNull(profiles.getProfile("sam"))
        assertEquals(ReservationStatus.CANCELLED, reservations.getReservation(kimsBooking)!!.status)
        // like every other notice, a profile that can't be read still gets it
        assertEquals(1, notifications.getNotificationsFor("kim").size)
    }

    @Test
    fun deleteProfile_keepsPastStaysAsTheyWere() = runBlocking {
        service.deleteProfile("sam", now, today)

        // Sam's own stay that's over, and a guest's stay at Sam's campsite that's over
        val samsPast = reservations.getReservation(samsPastStay)!!
        val kimsPast = reservations.getReservation(kimsPastStay)!!
        assertEquals(ReservationStatus.CONFIRMED, samsPast.status)
        assertEquals(ReservationStatus.CONFIRMED, kimsPast.status)
        assertEquals(0, kimsPast.statusChangedAt)
        // Kim is only told about the stay that was still coming up
        val kimsNotices = notifications.getNotificationsFor("kim")
        assertEquals(listOf("cancelled_$kimsBooking"), kimsNotices.map { it.id })
    }

    @Test
    fun removeCampsite_coOwnerCampsite_updatesCampsiteIdsAndOwnerIdsWhilePreservingEntrantsAndMetadata() = runBlocking {
        campsites.addCampsite(Campsite(id = "sams-extra", ownerId = "sam", name = "Sam's Extra"))
        val drawnLot = Lottery(
            id = "co-drawn-lot",
            ownerId = "alex",
            ownerIds = listOf("alex", "sam"),
            campsiteIds = listOf("alex-site", "sams-site", "sams-extra"),
            waitingUserIds = listOf("kim"),
            drawnAt = now - 5_000L,
            participantCount = 4,
            winnerCount = 1,
        )
        val extraLotRepo = FakeLotteryRepository(
            initialLotteries = listOf(drawnLot),
            initialEntries = listOf(
                entry("co-drawn-lot", "kim", EntryStatus.WAITING),
                entry("co-drawn-lot", "lee", EntryStatus.WON),
            ),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )
        val extraService = serviceWith(lotteryRepository = extraLotRepo)

        // Removing 1 of Sam's 2 co-owner campsites keeps Sam in ownerIds and preserves waitingUserIds/entries/metadata
        extraService.removeCampsite(campsites.getCampsite("sams-site")!!, now, today)
        val afterFirst = extraLotRepo.getLottery("co-drawn-lot")!!
        assertEquals(listOf("alex-site", "sams-extra"), afterFirst.campsiteIds)
        assertEquals(listOf("alex", "sam"), afterFirst.ownerIds)
        assertEquals(listOf("kim"), afterFirst.waitingUserIds)
        assertEquals(4, afterFirst.participantCount)
        assertEquals(1, afterFirst.winnerCount)
        assertEquals(EntryStatus.WAITING, extraLotRepo.getEntry("co-drawn-lot", "kim")?.status)
        assertEquals(EntryStatus.WON, extraLotRepo.getEntry("co-drawn-lot", "lee")?.status)

        // Removing Sam's remaining co-owner campsite drops Sam from ownerIds while keeping lottery & draw metadata
        extraService.removeCampsite(campsites.getCampsite("sams-extra")!!, now, today)
        val afterSecond = extraLotRepo.getLottery("co-drawn-lot")!!
        assertFalse(afterSecond.removed)
        assertEquals(listOf("alex-site"), afterSecond.campsiteIds)
        assertEquals(listOf("alex"), afterSecond.ownerIds)
        assertEquals(listOf("kim"), afterSecond.waitingUserIds)
        assertEquals(4, afterSecond.participantCount)
    }

    @Test
    fun removeCampsite_whenSharedLotteryCleanupFails_throwsAndLeavesCampsiteRetryable() = runBlocking {
        lotteries.removeLottery("sams-lottery")
        lotteries.removeLottery("sams-two-sites")
        val shared = lotteries.getLottery("shared-lottery")!!.copy(
            ownerIds = listOf("alex", "sam"),
        )
        val sharedLotRepo = FakeLotteryRepository(
            initialLotteries = listOf(shared),
            initialEntries = listOf(entry("shared-lottery", "lee", EntryStatus.WAITING)),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )
        var failCleanupOnce = true
        val flakyLotRepo = object : LotteryRepository by sharedLotRepo {
            override suspend fun removeCampsiteFromLottery(
                lotteryId: String,
                campsiteId: String,
                callerId: String,
                now: Long,
                enforceEditable: Boolean,
            ): RemoveCampsiteFromLotteryResult {
                if (failCleanupOnce) {
                    failCleanupOnce = false
                    return RemoveCampsiteFromLotteryResult.Error("backend unavailable")
                }
                return sharedLotRepo.removeCampsiteFromLottery(
                    lotteryId = lotteryId,
                    campsiteId = campsiteId,
                    callerId = callerId,
                    now = now,
                    enforceEditable = enforceEditable,
                )
            }
        }
        val flakyService = serviceWith(lotteryRepository = flakyLotRepo)
        val samsSite = campsites.getCampsite("sams-site")!!

        var caught: IllegalStateException? = null
        try {
            flakyService.removeCampsite(samsSite, now, today)
        } catch (e: IllegalStateException) {
            caught = e
        }

        assertNotNull(caught)
        assertEquals("Unable to remove campsite from shared lottery.", caught?.message)
        // Campsite and its photo and shared lottery membership remain intact for retry
        assertFalse(campsites.getCampsite("sams-site")!!.removed)
        assertNotNull(images.getImage("site-photo"))
        assertEquals(listOf("alex-site", "sams-site"), sharedLotRepo.getLottery("shared-lottery")!!.campsiteIds)
        assertEquals(listOf("alex", "sam"), sharedLotRepo.getLottery("shared-lottery")!!.ownerIds)

        // Retrying succeeds and completes both shared-lottery cleanup and campsite soft-delete
        flakyService.removeCampsite(samsSite, now, today)
        assertTrue(campsites.getCampsite("sams-site")!!.removed)
        assertNull(images.getImage("site-photo"))
        assertEquals(listOf("alex-site"), sharedLotRepo.getLottery("shared-lottery")!!.campsiteIds)
        assertEquals(listOf("alex"), sharedLotRepo.getLottery("shared-lottery")!!.ownerIds)
    }

    @Test
    fun removeCampsite_creatorCampsiteWithRemainingCoOwnerCampsite_updatesMembershipAndPreservesLottery() = runBlocking {
        val shared = Lottery(
            id = "creator-shared-lot",
            ownerId = "alex",
            ownerIds = listOf("alex", "sam"),
            campsiteIds = listOf("alex-site", "sams-site"),
            waitingUserIds = listOf("kim"),
            drawnAt = now - 5_000L,
            participantCount = 3,
            winnerCount = 1,
        )
        val sharedRepo = FakeLotteryRepository(
            initialLotteries = listOf(shared),
            initialEntries = listOf(
                entry("creator-shared-lot", "kim", EntryStatus.WAITING),
                entry("creator-shared-lot", "lee", EntryStatus.WON),
            ),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )

        serviceWith(lotteryRepository = sharedRepo).removeCampsite(campsites.getCampsite("alex-site")!!, now, today)

        assertTrue(campsites.getCampsite("alex-site")!!.removed)
        val surviving = sharedRepo.getLottery("creator-shared-lot")!!
        assertFalse(surviving.removed)
        assertEquals("alex", surviving.ownerId)
        assertEquals(listOf("alex", "sam"), surviving.ownerIds)
        assertEquals(listOf("sams-site"), surviving.campsiteIds)
        assertEquals(listOf("kim"), surviving.waitingUserIds)
        assertEquals(now - 5_000L, surviving.drawnAt)
        assertEquals(3, surviving.participantCount)
        assertEquals(1, surviving.winnerCount)
        assertEquals(EntryStatus.WAITING, sharedRepo.getEntry("creator-shared-lot", "kim")?.status)
        assertEquals(EntryStatus.WON, sharedRepo.getEntry("creator-shared-lot", "lee")?.status)
    }

    @Test
    fun removeCampsite_creatorLastCampsiteFromUndrawnSharedLottery_retiresLotteryAndRemovesEntries() = runBlocking {
        val undrawnShared = Lottery(
            id = "undrawn-creator-shared",
            ownerId = "alex",
            ownerIds = listOf("alex", "sam"),
            campsiteIds = listOf("alex-site", "sams-site"),
            waitingUserIds = listOf("kim"),
            drawnAt = null,
        )
        val sharedRepo = FakeLotteryRepository(
            initialLotteries = listOf(undrawnShared),
            initialEntries = listOf(entry("undrawn-creator-shared", "kim", EntryStatus.WAITING)),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )

        serviceWith(lotteryRepository = sharedRepo).removeCampsite(campsites.getCampsite("alex-site")!!, now, today)

        assertTrue(campsites.getCampsite("alex-site")!!.removed)
        assertFalse(campsites.getCampsite("sams-site")!!.removed)
        val retired = sharedRepo.getLottery("undrawn-creator-shared")!!
        assertTrue(retired.removed)
        assertEquals(EntryStatus.REMOVED, sharedRepo.getEntry("undrawn-creator-shared", "kim")?.status)
    }

    @Test
    fun removeCampsite_whenCleanupReportsRemovedButActiveLotteryStillContainsCampsite_throwsAndKeepsCampsiteAndPhoto() =
        runBlocking {
            val shared = Lottery(
                id = "postcheck-lot",
                ownerId = "alex",
                ownerIds = listOf("alex", "sam"),
                campsiteIds = listOf("alex-site", "sams-site"),
            )
            val backingRepo = FakeLotteryRepository(
                initialLotteries = listOf(shared),
                campsiteRepository = campsites,
                notificationRepository = notifications,
            )
            var skipActualCleanupOnce = true
            val staleCleanupRepo = object : LotteryRepository by backingRepo {
                override suspend fun removeCampsiteFromLottery(
                    lotteryId: String,
                    campsiteId: String,
                    callerId: String,
                    now: Long,
                    enforceEditable: Boolean,
                ): RemoveCampsiteFromLotteryResult {
                    if (skipActualCleanupOnce) {
                        skipActualCleanupOnce = false
                        // Simulates cleanup reporting Removed while the active lottery still lists the campsite
                        return RemoveCampsiteFromLotteryResult.Removed
                    }
                    return backingRepo.removeCampsiteFromLottery(
                        lotteryId = lotteryId,
                        campsiteId = campsiteId,
                        callerId = callerId,
                        now = now,
                        enforceEditable = enforceEditable,
                    )
                }
            }
            val samsSite = campsites.getCampsite("sams-site")!!
            val svc = serviceWith(lotteryRepository = staleCleanupRepo)

            var caught: IllegalStateException? = null
            try {
                svc.removeCampsite(samsSite, now, today)
            } catch (e: IllegalStateException) {
                caught = e
            }

            assertNotNull(caught)
            assertEquals("Unable to remove campsite from shared lottery.", caught?.message)
            assertFalse(campsites.getCampsite("sams-site")!!.removed)
            assertNotNull(images.getImage("site-photo"))
            assertEquals(listOf("alex-site", "sams-site"), backingRepo.getLottery("postcheck-lot")!!.campsiteIds)

            // Retry actually detaches the campsite and lets soft-deletion finish
            svc.removeCampsite(samsSite, now, today)
            assertTrue(campsites.getCampsite("sams-site")!!.removed)
            assertNull(images.getImage("site-photo"))
            assertEquals(listOf("alex-site"), backingRepo.getLottery("postcheck-lot")!!.campsiteIds)
            assertEquals(listOf("alex"), backingRepo.getLottery("postcheck-lot")!!.ownerIds)
        }

    @Test
    fun removeCampsite_clearsPendingInvitesAndHandlesBothAcceptanceOrderings() = runBlocking {
        campsites.saveAvailability(AvailabilityCalendar("alex-site", openNights = listOf("2027-05-05")))
        campsites.saveAvailability(AvailabilityCalendar("sams-site", openNights = listOf("2027-05-05")))

        val backingRepo = FakeLotteryRepository(
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )
        val pendingId = backingRepo.addLottery(
            Lottery(
                ownerId = "alex",
                campsiteIds = listOf("alex-site"),
                pendingCampsiteIds = listOf("sams-site"),
                nightsOffered = listOf("2027-05-05"),
                registrationStart = now - 5_000L,
                registrationEnd = now + 50_000L,
                bookingStart = now + 60_000L,
                bookingEnd = now + 120_000L,
            ),
        )
        val acceptedBeforeFlagId = backingRepo.addLottery(
            Lottery(
                ownerId = "alex",
                campsiteIds = listOf("alex-site"),
                pendingCampsiteIds = listOf("sams-site"),
                nightsOffered = listOf("2027-05-05"),
                registrationStart = now - 5_000L,
                registrationEnd = now + 50_000L,
                bookingStart = now + 60_000L,
                bookingEnd = now + 120_000L,
            ),
        )

        // Ordering 1: acceptance commits just BEFORE markCampsiteDeleting persists deleting=true
        var acceptBeforeFlag = true
        val racingCampsites = object : CampsiteRepository by campsites {
            override suspend fun markCampsiteDeleting(id: String) {
                if (acceptBeforeFlag && id == "sams-site") {
                    acceptBeforeFlag = false
                    assertEquals(
                        AcceptInviteResult.Accepted,
                        backingRepo.acceptInvite(acceptedBeforeFlagId, "sams-site", "sam", now),
                    )
                }
                campsites.markCampsiteDeleting(id)
            }
        }

        // Ordering 2: deletion flag has committed BEFORE concurrent acceptInvite runs during cleanup
        var acceptAfterFlagResult: AcceptInviteResult? = null
        val racingRepo = object : LotteryRepository by backingRepo {
            override suspend fun removeCampsiteFromLottery(
                lotteryId: String,
                campsiteId: String,
                callerId: String,
                now: Long,
                enforceEditable: Boolean,
            ): RemoveCampsiteFromLotteryResult {
                if (acceptAfterFlagResult == null && lotteryId == pendingId && campsiteId == "sams-site") {
                    assertTrue(campsites.getCampsite("sams-site")!!.deleting)
                    acceptAfterFlagResult = backingRepo.acceptInvite(pendingId, "sams-site", "sam", now)
                }
                return backingRepo.removeCampsiteFromLottery(
                    lotteryId = lotteryId,
                    campsiteId = campsiteId,
                    callerId = callerId,
                    now = now,
                    enforceEditable = enforceEditable,
                )
            }
        }

        serviceWith(
            campsiteRepository = racingCampsites,
            lotteryRepository = racingRepo,
        ).removeCampsite(campsites.getCampsite("sams-site")!!, now, today)

        assertTrue(acceptAfterFlagResult is AcceptInviteResult.Error)
        val removedSite = campsites.getCampsite("sams-site")!!
        assertTrue(removedSite.removed)
        assertFalse(removedSite.deleting)
        assertNull(images.getImage("site-photo"))
        assertTrue(backingRepo.getLotteriesForCampsite("sams-site").isEmpty())
        assertTrue(backingRepo.getLotteriesWithPendingCampsite("sams-site").isEmpty())

        val pendingLottery = backingRepo.getLottery(pendingId)!!
        assertFalse(pendingLottery.removed)
        assertEquals(listOf("alex-site"), pendingLottery.campsiteIds)
        assertEquals(listOf("alex"), pendingLottery.ownerIds)
        assertTrue(pendingLottery.pendingCampsiteIds.isEmpty())

        val acceptedBeforeFlagLottery = backingRepo.getLottery(acceptedBeforeFlagId)!!
        assertFalse(acceptedBeforeFlagLottery.removed)
        assertEquals(listOf("alex-site"), acceptedBeforeFlagLottery.campsiteIds)
        assertEquals(listOf("alex"), acceptedBeforeFlagLottery.ownerIds)
        assertTrue(acceptedBeforeFlagLottery.pendingCampsiteIds.isEmpty())
    }

    @Test
    fun removeCampsite_whenCleanupFailsAfterDeletingFlag_blocksAttachmentsUntilRetryFinishes() = runBlocking {
        lotteries.removeLottery("sams-lottery")
        lotteries.removeLottery("sams-two-sites")
        campsites.saveAvailability(AvailabilityCalendar("alex-site", openNights = listOf("2027-05-05")))
        campsites.saveAvailability(AvailabilityCalendar("sams-site", openNights = listOf("2027-05-05")))
        val shared = lotteries.getLottery("shared-lottery")!!.copy(
            ownerIds = listOf("alex", "sam"),
        )
        val repo = FakeLotteryRepository(
            initialLotteries = listOf(shared),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )
        val pendingId = repo.addLottery(
            Lottery(
                ownerId = "alex",
                campsiteIds = listOf("alex-site"),
                pendingCampsiteIds = listOf("sams-site"),
                nightsOffered = listOf("2027-05-05"),
                registrationStart = now - 5_000L,
                registrationEnd = now + 50_000L,
                bookingStart = now + 60_000L,
                bookingEnd = now + 120_000L,
            ),
        )
        var failOnce = true
        val failingOnceRepo = object : LotteryRepository by repo {
            override suspend fun removeCampsiteFromLottery(
                lotteryId: String,
                campsiteId: String,
                callerId: String,
                now: Long,
                enforceEditable: Boolean,
            ): RemoveCampsiteFromLotteryResult {
                if (failOnce) {
                    failOnce = false
                    return RemoveCampsiteFromLotteryResult.Error("transient failure")
                }
                return repo.removeCampsiteFromLottery(lotteryId, campsiteId, callerId, now, enforceEditable)
            }
        }
        val svc = serviceWith(lotteryRepository = failingOnceRepo)

        try {
            svc.removeCampsite(campsites.getCampsite("sams-site")!!, now, today)
            fail("expected failure")
        } catch (_: IllegalStateException) {
            // expected
        }

        // Flagged site remains reachable for retry, yet rejected by Create/Edit/Accept
        val flagged = campsites.getCampsite("sams-site")!!
        assertTrue(flagged.deleting)
        assertFalse(flagged.removed)
        assertTrue(campsites.getCampsitesByOwner("sam").any { it.id == "sams-site" })
        assertTrue(repo.acceptInvite(pendingId, "sams-site", "sam", now) is AcceptInviteResult.Error)
        try {
            repo.addLottery(Lottery(ownerId = "sam", campsiteIds = listOf("sams-site")))
            fail("expected addLottery without invites to reject deleting site")
        } catch (_: IllegalStateException) {
            // expected
        }

        // Retry completes cleanup and clears deleting while setting removed=true
        svc.removeCampsite(flagged, now, today)
        val done = campsites.getCampsite("sams-site")!!
        assertTrue(done.removed)
        assertFalse(done.deleting)
        assertNull(images.getImage("site-photo"))
    }

    @Test
    fun removeOwner_survivingDrawnSharedLottery_revokesCreatorEvenOnRetryAndAllowsCoOwnerBroadcast() = runBlocking {
        campsites.addCampsite(Campsite(id = "alex-extra", ownerId = "alex", name = "Alex's Extra"))
        val survivingDrawn = Lottery(
            id = "sams-surviving-drawn",
            ownerId = "sam",
            ownerIds = listOf("sam", "alex"),
            campsiteIds = listOf("sams-site", "alex-site", "alex-extra"),
            nightsOffered = listOf("2027-06-01", "2027-06-02"),
            registrationStart = now - 20_000L,
            registrationEnd = now - 10_000L,
            bookingStart = now - 5_000L,
            bookingEnd = now + 50_000L,
            drawnAt = now - 9_000L,
            participantCount = 2,
            winnerCount = 1,
        )
        val drawnRepo = FakeLotteryRepository(
            initialLotteries = listOf(survivingDrawn),
            initialEntries = listOf(
                entry("sams-surviving-drawn", "kim", EntryStatus.WON),
                entry("sams-surviving-drawn", "lee", EntryStatus.LOST),
            ),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )
        reservations.addReservation(booking("kim", "alex", "alex-site"))
        var failRevokeOnce = true
        val flakyRepo = object : LotteryRepository by drawnRepo {
            override suspend fun revokeCreatorAccess(lotteryId: String, creatorId: String) {
                if (failRevokeOnce) {
                    failRevokeOnce = false
                    throw IOException("offline during revoke")
                }
                drawnRepo.revokeCreatorAccess(lotteryId, creatorId)
            }
        }
        val drawnService = serviceWith(lotteryRepository = flakyRepo)

        // Attempt 1 detaches Sam's campsites and deletes them, then fails during creator revocation
        try {
            drawnService.removeOwner("sam", reason = "Policy violation", now = now, today = today)
            fail("expected IOException")
        } catch (_: IOException) {
            // expected
        }
        assertNotNull(profiles.getProfile("sam"))
        assertTrue(campsites.getCampsitesByOwner("sam").isEmpty())
        assertTrue(campsites.getCampsite("sams-site")!!.removed)

        // Retry still finds surviving drawn lottery by creator ID and revokes Sam's access
        drawnService.removeOwner("sam", reason = "Policy violation", now = now, today = today)

        assertNull(profiles.getProfile("sam"))
        val after = drawnRepo.getLottery("sams-surviving-drawn")!!
        assertFalse(after.removed)
        assertEquals("sam", after.ownerId)
        assertTrue(after.creatorRevoked)
        assertEquals(listOf("alex"), after.ownerIds)
        assertEquals(listOf("alex-site", "alex-extra"), after.campsiteIds)
        assertEquals(now - 9_000L, after.drawnAt)
        assertEquals(EntryStatus.WON, drawnRepo.getEntry("sams-surviving-drawn", "kim")?.status)

        // Sam is denied creator/owner actions while co-owner Alex retains access & broadcast ability
        assertFalse(after.hasCreatorAccess("sam"))
        assertFalse(after.isOwnedBy("sam"))
        assertTrue(after.isOwnedBy("alex"))
        val notifService = NotificationService(notifications, campsites, profiles, drawnRepo)
        assertEquals(OwnerBroadcastResult.NotOwner, notifService.sendOwnerBroadcast("sam", after.id, "Blocked"))
        val alexBroadcast = notifService.sendOwnerBroadcast("alex", after.id, "Campers welcome", now = now)
        assertTrue(alexBroadcast is OwnerBroadcastResult.Sent)

        // Later co-owner campsite removal recalculating ownerIds must not restore revoked creator Sam
        assertEquals(
            RemoveCampsiteFromLotteryResult.Removed,
            drawnRepo.removeCampsiteFromLottery(after.id, "alex-extra", "alex", now, enforceEditable = false),
        )
        val afterCoOwnerRemoval = drawnRepo.getLottery("sams-surviving-drawn")!!
        assertEquals(listOf("alex"), afterCoOwnerRemoval.ownerIds)
        assertTrue(afterCoOwnerRemoval.creatorRevoked)
        assertFalse(afterCoOwnerRemoval.isOwnedBy("sam"))
    }

    @Test
    fun deleteProfile_survivingDrawnSharedLottery_revokesCreatorAccess() = runBlocking {
        val drawnRepo = FakeLotteryRepository(
            initialLotteries = listOf(survivingDrawnSharedLottery()),
            initialEntries = listOf(entry("sams-surviving-drawn", "kim", EntryStatus.WON)),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )

        // self-delete (01.08.01) and admin Remove Profile (03.02.01) both use deleteProfile
        serviceWith(lotteryRepository = drawnRepo).deleteProfile("sam", now = now, today = today)

        assertNull(profiles.getProfile("sam"))
        val after = drawnRepo.getLottery("sams-surviving-drawn")!!
        assertFalse(after.removed)
        assertEquals("sam", after.ownerId)
        assertTrue(after.creatorRevoked)
        assertEquals(listOf("alex"), after.ownerIds)
        assertFalse(after.hasCreatorAccess("sam"))
        assertFalse(after.isOwnedBy("sam"))
        assertEquals(EntryStatus.WON, drawnRepo.getEntry("sams-surviving-drawn", "kim")?.status)
    }

    @Test
    fun deleteProfile_afterPartialRemoveOwner_stillRevokesCreatorAccess() = runBlocking {
        val drawnRepo = FakeLotteryRepository(
            initialLotteries = listOf(survivingDrawnSharedLottery()),
            campsiteRepository = campsites,
            notificationRepository = notifications,
        )
        val offlineRepo = object : LotteryRepository by drawnRepo {
            override suspend fun revokeCreatorAccess(lotteryId: String, creatorId: String) {
                throw IOException("offline during revoke")
            }
        }

        // Remove Owner fails after Sam's campsites are gone, so only Remove Profile is offered
        try {
            serviceWith(lotteryRepository = offlineRepo)
                .removeOwner("sam", reason = "Policy violation", now = now, today = today)
            fail("expected IOException")
        } catch (_: IOException) {
            // expected
        }
        assertNotNull(profiles.getProfile("sam"))
        assertTrue(campsites.getCampsitesByOwner("sam").isEmpty())
        assertFalse(drawnRepo.getLottery("sams-surviving-drawn")!!.creatorRevoked)

        serviceWith(lotteryRepository = drawnRepo).deleteProfile("sam", now = now, today = today)

        assertNull(profiles.getProfile("sam"))
        val after = drawnRepo.getLottery("sams-surviving-drawn")!!
        assertTrue(after.creatorRevoked)
        assertEquals(listOf("alex"), after.ownerIds)
        assertFalse(after.isOwnedBy("sam"))
    }

    // Sam's drawn lottery shared with Alex, which keeps Alex's campsite once Sam's is removed
    private fun survivingDrawnSharedLottery() = Lottery(
        id = "sams-surviving-drawn",
        ownerId = "sam",
        ownerIds = listOf("sam", "alex"),
        campsiteIds = listOf("sams-site", "alex-site"),
        nightsOffered = listOf("2027-06-01"),
        registrationStart = now - 20_000L,
        registrationEnd = now - 10_000L,
        bookingStart = now - 5_000L,
        bookingEnd = now + 50_000L,
        drawnAt = now - 9_000L,
        participantCount = 1,
        winnerCount = 1,
    )

    @Test
    fun removeOwner_removesProfileAndCampsitesAndNotifiesAffectedEntrantsOnce() = runBlocking {
        // Kim has both an active reservation at sams-site and a WON entry in sams-lottery
        // Alex is also on sams-two-sites waiting list; Pat is opted in on shared-lottery;
        // Lee opted out of notifications
        profiles.saveProfile(UserProfile(id = "pat", name = "Pat"))
        lotteries.seedEntry(entry("sams-two-sites", "alex", EntryStatus.WAITING))
        lotteries.seedEntry(entry("shared-lottery", "pat", EntryStatus.WAITING))

        service.removeOwner("sam", reason = "Policy violation", now = now, today = today)

        // Owner profile and owned campsites are removed
        assertNull(profiles.getProfile("sam"))
        assertTrue(campsites.getCampsitesByOwner("sam").isEmpty())
        assertTrue(campsites.getCampsite("sams-site")!!.removed)
        assertTrue(campsites.getCampsite("sams-lake")!!.removed)
        assertTrue(lotteries.getLottery("sams-lottery")!!.removed)
        assertTrue(lotteries.getLottery("sams-two-sites")!!.removed)

        // Active reservations cancelled; past stay and other owner's lottery preserved with Sam's site detached
        assertEquals(ReservationStatus.CANCELLED, reservations.getReservation(kimsBooking)!!.status)
        assertEquals(ReservationStatus.CANCELLED, reservations.getReservation(leesBooking)!!.status)
        assertEquals(ReservationStatus.CONFIRMED, reservations.getReservation(kimsPastStay)!!.status)
        assertFalse(lotteries.getLottery("shared-lottery")!!.removed)
        assertEquals(listOf("alex-site"), lotteries.getLottery("shared-lottery")!!.campsiteIds)
        assertEquals(EntryStatus.WAITING, statusOf("shared-lottery", "pat"))
        assertEquals(EntryStatus.WAITING, statusOf("shared-lottery", "lee"))

        // Kim gets a single CAMPSITE_REMOVED notice for sams-site (no redundant RESERVATION_CANCELLED)
        // plus one for sams-two-sites (sams-lake); Alex gets one for each campsite in sams-two-sites;
        // Pat gets a CAMPSITE_REMOVED notice for sams-site; Lee opted out
        val kimsNotices = notifications.getNotificationsFor("kim")
        assertTrue(kimsNotices.all { it.type == NotificationType.CAMPSITE_REMOVED })
        assertTrue(kimsNotices.none { it.type == NotificationType.RESERVATION_CANCELLED })
        assertEquals(
            setOf("removed_campsite_sams-site_kim", "removed_campsite_sams-lake_kim"),
            kimsNotices.map { it.id }.toSet(),
        )
        assertTrue(kimsNotices.all { it.message.contains("Policy violation") })

        val alexNotices = notifications.getNotificationsFor("alex")
        assertEquals(
            setOf("removed_campsite_sams-site_alex", "removed_campsite_sams-lake_alex"),
            alexNotices.map { it.id }.toSet(),
        )
        val patNotices = notifications.getNotificationsFor("pat")
        assertEquals(listOf("removed_campsite_sams-site_pat"), patNotices.map { it.id })
        assertEquals(NotificationType.CAMPSITE_REMOVED, patNotices.single().type)
        assertFalse(patNotices.single().message.contains("lottery", ignoreCase = true))
        assertTrue(notifications.getNotificationsFor("lee").isEmpty())
    }

    @Test
    fun removeOwner_whenDeletionFailsMidway_retryCompletesWithoutLosingOrDuplicatingNotices() = runBlocking {
        var failOnce = true
        val flaky = object : LotteryRepository by lotteries {
            override suspend fun removeLottery(id: String) {
                if (failOnce) {
                    failOnce = false
                    throw IOException("offline")
                }
                lotteries.removeLottery(id)
            }
        }
        val flakyService = serviceWith(lotteryRepository = flaky)

        try {
            flakyService.removeOwner("sam", reason = "Violation", now = now, today = today)
            fail("expected IOException")
        } catch (_: IOException) {
            // expected
        }
        assertNotNull(profiles.getProfile("sam"))

        flakyService.removeOwner("sam", reason = "Violation", now = now, today = today)

        assertNull(profiles.getProfile("sam"))
        assertEquals(
            listOf("removed_campsite_sams-site_kim", "removed_campsite_sams-lake_kim"),
            notifications.getNotificationsFor("kim").map { it.id }.sorted().reversed(),
        )
    }

    @Test
    fun removeImage_currentlyReferencedCampsiteImage_clearsReferencePreservesFieldsAndDeletesImage() = runBlocking {
        val siteImage = images.getImage("site-photo")!!
        val originalSite = campsites.getCampsite("sams-site")!!

        service.removeImage(siteImage)

        val updatedSite = campsites.getCampsite("sams-site")!!
        assertNull(updatedSite.imageId)
        assertEquals(originalSite.name, updatedSite.name)
        assertEquals(originalSite.ownerId, updatedSite.ownerId)
        assertEquals(originalSite.maxOccupancy, updatedSite.maxOccupancy)
        assertFalse(updatedSite.removed)
        assertNull(images.getImage("site-photo"))
    }

    @Test
    fun removeImage_currentlyReferencedProfileImage_clearsReferencePreservesFieldsAndDeletesImage() = runBlocking {
        val profileImage = images.getImage("sam-photo")!!
        val originalProfile = profiles.getProfile("sam")!!

        service.removeImage(profileImage)

        val updatedProfile = profiles.getProfile("sam")!!
        assertNull(updatedProfile.imageId)
        assertEquals(originalProfile.name, updatedProfile.name)
        assertEquals(originalProfile.notificationsEnabled, updatedProfile.notificationsEnabled)
        assertNull(images.getImage("sam-photo"))
    }

    @Test
    fun removeImage_oldImage_deletesOnlyOldImageWithoutAffectingNewerPhoto() = runBlocking {
        val newerPhoto = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "sam", ImageAsset.OWNER_CAMPSITE, "sams-site", "Sam's Site", now + 1000L,
        ).copy(id = "new-site-photo")
        images.addImage(newerPhoto)
        campsites.updateCampsite(campsites.getCampsite("sams-site")!!.copy(imageId = "new-site-photo"))

        val oldPhoto = images.getImage("site-photo")!!
        service.removeImage(oldPhoto)

        assertNull(images.getImage("site-photo"))
        assertNotNull(images.getImage("new-site-photo"))
        assertEquals("new-site-photo", campsites.getCampsite("sams-site")!!.imageId)
    }

    @Test
    fun removeImage_orphanedImage_deletesOnlyTargetImage() = runBlocking {
        val orphan = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "ghost", ImageAsset.OWNER_CAMPSITE, "missing-site", "Ghost", now,
        ).copy(id = "orphan-photo")
        images.addImage(orphan)

        service.removeImage(orphan)

        assertNull(images.getImage("orphan-photo"))
        assertNotNull(images.getImage("site-photo"))
        assertNotNull(images.getImage("sam-photo"))
    }

    @Test
    fun removeImage_whenClearingOwnerReferenceFails_doesNotDeleteImage() = runBlocking {
        val failingCampsites = object : CampsiteRepository by campsites {
            override suspend fun clearImageIfMatches(campsiteId: String, imageId: String) {
                throw IOException("transaction failed")
            }
        }
        val failingService = DeletionService(
            profiles, failingCampsites, lotteries, reservations, images,
            NotificationService(notifications, failingCampsites, profiles, lotteries),
        )

        try {
            failingService.removeImage(images.getImage("site-photo")!!)
            fail("expected IOException")
        } catch (_: IOException) {
            // expected
        }

        assertNotNull(images.getImage("site-photo"))
        assertEquals("site-photo", campsites.getCampsite("sams-site")!!.imageId)
        assertTrue(images.deletedIds.isEmpty())
    }

    @Test
    fun removeImage_whenDeleteImageFails_retryCompletesRemoval() = runBlocking {
        var failOnce = true
        val flakyImages = object : ImageRepository by images {
            override suspend fun deleteImage(id: String) {
                if (failOnce) {
                    failOnce = false
                    throw IOException("delete failed")
                }
                images.deleteImage(id)
            }
        }
        val flakyCampsites = FakeCampsiteRepository(campsites.getAllCampsites(), flakyImages)
        val flakyService = DeletionService(
            profiles, flakyCampsites, lotteries, reservations, flakyImages,
            NotificationService(notifications, flakyCampsites, profiles, lotteries),
        )
        val siteImage = images.getImage("site-photo")!!

        try {
            flakyService.removeImage(siteImage)
            fail("expected IOException")
        } catch (_: IOException) {
            // expected
        }
        assertNull(flakyCampsites.getCampsite("sams-site")!!.imageId)
        assertNotNull(images.getImage("site-photo"))

        flakyService.removeImage(siteImage)
        assertNull(images.getImage("site-photo"))
        assertNull(flakyCampsites.getCampsite("sams-site")!!.imageId)
    }

    @Test
    fun removeImage_concurrentPhotoReplacement_leavesReplacementPhotoIntact() = runBlocking {
        val replacement = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "sam", ImageAsset.OWNER_CAMPSITE, "sams-site", "Sam's Site", now + 2000L,
        ).copy(id = "replacement-photo")
        images.addImage(replacement)

        // Simulate concurrent replacement happening before clearImageIfMatches runs
        val racingCampsites = object : CampsiteRepository by campsites {
            override suspend fun clearImageIfMatches(campsiteId: String, imageId: String) {
                val current = campsites.getCampsite(campsiteId)!!
                campsites.updateCampsite(current.copy(imageId = "replacement-photo"))
                campsites.clearImageIfMatches(campsiteId, imageId)
            }
        }
        val racingService = DeletionService(
            profiles, racingCampsites, lotteries, reservations, images,
            NotificationService(notifications, racingCampsites, profiles, lotteries),
        )

        racingService.removeImage(images.getImage("site-photo")!!)

        assertNull(images.getImage("site-photo"))
        assertNotNull(images.getImage("replacement-photo"))
        assertEquals("replacement-photo", campsites.getCampsite("sams-site")!!.imageId)
    }
}
