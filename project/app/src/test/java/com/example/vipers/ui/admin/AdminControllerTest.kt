/*
 * AdminControllerTest.kt
 * Unit tests for AdminController (US 03.01.01, US 03.02.01, US 03.03.01, US 03.04.01, US 03.05.01, US 03.06.01,
 * US 03.07.01, US 03.08.01, US 03.12.01).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import com.example.vipers.data.device.DeviceIdentityManager

import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeMessageRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakePhotoReader
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.ImageAsset
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.Message
import com.example.vipers.domain.model.Notification
import com.example.vipers.domain.model.NotificationType
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.ImageRepository
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.MessageRepository
import com.example.vipers.domain.repository.NotificationRepository
import com.example.vipers.domain.repository.ProfileRepository
import com.example.vipers.domain.repository.ReservationRepository
import com.example.vipers.domain.service.DeletionService
import com.example.vipers.domain.service.NotificationService
import com.example.vipers.ui.messages.messageTime
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class AdminControllerTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun init_withEmptyRepository_returnsEmptyListWithoutError() {
        val fakeRepo = FakeCampsiteRepository()

        val viewModel = AdminController(fakeRepo, FakeProfileRepository())

        assertTrue(viewModel.campsites.isEmpty())
        assertFalse(viewModel.loadFailed)
        assertFalse(viewModel.isLoading)
    }

    @Test
    fun init_withCampsitesFromDifferentOwners_loadsAllCampsites() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp"),
            Campsite(id = "c3", ownerId = "owner3", name = "Forest Lodge")
        )
        val fakeRepo = FakeCampsiteRepository(initial = campsites)

        val viewModel = AdminController(fakeRepo, FakeProfileRepository())

        assertEquals(3, viewModel.campsites.size)
        assertEquals(listOf("c1", "c2", "c3"), viewModel.campsites.map { it.id })
        assertFalse(viewModel.loadFailed)
    }

    @Test
    fun init_excludesRemovedCampsites() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Active Camp 1", removed = false),
            Campsite(id = "c2", ownerId = "owner2", name = "Removed Camp", removed = true),
            Campsite(id = "c3", ownerId = "owner3", name = "Active Camp 2", removed = false)
        )
        val fakeRepo = FakeCampsiteRepository(initial = campsites)

        val viewModel = AdminController(fakeRepo, FakeProfileRepository())

        assertEquals(2, viewModel.campsites.size)
        assertEquals(listOf("c1", "c3"), viewModel.campsites.map { it.id })
        assertTrue(viewModel.campsites.none { it.removed })
    }

    @Test
    fun loadCampsites_whenRepositoryFails_setsLoadFailed() {
        val failingRepo = object : CampsiteRepository by FakeCampsiteRepository() {
            override suspend fun getAllCampsites(): List<Campsite> {
                throw IllegalStateException("Database error")
            }
        }

        val viewModel = AdminController(failingRepo, FakeProfileRepository())

        assertTrue(viewModel.loadFailed)
        assertTrue(viewModel.campsites.isEmpty())
        assertFalse(viewModel.isLoading)
    }

    @Test
    fun loadCampsites_canRetryAfterRepositoryFailure() {
        val fakeRepo = FakeCampsiteRepository(listOf(Campsite(id = "c1", name = "Mountain View")))
        var shouldFail = true
        val repository = object : CampsiteRepository by fakeRepo {
            override suspend fun getAllCampsites(): List<Campsite> {
                if (shouldFail) throw IllegalStateException("Database error")
                return fakeRepo.getAllCampsites()
            }
        }

        val viewModel = AdminController(repository, FakeProfileRepository())

        assertTrue(viewModel.loadFailed)
        assertTrue(viewModel.campsites.isEmpty())

        shouldFail = false
        viewModel.loadCampsites()

        assertFalse(viewModel.loadFailed)
        assertEquals(1, viewModel.campsites.size)
        assertEquals("Mountain View", viewModel.campsites[0].name)
    }

    @Test
    fun init_resolvesOwnerDisplayNamesFromProfileRepository() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp")
        )
        val campsiteRepo = FakeCampsiteRepository(initial = campsites)
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "owner1", name = "Alice Smith")
            )
        )

        val viewModel = AdminController(campsiteRepo, profileRepo)

        assertEquals("Alice Smith", viewModel.getOwnerName("owner1"))
        assertEquals("Deleted user", viewModel.getOwnerName("owner2"))
    }

    @Test
    fun fetchProfiles_withProfilesInRepository_loadsAllProfiles() = runTest {
        val profiles = listOf(
            UserProfile(id = "user-1", name = "Alice"),
            UserProfile(id = "user-2", name = "Bob"),
        )
        val profileRepo = FakeProfileRepository(initial = profiles)
        val campsiteRepo = FakeCampsiteRepository()
        val viewModel = AdminController(campsiteRepo, profileRepo)

        viewModel.fetchProfiles()

        assertEquals(2, viewModel.profiles.size)
        assertEquals(listOf("user-1", "user-2"), viewModel.profiles.map { it.id })
        assertFalse(viewModel.profilesLoadFailed)
        assertFalse(viewModel.isProfilesLoading)
        assertNull(viewModel.profilesError)
    }

    @Test
    fun fetchProfiles_determinesCampsiteOwnershipCorrectly() = runTest {
        val profiles = listOf(
            UserProfile(id = "owner-1", name = "Alice"),
            UserProfile(id = "former-owner", name = "Bob"),
            UserProfile(id = "entrant-only", name = "Charlie"),
        )
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner-1", name = "Camp 1", removed = false),
            Campsite(id = "c2", ownerId = "former-owner", name = "Camp 2", removed = true),
        )
        val profileRepo = FakeProfileRepository(initial = profiles)
        val campsiteRepo = FakeCampsiteRepository(initial = campsites)
        val viewModel = AdminController(campsiteRepo, profileRepo)

        viewModel.fetchProfiles()

        assertTrue(viewModel.isCampsiteOwner("owner-1"))
        assertTrue("owner-1" in viewModel.ownerProfileIds)

        assertFalse(viewModel.isCampsiteOwner("former-owner"))
        assertFalse("former-owner" in viewModel.ownerProfileIds)

        assertFalse(viewModel.isCampsiteOwner("entrant-only"))
        assertFalse("entrant-only" in viewModel.ownerProfileIds)
    }

    @Test
    fun fetchProfiles_whenProfileRepositoryFails_setsLoadFailedAndError() = runTest {
        val failingProfileRepo = object : ProfileRepository by FakeProfileRepository() {
            override suspend fun getAllProfiles(): List<UserProfile> {
                throw IllegalStateException("Database error")
            }
        }
        val viewModel = AdminController(FakeCampsiteRepository(), failingProfileRepo)

        viewModel.fetchProfiles()

        assertTrue(viewModel.profilesLoadFailed)
        assertEquals("Unable to load profiles.", viewModel.profilesError)
        assertFalse(viewModel.isProfilesLoading)
        assertTrue(viewModel.profiles.isEmpty())
        assertTrue(viewModel.ownerProfileIds.isEmpty())
    }

    @Test
    fun fetchProfiles_whenCampsiteRepositoryFails_setsLoadFailedAndError() = runTest {
        val failingCampsiteRepo = object : CampsiteRepository by FakeCampsiteRepository() {
            override suspend fun getCampsitesByOwner(ownerId: String): List<Campsite> {
                throw IllegalStateException("Network error")
            }
        }
        val profileRepo = FakeProfileRepository(listOf(UserProfile(id = "u1", name = "Alice")))
        val viewModel = AdminController(failingCampsiteRepo, profileRepo)

        viewModel.fetchProfiles()

        assertTrue(viewModel.profilesLoadFailed)
        assertEquals("Unable to load profiles.", viewModel.profilesError)
        assertFalse(viewModel.isProfilesLoading)
    }

    @Test
    fun loadProfiles_launchesFetchProfilesAndCanRetryAfterFailure() = runTest {
        val profileRepo = FakeProfileRepository(listOf(UserProfile(id = "u1", name = "Alice")))
        var shouldFail = true
        val failingRepo = object : ProfileRepository by profileRepo {
            override suspend fun getAllProfiles(): List<UserProfile> {
                if (shouldFail) throw IllegalStateException("Database error")
                return profileRepo.getAllProfiles()
            }
        }
        val viewModel = AdminController(FakeCampsiteRepository(), failingRepo)

        viewModel.loadProfiles()

        assertTrue(viewModel.profilesLoadFailed)
        assertEquals("Unable to load profiles.", viewModel.profilesError)

        shouldFail = false
        viewModel.loadProfiles()

        assertFalse(viewModel.profilesLoadFailed)
        assertNull(viewModel.profilesError)
        assertEquals(1, viewModel.profiles.size)
        assertEquals("Alice", viewModel.profiles[0].name)
    }

    @Test
    fun fetchProfiles_keepsLoadingAndErrorStateSeparateFromCampsites() = runTest {
        val failingCampsiteRepo = object : CampsiteRepository by FakeCampsiteRepository() {
            override suspend fun getAllCampsites(): List<Campsite> {
                throw IllegalStateException("Campsite error")
            }
        }
        val profileRepo = FakeProfileRepository(listOf(UserProfile(id = "p1", name = "Alice")))
        val viewModel = AdminController(failingCampsiteRepo, profileRepo)

        // Campsite loading in init failed
        assertTrue(viewModel.loadFailed)
        assertEquals("Unable to load campsites.", viewModel.error)

        // Loading profiles should succeed and have clean profile state
        viewModel.fetchProfiles()

        assertFalse(viewModel.profilesLoadFailed)
        assertNull(viewModel.profilesError)
        assertFalse(viewModel.isProfilesLoading)
        assertEquals(1, viewModel.profiles.size)

        // Campsite state remains intact
        assertTrue(viewModel.loadFailed)
        assertEquals("Unable to load campsites.", viewModel.error)
    }

    @Test
    fun campsiteLoadingFailure_doesNotAffectProfileLoadingState() = runTest {
        val failingProfileRepo = object : ProfileRepository by FakeProfileRepository() {
            override suspend fun getAllProfiles(): List<UserProfile> {
                throw IllegalStateException("Profile error")
            }
        }
        val campsite = Campsite(id = "c1", name = "Pine Camp")
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite))
        val viewModel = AdminController(campsiteRepo, failingProfileRepo)

        // Campsite loaded successfully
        assertFalse(viewModel.loadFailed)
        assertFalse(viewModel.isLoading)
        assertEquals(1, viewModel.campsites.size)

        // Profile loading fails
        viewModel.fetchProfiles()

        assertTrue(viewModel.profilesLoadFailed)
        assertEquals("Unable to load profiles.", viewModel.profilesError)
        assertFalse(viewModel.isProfilesLoading)

        // Campsite state remains unaffected
        assertFalse(viewModel.loadFailed)
        assertFalse(viewModel.isLoading)
        assertEquals(1, viewModel.campsites.size)
    }

    @Test
    fun getProfile_returnsProfileWhenFoundAndNullWhenMissing() = runTest {
        val profiles = listOf(UserProfile(id = "p1", name = "Alice"))
        val viewModel = AdminController(FakeCampsiteRepository(), FakeProfileRepository(profiles))
        viewModel.fetchProfiles()

        val found = viewModel.getProfile("p1")
        assertEquals("Alice", found?.name)

        val missing = viewModel.getProfile("p2")
        assertNull(missing)
    }

    @Test
    fun getCampsitesForOwner_returnsOnlyActiveCampsitesForOwner() = runTest {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "o1", name = "Camp 1", removed = false),
            Campsite(id = "c2", ownerId = "o1", name = "Camp 2", removed = true),
            Campsite(id = "c3", ownerId = "o2", name = "Camp 3", removed = false),
        )
        val viewModel = AdminController(FakeCampsiteRepository(campsites), FakeProfileRepository())

        val ownedByO1 = viewModel.getCampsitesForOwner("o1")
        assertEquals(1, ownedByO1.size)
        assertEquals("Camp 1", ownedByO1[0].name)

        val ownedByO2 = viewModel.getCampsitesForOwner("o2")
        assertEquals(1, ownedByO2.size)
        assertEquals("Camp 3", ownedByO2[0].name)

        val ownedByO3 = viewModel.getCampsitesForOwner("o3")
        assertTrue(ownedByO3.isEmpty())
    }

    @Test
    fun fetchImages_withImagesInRepository_loadsImagesNewestFirst() = runBlocking {
        val olderImage = ImageAsset(
            id = "img-1",
            uploaderId = "user-1",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "camp-1",
            label = "Banff Spot",
            createdAt = 1000L,
        )
        val newerImage = ImageAsset(
            id = "img-2",
            uploaderId = "user-2",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "user-2",
            label = "Profile Photo",
            createdAt = 2000L,
        )
        val imageRepo = FakeImageRepository(listOf(olderImage, newerImage))
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = imageRepo,
        )

        viewModel.fetchImages()

        assertEquals(2, viewModel.images.size)
        assertEquals("img-2", viewModel.images[0].id)
        assertEquals("img-1", viewModel.images[1].id)
        assertFalse(viewModel.isImagesLoading)
        assertFalse(viewModel.imagesLoadFailed)
        assertNull(viewModel.imagesError)
    }

    @Test
    fun fetchImages_includesBothCampsiteAndProfileImages() = runBlocking {
        val campsiteImage = ImageAsset(
            id = "camp-img",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "camp-1",
            label = "Jasper Peak",
            createdAt = 500L,
        )
        val profileImage = ImageAsset(
            id = "profile-img",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "user-1",
            label = "Sam Patel",
            createdAt = 600L,
        )
        val imageRepo = FakeImageRepository(listOf(campsiteImage, profileImage))
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = imageRepo,
        )

        viewModel.fetchImages()

        assertEquals(2, viewModel.images.size)
        assertTrue(viewModel.images.any { it.ownerType == ImageAsset.OWNER_CAMPSITE && it.label == "Jasper Peak" })
        assertTrue(viewModel.images.any { it.ownerType == ImageAsset.OWNER_PROFILE && it.label == "Sam Patel" })
    }

    @Test
    fun fetchImages_whenRepositoryFails_setsLoadFailedAndError() = runBlocking {
        val failingRepo = object : ImageRepository by FakeImageRepository() {
            override suspend fun getAllImages(): List<ImageAsset> {
                throw IllegalStateException("Database error")
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = failingRepo,
        )

        viewModel.fetchImages()

        assertTrue(viewModel.imagesLoadFailed)
        assertEquals("Unable to load images.", viewModel.imagesError)
        assertFalse(viewModel.isImagesLoading)
        assertTrue(viewModel.images.isEmpty())
    }

    @Test
    fun loadImages_launchesFetchImagesAndCanRetryAfterFailure() = runBlocking {
        val image = ImageAsset(id = "img-1", createdAt = 100L)
        val fakeRepo = FakeImageRepository(listOf(image))
        var shouldFail = true
        val failingRepo = object : ImageRepository by fakeRepo {
            override suspend fun getAllImages(): List<ImageAsset> {
                if (shouldFail) throw IllegalStateException("Database error")
                return fakeRepo.getAllImages()
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = failingRepo,
        )

        viewModel.loadImages()

        assertTrue(viewModel.imagesLoadFailed)
        assertEquals("Unable to load images.", viewModel.imagesError)

        shouldFail = false
        viewModel.loadImages()

        assertFalse(viewModel.imagesLoadFailed)
        assertNull(viewModel.imagesError)
        assertEquals(1, viewModel.images.size)
        assertEquals("img-1", viewModel.images[0].id)
    }

    @Test
    fun fetchImages_keepsLoadingAndErrorStateSeparateFromCampsites() = runBlocking {
        val failingImageRepo = object : ImageRepository by FakeImageRepository() {
            override suspend fun getAllImages(): List<ImageAsset> {
                throw IllegalStateException("Image load error")
            }
        }
        val campsite = Campsite(id = "c1", name = "Camp 1")
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite))
        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = failingImageRepo,
        )

        // Campsites loaded successfully during init
        assertFalse(viewModel.loadFailed)
        assertFalse(viewModel.isLoading)
        assertEquals(1, viewModel.campsites.size)

        // Images fail to load
        viewModel.fetchImages()

        // Image error state is set
        assertTrue(viewModel.imagesLoadFailed)
        assertEquals("Unable to load images.", viewModel.imagesError)
        assertFalse(viewModel.isImagesLoading)

        // Campsite state remains unaffected
        assertFalse(viewModel.loadFailed)
        assertFalse(viewModel.isLoading)
        assertEquals(1, viewModel.campsites.size)
    }

    @Test
    fun getImage_returnsMatchingImageAssetOrNull() = runBlocking {
        val image = ImageAsset(id = "img-1", label = "Test Image")
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = FakeImageRepository(listOf(image)),
        )
        viewModel.fetchImages()

        assertEquals(image, viewModel.getImage("img-1"))
        assertNull(viewModel.getImage("non-existent"))
    }

    @Test
    fun fetchImages_resolvesCampsiteImageToCurrentCampsiteName() = runBlocking {
        val campsite = Campsite(id = "camp-1", name = "Sunset Point")
        val image = ImageAsset(
            id = "img-1",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "camp-1",
            label = "Old Label"
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(listOf(campsite)),
            profileRepository = FakeProfileRepository(),
            imageRepository = FakeImageRepository(listOf(image)),
        )

        viewModel.fetchImages()

        assertEquals("Sunset Point", viewModel.getImageOwnerName(image))
        assertEquals("Sunset Point", viewModel.imageOwnerNames[image.id])
    }

    @Test
    fun fetchImages_resolvesProfileImageToCurrentUserName() = runBlocking {
        val profile = UserProfile(id = "user-1", name = "Alice Smith")
        val image = ImageAsset(
            id = "img-1",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "user-1",
            label = "Old Label"
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(listOf(profile)),
            imageRepository = FakeImageRepository(listOf(image)),
        )

        viewModel.fetchImages()

        assertEquals("Alice Smith", viewModel.getImageOwnerName(image))
        assertEquals("Alice Smith", viewModel.imageOwnerNames[image.id])
    }

    @Test
    fun fetchImages_outdatedLabelDoesNotOverrideCurrentName() = runBlocking {
        val campsite = Campsite(id = "camp-1", name = "Current Camp Name")
        val profile = UserProfile(id = "user-1", name = "Current User Name")
        val campImage = ImageAsset(
            id = "img-c",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "camp-1",
            label = "Outdated Camp Label"
        )
        val profileImage = ImageAsset(
            id = "img-p",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "user-1",
            label = "Outdated Profile Label"
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(listOf(campsite)),
            profileRepository = FakeProfileRepository(listOf(profile)),
            imageRepository = FakeImageRepository(listOf(campImage, profileImage)),
        )

        viewModel.fetchImages()

        assertEquals("Current Camp Name", viewModel.getImageOwnerName(campImage))
        assertEquals("Current User Name", viewModel.getImageOwnerName(profileImage))
    }

    @Test
    fun fetchImages_whenOwnerMissing_fallsBackToImageLabel() = runBlocking {
        val campImage = ImageAsset(
            id = "img-c",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "missing-camp",
            label = "Saved Campsite Label"
        )
        val profileImage = ImageAsset(
            id = "img-p",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "missing-user",
            label = "Saved Profile Label"
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = FakeImageRepository(listOf(campImage, profileImage)),
        )

        viewModel.fetchImages()

        assertEquals("Saved Campsite Label", viewModel.getImageOwnerName(campImage))
        assertEquals("Saved Profile Label", viewModel.getImageOwnerName(profileImage))
    }

    @Test
    fun fetchImages_whenOwnerMissingAndLabelBlank_usesGenericFallback() = runBlocking {
        val campImage = ImageAsset(
            id = "img-c",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "missing-camp",
            label = ""
        )
        val profileImage = ImageAsset(
            id = "img-p",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "missing-user",
            label = "   "
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            imageRepository = FakeImageRepository(listOf(campImage, profileImage)),
        )

        viewModel.fetchImages()

        assertEquals("Campsite photo", viewModel.getImageOwnerName(campImage))
        assertEquals("Profile photo", viewModel.getImageOwnerName(profileImage))
    }

    @Test
    fun fetchImages_whenRepositoryLookupFails_handlesGracefullyWithoutFailingImageLoad() = runBlocking {
        val failingCampsiteRepo = object : CampsiteRepository by FakeCampsiteRepository() {
            override suspend fun getCampsite(id: String): Campsite? {
                throw IllegalStateException("Database lookup failure")
            }
        }
        val failingProfileRepo = object : ProfileRepository by FakeProfileRepository() {
            override suspend fun getProfile(id: String): UserProfile? {
                throw IllegalStateException("Network timeout")
            }
        }
        val campImage = ImageAsset(
            id = "img-c",
            ownerType = ImageAsset.OWNER_CAMPSITE,
            ownerId = "camp-1",
            label = "Fallback Camp Label"
        )
        val profileImage = ImageAsset(
            id = "img-p",
            ownerType = ImageAsset.OWNER_PROFILE,
            ownerId = "user-1",
            label = "Fallback Profile Label"
        )
        val viewModel = AdminController(
            campsiteRepository = failingCampsiteRepo,
            profileRepository = failingProfileRepo,
            imageRepository = FakeImageRepository(listOf(campImage, profileImage)),
        )

        viewModel.fetchImages()

        assertFalse(viewModel.imagesLoadFailed)
        assertNull(viewModel.imagesError)
        assertEquals(2, viewModel.images.size)
        assertEquals("Fallback Camp Label", viewModel.getImageOwnerName(campImage))
        assertEquals("Fallback Profile Label", viewModel.getImageOwnerName(profileImage))
    }

    @Test
    fun fetchMessageLogs_withEmptyRepository_returnsEmptyListWithoutError() = runBlocking {
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(),
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        assertTrue(viewModel.messageLogs.isEmpty())
        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
        assertFalse(viewModel.isMessageLogsLoading)
    }

    @Test
    fun fetchMessageLogs_withMultipleConversations_preservesOrderFromRepository() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", text = "Old message", createdAt = 1000L),
            Message(id = "m2", reservationId = "res-2", text = "Middle message", createdAt = 2000L),
            Message(id = "m3", reservationId = "res-3", text = "Newest message", createdAt = 3000L),
        )
        val reservations = listOf(
            Reservation(id = "res-1", campsiteName = "Camp 1"),
            Reservation(id = "res-2", campsiteName = "Camp 2"),
            Reservation(id = "res-3", campsiteName = "Camp 3"),
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(reservations),
        )

        viewModel.fetchMessageLogs()

        assertEquals(3, viewModel.messageLogs.size)
        // MessageRepository.getAllThreads() returns threads sorted newest conversation first (res-3, res-2, res-1)
        assertEquals(listOf("res-3", "res-2", "res-1"), viewModel.messageLogs.map { it.reservationId })
        assertEquals(listOf(3000L, 2000L, 1000L), viewModel.messageLogs.map { it.lastMessageTime })
    }

    @Test
    fun fetchMessageLogs_resolvesOwnerEntrantAndCampsiteCorrectly() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", senderId = "user1", text = "Hi", createdAt = 100L)
        )
        val reservations = listOf(
            Reservation(
                id = "res-1",
                ownerId = "owner1",
                userId = "user1",
                campsiteName = "Pine Ridge Camp"
            )
        )
        val profiles = listOf(
            UserProfile(id = "owner1", name = "Owen Owner"),
            UserProfile(id = "user1", name = "Emma Entrant")
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(profiles),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(reservations),
        )

        viewModel.fetchMessageLogs()

        val log = viewModel.messageLogs.single()
        assertEquals("res-1", log.reservationId)
        assertEquals("Pine Ridge Camp", log.campsiteName)
        assertEquals("Owen Owner", log.ownerName)
        assertEquals("Emma Entrant", log.entrantName)
        assertEquals(100L, log.lastMessageTime)
    }

    @Test
    fun fetchMessageLogs_preservesCompleteMessageHistoryForEachConversation() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", senderId = "user1", text = "Is firewood available?", createdAt = 100L),
            Message(id = "m2", reservationId = "res-1", senderId = "owner1", text = "Yes, stacked by the cabin.", createdAt = 200L),
            Message(id = "m3", reservationId = "res-1", senderId = "user1", text = "Great, thanks!", createdAt = 300L)
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        val log = viewModel.messageLogs.single()
        assertEquals(3, log.messages.size)
        assertEquals(listOf("m1", "m2", "m3"), log.messages.map { it.id })
        assertEquals(listOf("Is firewood available?", "Yes, stacked by the cabin.", "Great, thanks!"), log.messages.map { it.text })
        assertEquals(300L, log.lastMessageTime)
    }

    @Test
    fun fetchMessageLogs_whenReservationMissing_retainsConversationWithFallbackInfo() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "missing-res", text = "Hello", createdAt = 500L)
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        assertEquals(1, viewModel.messageLogs.size)
        val log = viewModel.messageLogs.single()
        assertEquals("missing-res", log.reservationId)
        assertEquals("Unknown campsite", log.campsiteName)
        assertEquals("Deleted user", log.ownerName)
        assertEquals("Deleted user", log.entrantName)
        assertEquals(1, log.messages.size)
    }

    @Test
    fun fetchMessageLogs_whenProfileMissingOrDeleted_showsDeletedUser() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", text = "Hello", createdAt = 500L)
        )
        val reservations = listOf(
            Reservation(
                id = "res-1",
                ownerId = "deleted-owner",
                userId = "deleted-entrant",
                campsiteName = "Quiet Lake"
            )
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(reservations),
        )

        viewModel.fetchMessageLogs()

        val log = viewModel.messageLogs.single()
        assertEquals("Quiet Lake", log.campsiteName)
        assertEquals("Deleted user", log.ownerName)
        assertEquals("Deleted user", log.entrantName)
    }

    @Test
    fun fetchMessageLogs_whenProfileLookupFails_gracefullyFallsBackToDeletedUser() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", text = "Hello", createdAt = 500L)
        )
        val reservations = listOf(
            Reservation(id = "res-1", ownerId = "owner1", userId = "user1", campsiteName = "Mountain Peak")
        )
        val failingProfileRepo = object : ProfileRepository by FakeProfileRepository() {
            override suspend fun getProfile(id: String): UserProfile? {
                throw IllegalStateException("Profile network failure")
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = failingProfileRepo,
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(reservations),
        )

        viewModel.fetchMessageLogs()

        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
        val log = viewModel.messageLogs.single()
        assertEquals("Mountain Peak", log.campsiteName)
        assertEquals("Deleted user", log.ownerName)
        assertEquals("Deleted user", log.entrantName)
    }

    @Test
    fun fetchMessageLogs_unsortedMessages_areDisplayedOldestFirst() = runBlocking {
        val rawMessages = listOf(
            Message(id = "m3", reservationId = "res-1", text = "Latest", createdAt = 300L),
            Message(id = "m1", reservationId = "res-1", text = "Oldest", createdAt = 100L),
            Message(id = "m2", reservationId = "res-1", text = "Middle", createdAt = 200L),
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(rawMessages),
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        val log = viewModel.messageLogs.single()
        assertEquals(listOf("m1", "m2", "m3"), log.messages.map { it.id })
        assertEquals(300L, log.lastMessageTime)
    }

    @Test
    fun fetchMessageLogs_unorderedConversations_areSortedNewestFirstWithDeterministicTieBreaker() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-old", text = "1", createdAt = 1000L),
            Message(id = "m2", reservationId = "res-new", text = "2", createdAt = 5000L),
            Message(id = "m3", reservationId = "res-tie-2", text = "3", createdAt = 3000L),
            Message(id = "m4", reservationId = "res-tie-1", text = "4", createdAt = 3000L),
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        val ids = viewModel.messageLogs.map { it.reservationId }
        assertEquals(listOf("res-new", "res-tie-1", "res-tie-2", "res-old"), ids)
    }

    @Test
    fun fetchMessageLogs_olderConcurrentRequestCannotOverwriteNewerCompletedRequest() = runTest {
        val slowGate = CompletableDeferred<Unit>()
        val slowMessage = Message(id = "m1", reservationId = "res-slow", text = "Slow", createdAt = 100L)
        val fastMessage = Message(id = "m2", reservationId = "res-fast", text = "Fast", createdAt = 200L)

        var callCount = 0
        val controlledRepo = object : MessageRepository by FakeMessageRepository() {
            override suspend fun getAllThreads(): List<List<Message>> {
                callCount++
                if (callCount == 1) {
                    slowGate.await()
                    return listOf(listOf(slowMessage))
                }
                return listOf(listOf(fastMessage))
            }
        }

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = controlledRepo,
            reservationRepository = FakeReservationRepository(),
        )

        val job1 = launch(Dispatchers.Unconfined) { viewModel.fetchMessageLogs() }
        val job2 = launch(Dispatchers.Unconfined) { viewModel.fetchMessageLogs() }
        job2.join()

        assertEquals(1, viewModel.messageLogs.size)
        assertEquals("res-fast", viewModel.messageLogs.single().reservationId)
        assertFalse(viewModel.isMessageLogsLoading)

        slowGate.complete(Unit)
        job1.join()

        assertEquals(1, viewModel.messageLogs.size)
        assertEquals("res-fast", viewModel.messageLogs.single().reservationId)
        assertFalse(viewModel.isMessageLogsLoading)
        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
    }

    @Test
    fun fetchMessageLogs_loadingAndErrorStateBelongsToLatestRequest() = runTest {
        val slowGate = CompletableDeferred<Unit>()
        val fastMessage = Message(id = "m1", reservationId = "res-fast", text = "Fast", createdAt = 200L)

        var callCount = 0
        val controlledRepo = object : MessageRepository by FakeMessageRepository() {
            override suspend fun getAllThreads(): List<List<Message>> {
                callCount++
                if (callCount == 1) {
                    slowGate.await()
                    throw IllegalStateException("Slow request failed")
                }
                return listOf(listOf(fastMessage))
            }
        }

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = controlledRepo,
            reservationRepository = FakeReservationRepository(),
        )

        val job1 = launch(Dispatchers.Unconfined) { viewModel.fetchMessageLogs() }
        val job2 = launch(Dispatchers.Unconfined) { viewModel.fetchMessageLogs() }
        job2.join()

        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
        assertEquals(1, viewModel.messageLogs.size)

        slowGate.complete(Unit)
        job1.join()

        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
        assertFalse(viewModel.isMessageLogsLoading)
        assertEquals(1, viewModel.messageLogs.size)
        assertEquals("res-fast", viewModel.messageLogs.single().reservationId)
    }

    @Test
    fun fetchMessageLogs_olderRequestCannotClearLoadingStateOfNewerRequest() = runTest {
        val slowGate1 = CompletableDeferred<Unit>()
        val slowGate2 = CompletableDeferred<Unit>()
        val message1 = Message(id = "m1", reservationId = "res-1", text = "M1", createdAt = 100L)
        val message2 = Message(id = "m2", reservationId = "res-2", text = "M2", createdAt = 200L)

        var callCount = 0
        val controlledRepo = object : MessageRepository by FakeMessageRepository() {
            override suspend fun getAllThreads(): List<List<Message>> {
                callCount++
                if (callCount == 1) {
                    slowGate1.await()
                    return listOf(listOf(message1))
                } else {
                    slowGate2.await()
                    return listOf(listOf(message2))
                }
            }
        }

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = controlledRepo,
            reservationRepository = FakeReservationRepository(),
        )

        val job1 = launch(Dispatchers.Unconfined) { viewModel.fetchMessageLogs() }
        val job2 = launch(Dispatchers.Unconfined) { viewModel.fetchMessageLogs() }

        assertTrue(viewModel.isMessageLogsLoading)

        slowGate1.complete(Unit)
        job1.join()

        assertTrue(viewModel.isMessageLogsLoading)

        slowGate2.complete(Unit)
        job2.join()

        assertFalse(viewModel.isMessageLogsLoading)
        assertEquals(1, viewModel.messageLogs.size)
        assertEquals("res-2", viewModel.messageLogs.single().reservationId)
    }

    @Test
    fun fetchMessageLogs_temporaryReservationLookupFailure_reportedAndSucceedsOnRetry() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", text = "Hello", createdAt = 500L)
        )
        val reservation = Reservation(id = "res-1", campsiteName = "Pine Ridge", ownerId = "o1", userId = "u1")
        var shouldFail = true
        val fakeReservationRepo = FakeReservationRepository(listOf(reservation))
        val failingReservationRepo = object : ReservationRepository by fakeReservationRepo {
            override suspend fun getReservation(id: String): Reservation? {
                if (shouldFail) {
                    throw IllegalStateException("Reservation database failure")
                }
                return fakeReservationRepo.getReservation(id)
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = failingReservationRepo,
        )

        viewModel.fetchMessageLogs()

        assertTrue(viewModel.messageLogsLoadFailed)
        assertEquals("Unable to load message logs.", viewModel.messageLogsError)
        assertFalse(viewModel.isMessageLogsLoading)
        assertTrue(viewModel.messageLogs.isEmpty())

        // Retry after failure
        shouldFail = false
        viewModel.fetchMessageLogs()

        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
        assertEquals(1, viewModel.messageLogs.size)
        val log = viewModel.messageLogs.single()
        assertEquals("res-1", log.reservationId)
        assertEquals("Pine Ridge", log.campsiteName)
    }

    @Test
    fun fetchMessageLogs_whenMessageRepositoryFails_setsLoadFailedAndError() = runBlocking {
        val failingMsgRepo = object : MessageRepository by FakeMessageRepository() {
            override suspend fun getAllThreads(): List<List<Message>> {
                throw IllegalStateException("Message repository error")
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = failingMsgRepo,
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        assertTrue(viewModel.messageLogsLoadFailed)
        assertEquals("Unable to load message logs.", viewModel.messageLogsError)
        assertFalse(viewModel.isMessageLogsLoading)
        assertTrue(viewModel.messageLogs.isEmpty())
    }

    @Test
    fun loadMessageLogs_launchesFetchMessageLogsAndCanRetryAfterFailure() = runBlocking {
        val message = Message(id = "m1", reservationId = "res-1", text = "Hi", createdAt = 100L)
        val fakeRepo = FakeMessageRepository(listOf(message))
        var shouldFail = true
        val failingRepo = object : MessageRepository by fakeRepo {
            override suspend fun getAllThreads(): List<List<Message>> {
                if (shouldFail) throw IllegalStateException("Database error")
                return fakeRepo.getAllThreads()
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = failingRepo,
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.loadMessageLogs()

        assertTrue(viewModel.messageLogsLoadFailed)
        assertEquals("Unable to load message logs.", viewModel.messageLogsError)

        shouldFail = false
        viewModel.loadMessageLogs()

        assertFalse(viewModel.messageLogsLoadFailed)
        assertNull(viewModel.messageLogsError)
        assertEquals(1, viewModel.messageLogs.size)
        assertEquals("res-1", viewModel.messageLogs.single().reservationId)
    }

    @Test
    fun fetchMessageLogs_keepsLoadingAndErrorStateSeparateFromCampsites() = runBlocking {
        val failingMsgRepo = object : MessageRepository by FakeMessageRepository() {
            override suspend fun getAllThreads(): List<List<Message>> {
                throw IllegalStateException("Message failure")
            }
        }
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = failingMsgRepo,
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        assertTrue(viewModel.messageLogsLoadFailed)
        assertEquals("Unable to load message logs.", viewModel.messageLogsError)
        assertFalse(viewModel.loadFailed)
        assertNull(viewModel.error)
    }

    @Test
    fun getConversation_returnsMatchingConversationOrNull() = runBlocking {
        val messages = listOf(
            Message(id = "m1", reservationId = "res-1", text = "Hello", createdAt = 100L)
        )
        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = FakeProfileRepository(),
            messageRepository = FakeMessageRepository(messages),
            reservationRepository = FakeReservationRepository(),
        )

        viewModel.fetchMessageLogs()

        val found = viewModel.getConversation("res-1")
        val missing = viewModel.getConversation("missing-res")

        assertEquals("res-1", found?.reservationId)
        assertNull(missing)
    }

    private val logTime = 1_806_657_300_000L
    private val logMinute = 60_000L

    private val logProfiles = listOf(
        UserProfile(id = "seed-owner-priya", name = "Priya Sharma"),
        UserProfile(id = "seed-owner-daniel", name = "Daniel Okafor"),
        UserProfile(id = "seed-entrant-sam", name = "Sam Patel"),
        UserProfile(id = "user-alex", name = "Alex Chen"),
        UserProfile(id = "user-kim", name = "Kim Lee"),
    )

    private val logCampsites = listOf(
        Campsite(id = "hinton-ridge", ownerId = "seed-owner-priya", name = "Hinton Ridge Campground"),
        Campsite(id = "bow-river", ownerId = "seed-owner-daniel", name = "Bow River Sites"),
        Campsite(id = "maligne-lake", ownerId = "seed-owner-priya", name = "Maligne Lake Camp", removed = true),
    )

    private val logLotteries = listOf(
        Lottery(id = "lottery-banff", ownerId = "seed-owner-daniel", campsiteIds = listOf("bow-river")),
        Lottery(id = "lottery-hinton", ownerId = "seed-owner-priya", campsiteIds = listOf("hinton-ridge", "maligne-lake")),
    )

    private fun drawNotice(userId: String, type: NotificationType, lotteryId: String = "lottery-banff") = Notification(
        id = "draw_${lotteryId}_$userId",
        recipientId = userId,
        senderId = "system",
        lotteryId = lotteryId,
        campsiteId = if (lotteryId == "lottery-banff") "bow-river" else null,
        type = type,
        message = if (type == NotificationType.WON) {
            "You won a spot at Bow River Sites. Reserve your nights before May 10, 2027."
        } else {
            "You weren't selected for Bow River Sites this time."
        },
        createdAt = logTime,
    )

    private fun ownerBroadcast(userId: String) = Notification(
        id = "broadcast_batch-1_$userId",
        recipientId = userId,
        senderId = "seed-owner-priya",
        lotteryId = "lottery-hinton",
        type = NotificationType.OWNER_BROADCAST,
        message = "Hinton Ridge Campground: Bring bear spray.",
        batchId = "batch-1",
        createdAt = logTime + logMinute,
    )

    private val rejection = Notification(
        id = "rejected_res-20431",
        recipientId = "seed-entrant-sam",
        senderId = "seed-owner-daniel",
        campsiteId = "bow-river",
        reservationId = "res-20431",
        type = NotificationType.RESERVATION_REJECTED,
        message = "Bow River Sites: 2027-06-01 to 2027-06-04. Reason: Fire warning",
        createdAt = logTime + 2 * logMinute,
    )

    private fun logController(
        notifications: NotificationRepository = FakeNotificationRepository(),
        campsites: CampsiteRepository = FakeCampsiteRepository(logCampsites),
    ) = AdminController(
        campsiteRepository = campsites,
        profileRepository = FakeProfileRepository(logProfiles),
        notificationRepository = notifications,
        lotteryRepository = FakeLotteryRepository(logLotteries),
        formatTime = { messageTime(it, ZoneOffset.UTC) },
    )

    @Test
    fun fetchNotificationLog_drawBroadcastAndReservation_listsRowsNewestFirstWithDisplayValues() = runBlocking {
        val notifications = FakeNotificationRepository(
            listOf(
                drawNotice("seed-entrant-sam", NotificationType.WON),
                drawNotice("user-alex", NotificationType.WON),
                drawNotice("user-kim", NotificationType.NOT_SELECTED),
                ownerBroadcast("seed-entrant-sam"),
                ownerBroadcast("user-alex"),
                rejection,
            ),
        )
        val viewModel = logController(notifications)

        viewModel.fetchNotificationLog()

        val rows = viewModel.notificationLog
        assertEquals(
            listOf("Reservation rejected", "Owner message", "Not selected", "Won"),
            rows.map { it.typeLabel },
        )
        assertEquals(listOf("Daniel Okafor", "Priya Sharma", "System", "System"), rows.map { it.senderName })
        assertEquals(listOf("Sam Patel", "Waiting list", "Kim Lee", "2 entrants"), rows.map { it.recipientLabel })
        assertEquals(
            listOf(
                "Bow River Sites",
                "Hinton Ridge Campground, Maligne Lake Camp",
                "Bow River Sites",
                "Bow River Sites",
            ),
            rows.map { it.campsiteLabel },
        )
        assertEquals("Bow River Sites: 2027-06-01 to 2027-06-04. Reason: Fire warning", rows[0].text)
        assertEquals("Hinton Ridge Campground: Bring bear spray.", rows[1].text)
        assertEquals("Apr 2 · 9:15 AM", rows[2].time)
        assertEquals("Apr 2 · 9:17 AM", rows[0].time)
        assertFalse(viewModel.notificationLogLoadFailed)
        assertNull(viewModel.notificationLogError)
        assertFalse(viewModel.isNotificationLogLoading)
    }

    @Test
    fun fetchNotificationLog_senderAndRecipientLabels_useSystemNamesCountsAndWaitingList() = runBlocking {
        val notifications = FakeNotificationRepository(
            listOf(
                drawNotice("seed-entrant-sam", NotificationType.NOT_SELECTED),
                drawNotice("user-alex", NotificationType.WON),
                drawNotice("user-kim", NotificationType.WON),
                drawNotice("seed-entrant-sam", NotificationType.WON, lotteryId = "lottery-hinton"),
                ownerBroadcast("user-kim"),
                ownerBroadcast("user-alex"),
                ownerBroadcast("seed-entrant-sam"),
                ownerBroadcast("user-gone"),
            ),
        )
        val viewModel = logController(notifications)

        viewModel.fetchNotificationLog()

        val byKey = viewModel.notificationLog.associateBy { it.key }
        assertEquals("System", byKey.getValue("draw:lottery-banff:NOT_SELECTED").senderName)
        assertEquals("Sam Patel", byKey.getValue("draw:lottery-banff:NOT_SELECTED").recipientLabel)
        assertEquals("2 entrants", byKey.getValue("draw:lottery-banff:WON").recipientLabel)
        assertEquals("Sam Patel", byKey.getValue("draw:lottery-hinton:WON").recipientLabel)
        assertEquals("Waiting list", byKey.getValue("batch:batch-1").recipientLabel)
        assertEquals(4, byKey.getValue("batch:batch-1").entry.recipientCount)
        assertEquals("Priya Sharma", byKey.getValue("batch:batch-1").senderName)
    }

    @Test
    fun fetchNotificationLog_deletedSender_showsDeletedUser() = runBlocking {
        val notifications = FakeNotificationRepository(listOf(rejection.copy(senderId = "user-gone")))
        val viewModel = logController(notifications)

        viewModel.fetchNotificationLog()

        assertEquals("Deleted user", viewModel.notificationLog.single().senderName)
    }

    @Test
    fun fetchNotificationLog_removedCampsiteAndMultiCampsiteLottery_showCampsiteNames() = runBlocking {
        val notifications = FakeNotificationRepository(
            listOf(
                rejection.copy(id = "cancelled_res-19882", campsiteId = "maligne-lake", senderId = "system"),
                drawNotice("user-kim", NotificationType.NOT_SELECTED, lotteryId = "lottery-hinton"),
            ),
        )
        val viewModel = logController(notifications)

        viewModel.fetchNotificationLog()

        val byKey = viewModel.notificationLog.associateBy { it.key }
        assertEquals("Maligne Lake Camp", byKey.getValue("notification:cancelled_res-19882").campsiteLabel)
        assertEquals(
            "Hinton Ridge Campground, Maligne Lake Camp",
            byKey.getValue("draw:lottery-hinton:NOT_SELECTED").campsiteLabel,
        )
    }

    @Test
    fun fetchNotificationLog_noCampsiteOrLottery_hasNoCampsiteLabel() = runBlocking {
        val notifications = FakeNotificationRepository(
            listOf(rejection.copy(campsiteId = null, type = NotificationType.NEW_MESSAGE, id = "message_m1")),
        )
        val viewModel = logController(notifications)

        viewModel.fetchNotificationLog()

        assertNull(viewModel.notificationLog.single().campsiteLabel)
    }

    @Test
    fun fetchNotificationLog_loadsEachCampsiteOnce() = runBlocking {
        val loaded = mutableListOf<String>()
        val countingCampsites = object : CampsiteRepository by FakeCampsiteRepository(logCampsites) {
            override suspend fun getCampsite(id: String): Campsite? {
                loaded.add(id)
                return logCampsites.firstOrNull { it.id == id }
            }
        }
        val notifications = FakeNotificationRepository(
            listOf(
                drawNotice("seed-entrant-sam", NotificationType.WON),
                drawNotice("user-kim", NotificationType.NOT_SELECTED),
                rejection,
                ownerBroadcast("user-alex"),
            ),
        )
        val viewModel = logController(notifications, countingCampsites)

        viewModel.fetchNotificationLog()

        assertEquals(loaded.distinct(), loaded)
        assertEquals(setOf("bow-river", "hinton-ridge", "maligne-lake"), loaded.toSet())
    }

    @Test
    fun fetchNotificationLog_noNotifications_isEmptyWithoutError() = runBlocking {
        val viewModel = logController()

        viewModel.fetchNotificationLog()

        assertTrue(viewModel.notificationLog.isEmpty())
        assertFalse(viewModel.notificationLogLoadFailed)
        assertNull(viewModel.notificationLogError)
        assertFalse(viewModel.isNotificationLogLoading)
    }

    @Test
    fun fetchNotificationLog_whenRepositoryFails_setsLoadFailedAndError() = runBlocking {
        val failing = object : NotificationRepository by FakeNotificationRepository() {
            override suspend fun getAllNotifications(): List<Notification> {
                throw IllegalStateException("Permission denied")
            }
        }
        val viewModel = logController(failing)

        viewModel.fetchNotificationLog()

        assertTrue(viewModel.notificationLogLoadFailed)
        assertEquals("Unable to load notification log.", viewModel.notificationLogError)
        assertFalse(viewModel.isNotificationLogLoading)
        assertTrue(viewModel.notificationLog.isEmpty())
        assertFalse(viewModel.loadFailed)
    }

    @Test
    fun loadNotificationLog_canRetryAfterFailure() = runBlocking {
        val fake = FakeNotificationRepository(listOf(rejection))
        var shouldFail = true
        val flaky = object : NotificationRepository by fake {
            override suspend fun getAllNotifications(): List<Notification> {
                if (shouldFail) throw IllegalStateException("Offline")
                return fake.getAllNotifications()
            }
        }
        val viewModel = logController(flaky)

        viewModel.loadNotificationLog()
        assertTrue(viewModel.notificationLogLoadFailed)

        shouldFail = false
        viewModel.loadNotificationLog()

        assertFalse(viewModel.notificationLogLoadFailed)
        assertNull(viewModel.notificationLogError)
        assertEquals(listOf("notification:rejected_res-20431"), viewModel.notificationLog.map { it.key })
    }

    private fun createDeletionService(
        profileRepo: ProfileRepository = FakeProfileRepository(),
        campsiteRepo: CampsiteRepository = FakeCampsiteRepository(),
        lotteryRepo: LotteryRepository = FakeLotteryRepository(),
        reservationRepo: ReservationRepository = FakeReservationRepository(),
        imageRepo: ImageRepository = FakeImageRepository(),
        notificationRepo: NotificationRepository = FakeNotificationRepository(),
    ): DeletionService {
        val notificationService = NotificationService(
            notificationRepo, campsiteRepo, profileRepo, lotteryRepo,
        )
        return DeletionService(
            profileRepo, campsiteRepo, lotteryRepo, reservationRepo, imageRepo, notificationService,
        )
    }

    @Test
    fun fetchRemoveCampsite_successfulRemoval_callsDeletionServiceAndRemovesFromAdminList() = runBlocking {
        val campsite1 = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
        val campsite2 = Campsite(id = "c2", ownerId = "o2", name = "Camp Two")
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite1, campsite2))
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        assertEquals(2, viewModel.campsites.size)

        viewModel.fetchRemoveCampsite(campsite1)

        assertFalse(viewModel.isRemoving)
        assertTrue(viewModel.removeSuccess)
        assertFalse(viewModel.removeFailed)
        assertNull(viewModel.removeError)

        // Removed campsite disappears from the admin list
        assertEquals(1, viewModel.campsites.size)
        assertEquals("c2", viewModel.campsites.single().id)

        // Campsite is marked removed in the repository
        assertTrue(campsiteRepo.getCampsite("c1")?.removed == true)
    }

    @Test
    fun removeCampsite_viaViewModelScope_successfullyRemovesCampsite() = runBlocking {
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite))
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        assertEquals(1, viewModel.campsites.size)

        viewModel.removeCampsite(campsite)

        assertFalse(viewModel.isRemoving)
        assertTrue(viewModel.removeSuccess)
        assertFalse(viewModel.removeFailed)
        assertNull(viewModel.removeError)
        assertTrue(viewModel.campsites.isEmpty())
    }

    @Test
    fun fetchRemoveCampsite_whenServiceFails_exposesErrorAndLeavesOperationRetryable() = runBlocking {
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
        val fakeRepo = FakeCampsiteRepository(listOf(campsite))
        var shouldFail = true
        val failingCampsiteRepo = object : CampsiteRepository by fakeRepo {
            override suspend fun removeCampsite(id: String) {
                if (shouldFail) {
                    throw IllegalStateException("Database write failed")
                }
                fakeRepo.removeCampsite(id)
            }
        }
        val deletionService = createDeletionService(campsiteRepo = failingCampsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = failingCampsiteRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        // First attempt fails
        viewModel.fetchRemoveCampsite(campsite)

        assertFalse(viewModel.isRemoving)
        assertFalse(viewModel.removeSuccess)
        assertTrue(viewModel.removeFailed)
        assertEquals("Unable to remove campsite.", viewModel.removeError)
        assertEquals(1, viewModel.campsites.size)

        // Operation is retryable: retry succeeds
        shouldFail = false
        viewModel.fetchRemoveCampsite(campsite)

        assertFalse(viewModel.isRemoving)
        assertTrue(viewModel.removeSuccess)
        assertFalse(viewModel.removeFailed)
        assertNull(viewModel.removeError)
        assertTrue(viewModel.campsites.isEmpty())
    }

    @Test
    fun fetchRemoveCampsite_duplicateRemovalRequestsArePrevented() = runTest {
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
        val fakeRepo = FakeCampsiteRepository(listOf(campsite))
        val gate = CompletableDeferred<Unit>()
        var removeCalls = 0
        val slowRepo = object : CampsiteRepository by fakeRepo {
            override suspend fun removeCampsite(id: String) {
                removeCalls++
                gate.await()
                fakeRepo.removeCampsite(id)
            }
        }
        val deletionService = createDeletionService(campsiteRepo = slowRepo)

        val viewModel = AdminController(
            campsiteRepository = slowRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        // Start request 1 (suspends at gate.await())
        val job1 = launch(Dispatchers.Unconfined) { viewModel.fetchRemoveCampsite(campsite) }

        assertTrue(viewModel.isRemoving)

        // Attempt duplicate request 2 while request 1 is running
        val job2 = launch(Dispatchers.Unconfined) { viewModel.fetchRemoveCampsite(campsite) }
        job2.join()

        // Resume request 1
        gate.complete(Unit)
        job1.join()

        assertEquals(1, removeCalls)
        assertFalse(viewModel.isRemoving)
        assertTrue(viewModel.removeSuccess)
        assertTrue(viewModel.campsites.isEmpty())
    }

    @Test
    fun removeCampsite_multipleCallsBeforeFirstCoroutineExecutes_preventDuplicates() = runTest {
        val standardDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(standardDispatcher)
        try {
            val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
            val fakeRepo = FakeCampsiteRepository(listOf(campsite))
            var removeCalls = 0
            val trackingRepo = object : CampsiteRepository by fakeRepo {
                override suspend fun removeCampsite(id: String) {
                    removeCalls++
                    fakeRepo.removeCampsite(id)
                }
            }
            val deletionService = createDeletionService(campsiteRepo = trackingRepo)
            val viewModel = AdminController(
                campsiteRepository = trackingRepo,
                profileRepository = FakeProfileRepository(),
                deletionService = deletionService,
            )

            // Launch two calls before any queued coroutine on Main has executed
            viewModel.removeCampsite(campsite)
            viewModel.removeCampsite(campsite)
            assertTrue(viewModel.isRemoving)

            testScheduler.advanceUntilIdle()

            assertEquals(1, removeCalls)
            assertFalse(viewModel.isRemoving)
            assertTrue(viewModel.removeSuccess)
            assertTrue(viewModel.campsites.isEmpty())
        } finally {
            Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        }
    }

    @Test
    fun fetchRemoveCampsite_missingOrAlreadyRemovedCampsite_isNotRemovedAgain() = runBlocking {
        val removedCampsite = Campsite(id = "c-removed", ownerId = "o1", name = "Old Camp", removed = true)
        val fakeRepo = FakeCampsiteRepository(listOf(removedCampsite))
        var serviceCallCount = 0
        val trackingRepo = object : CampsiteRepository by fakeRepo {
            override suspend fun removeCampsite(id: String) {
                serviceCallCount++
                fakeRepo.removeCampsite(id)
            }
        }
        val deletionService = createDeletionService(campsiteRepo = trackingRepo)

        val viewModel = AdminController(
            campsiteRepository = trackingRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        // Target is missing from repository
        val missingCampsite = Campsite(id = "non-existent", ownerId = "o1", name = "Ghost")
        viewModel.fetchRemoveCampsite(missingCampsite)

        assertEquals(0, serviceCallCount)
        assertFalse(viewModel.isRemoving)
        assertFalse(viewModel.removeSuccess)
        assertTrue(viewModel.removeFailed)
        assertEquals("Unable to remove campsite.", viewModel.removeError)

        // Target is already marked removed
        viewModel.fetchRemoveCampsite(removedCampsite)

        assertEquals(0, serviceCallCount)
        assertFalse(viewModel.isRemoving)
        assertFalse(viewModel.removeSuccess)
        assertTrue(viewModel.removeFailed)
        assertEquals("Unable to remove campsite.", viewModel.removeError)
    }

    @Test
    fun fetchRemoveCampsite_propagatesCancellationException() = runBlocking {
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
        val fakeRepo = FakeCampsiteRepository(listOf(campsite))
        val cancellingRepo = object : CampsiteRepository by fakeRepo {
            override suspend fun removeCampsite(id: String) {
                throw CancellationException("Removal cancelled")
            }
        }
        val deletionService = createDeletionService(campsiteRepo = cancellingRepo)

        val viewModel = AdminController(
            campsiteRepository = cancellingRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        var thrownException: CancellationException? = null
        try {
            viewModel.fetchRemoveCampsite(campsite)
        } catch (e: CancellationException) {
            thrownException = e
        }

        assertEquals("Removal cancelled", thrownException?.message)
        assertFalse(viewModel.isRemoving)
        assertFalse(viewModel.removeSuccess)
    }

    @Test
    fun fetchRemoveCampsite_preservesDeletionServiceCascadeBehavior() = runBlocking {
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One", imageId = "img-c1")
        val reservation = Reservation(
            id = "res-1",
            campsiteId = "c1",
            ownerId = "o1",
            userId = "u1",
            checkIn = "2027-06-01",
            checkOut = "2027-06-03",
        )
        val image = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Camp Photo", 1000L,
        ).copy(id = "img-c1")

        val campsiteRepo = FakeCampsiteRepository(listOf(campsite))
        val resRepo = FakeReservationRepository(listOf(reservation))
        val imageRepo = FakeImageRepository(listOf(image))
        val deletionService = createDeletionService(
            campsiteRepo = campsiteRepo,
            reservationRepo = resRepo,
            imageRepo = imageRepo,
        )

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService,
        )

        viewModel.fetchRemoveCampsite(campsite, today = LocalDate.of(2027, 5, 1))

        assertTrue(viewModel.removeSuccess)
        // Active reservation cancelled
        assertEquals(ReservationStatus.CANCELLED, resRepo.getReservation("res-1")?.status)
        // Image deleted
        assertNull(imageRepo.getImage("img-c1"))
        // Campsite marked removed in repo
        assertTrue(campsiteRepo.getCampsite("c1")?.removed == true)
        // Campsite removed from controller list
        assertTrue(viewModel.campsites.isEmpty())
    }

    @Test
    fun fetchRemoveImage_successfulRemoval_updatesImagesListAndOwnerNames() = runBlocking {
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Mountain View", imageId = "img-1")
        val img1 = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Mountain View", 1000L,
        ).copy(id = "img-1")
        val img2 = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o2", ImageAsset.OWNER_PROFILE, "u2", "Bob", 2000L,
        ).copy(id = "img-2")

        val imageRepo = FakeImageRepository(listOf(img1, img2))
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite), imageRepo)
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = imageRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(listOf(UserProfile(id = "u2", name = "Bob", imageId = "img-2"))),
            imageRepository = imageRepo,
            deletionService = deletionService,
        )
        viewModel.fetchImages()
        assertEquals(listOf("img-2", "img-1"), viewModel.images.map { it.id })

        viewModel.fetchRemoveImage(img1)

        assertFalse(viewModel.isRemovingImage)
        assertTrue(viewModel.removeImageSuccess)
        assertFalse(viewModel.removeImageFailed)
        assertNull(viewModel.removeImageError)
        assertNull(imageRepo.getImage("img-1"))
        assertNull(campsiteRepo.getCampsite("c1")?.imageId)
        assertEquals(listOf("img-2"), viewModel.images.map { it.id })
        assertEquals("Photo", viewModel.getImageOwnerName("img-1"))
    }

    @Test
    fun fetchRemoveImage_missingOrBlankId_setsErrorWithoutCallingService() = runBlocking {
        val imageRepo = FakeImageRepository()
        val campsiteRepo = FakeCampsiteRepository(images = imageRepo)
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = imageRepo)
        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = imageRepo,
            deletionService = deletionService,
        )

        viewModel.fetchRemoveImage(ImageAsset(id = ""))
        assertFalse(viewModel.removeImageSuccess)
        assertTrue(viewModel.removeImageFailed)
        assertEquals("Unable to remove image.", viewModel.removeImageError)

        viewModel.fetchRemoveImage(ImageAsset(id = "non-existent"))
        assertFalse(viewModel.removeImageSuccess)
        assertTrue(viewModel.removeImageFailed)
        assertEquals("Unable to remove image.", viewModel.removeImageError)
        assertTrue(imageRepo.deletedIds.isEmpty())
    }

    @Test
    fun fetchRemoveImage_whenRemovalFails_exposesErrorAndPermitsRetry() = runBlocking {
        val img = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Camp", 1000L,
        ).copy(id = "img-1")
        val baseRepo = FakeImageRepository(listOf(img))
        var shouldFail = true
        val failingRepo = object : ImageRepository by baseRepo {
            override suspend fun deleteImage(id: String) {
                if (shouldFail) throw IllegalStateException("Firestore error")
                baseRepo.deleteImage(id)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(images = failingRepo)
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = failingRepo)
        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = failingRepo,
            deletionService = deletionService,
        )
        viewModel.fetchImages()

        viewModel.fetchRemoveImage(img)

        assertFalse(viewModel.isRemovingImage)
        assertFalse(viewModel.removeImageSuccess)
        assertTrue(viewModel.removeImageFailed)
        assertEquals("Unable to remove image.", viewModel.removeImageError)
        assertEquals(1, viewModel.images.size)

        shouldFail = false
        viewModel.fetchRemoveImage(img)

        assertFalse(viewModel.isRemovingImage)
        assertTrue(viewModel.removeImageSuccess)
        assertFalse(viewModel.removeImageFailed)
        assertNull(viewModel.removeImageError)
        assertTrue(viewModel.images.isEmpty())
    }

    @Test
    fun fetchRemoveImage_duplicateRemovalRequestsArePrevented() = runTest {
        val img = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Camp", 1000L,
        ).copy(id = "img-1")
        val baseRepo = FakeImageRepository(listOf(img))
        val gate = CompletableDeferred<Unit>()
        var deleteCalls = 0
        val slowRepo = object : ImageRepository by baseRepo {
            override suspend fun deleteImage(id: String) {
                deleteCalls++
                gate.await()
                baseRepo.deleteImage(id)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(images = slowRepo)
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = slowRepo)
        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = slowRepo,
            deletionService = deletionService,
        )
        viewModel.fetchImages()

        val job1 = launch(Dispatchers.Unconfined) { viewModel.fetchRemoveImage(img) }
        assertTrue(viewModel.isRemovingImage)

        val job2 = launch(Dispatchers.Unconfined) { viewModel.fetchRemoveImage(img) }
        job2.join()

        gate.complete(Unit)
        job1.join()

        assertEquals(1, deleteCalls)
        assertFalse(viewModel.isRemovingImage)
        assertTrue(viewModel.removeImageSuccess)
        assertTrue(viewModel.images.isEmpty())
    }

    @Test
    fun fetchRemoveImage_whenRefreshFailsAfterDeletion_keepsImageRemovedAndSuccessTrue() = runBlocking {
        val img1 = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Camp 1", 1000L,
        ).copy(id = "img-1")
        val img2 = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o2", ImageAsset.OWNER_CAMPSITE, "c2", "Camp 2", 2000L,
        ).copy(id = "img-2")
        val baseRepo = FakeImageRepository(listOf(img1, img2))
        var failGetAll = false
        val flakyRefreshRepo = object : ImageRepository by baseRepo {
            override suspend fun getAllImages(): List<ImageAsset> {
                if (failGetAll) throw IllegalStateException("Refresh network error")
                return baseRepo.getAllImages()
            }
        }
        val campsiteRepo = FakeCampsiteRepository(images = flakyRefreshRepo)
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = flakyRefreshRepo)
        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = flakyRefreshRepo,
            deletionService = deletionService,
        )
        viewModel.fetchImages()
        assertEquals(listOf("img-2", "img-1"), viewModel.images.map { it.id })

        failGetAll = true
        viewModel.fetchRemoveImage(img1)

        assertTrue(viewModel.removeImageSuccess)
        assertFalse(viewModel.removeImageFailed)
        assertNull(viewModel.removeImageError)
        assertEquals(listOf("img-2"), viewModel.images.map { it.id })
    }

    @Test
    fun fetchRemoveImage_doesNotAffectImageLoadingOrCampsiteRemovalState() = runBlocking {
        val img = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Camp", 1000L,
        ).copy(id = "img-1")
        val imageRepo = FakeImageRepository(listOf(img))
        val campsiteRepo = FakeCampsiteRepository(images = imageRepo)
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = imageRepo)
        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = imageRepo,
            deletionService = deletionService,
        )

        viewModel.fetchRemoveCampsite(Campsite(id = "missing", name = "Missing"))
        assertTrue(viewModel.removeFailed)

        viewModel.fetchRemoveImage(img)
        assertTrue(viewModel.removeImageSuccess)
        assertFalse(viewModel.isImagesLoading)
        assertFalse(viewModel.imagesLoadFailed)
        assertTrue(viewModel.removeFailed)

        viewModel.clearImageRemovalState()
        assertFalse(viewModel.removeImageSuccess)
        assertTrue(viewModel.removeFailed)
    }

    @Test
    fun fetchRemoveProfile_successfulRemoval_deletesProfileAndRemovesFromLoadedList() = runBlocking {
        val admin = UserProfile(id = "admin-1", name = "Admin User", isAdmin = true)
        val user1 = UserProfile(id = "u1", name = "Alice")
        val user2 = UserProfile(id = "u2", name = "Bob")
        val profileRepo = FakeProfileRepository(listOf(admin, user1, user2))
        val deletionService = createDeletionService(profileRepo = profileRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()
        assertEquals(listOf("admin-1", "u1", "u2"), viewModel.profiles.map { it.id })

        viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertFalse(viewModel.isRemovingProfile)
        assertTrue(viewModel.removeProfileSuccess)
        assertFalse(viewModel.removeProfileFailed)
        assertNull(viewModel.removeProfileError)
        assertNull(profileRepo.getProfile("u1"))
        assertEquals(listOf("admin-1", "u2"), viewModel.profiles.map { it.id })
    }

    @Test
    fun fetchRemoveProfile_ownProfile_isRejectedAtControllerLevel() = runBlocking {
        val admin = UserProfile(id = "admin-1", name = "Admin User", isAdmin = true)
        val profileRepo = FakeProfileRepository(listOf(admin))
        var deleteCalls = 0
        val trackingRepo = object : ProfileRepository by profileRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                deleteCalls++
                profileRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = trackingRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = trackingRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()

        viewModel.fetchRemoveProfile(admin, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertEquals(0, deleteCalls)
        assertFalse(viewModel.isRemovingProfile)
        assertFalse(viewModel.removeProfileSuccess)
        assertTrue(viewModel.removeProfileFailed)
        assertEquals("You cannot remove your own profile.", viewModel.removeProfileError)
        assertEquals(listOf("admin-1"), viewModel.profiles.map { it.id })
    }

    @Test
    fun fetchRemoveProfile_missingOrInvalidProfile_failsWithoutCallingDeletion() = runBlocking {
        val profileRepo = FakeProfileRepository()
        var deleteCalls = 0
        val trackingRepo = object : ProfileRepository by profileRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                deleteCalls++
                profileRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = trackingRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = trackingRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        viewModel.fetchRemoveProfile(UserProfile(id = "", name = "Blank ID"))
        assertEquals(0, deleteCalls)
        assertFalse(viewModel.removeProfileSuccess)
        assertTrue(viewModel.removeProfileFailed)
        assertEquals("Unable to remove profile.", viewModel.removeProfileError)

        viewModel.fetchRemoveProfile(UserProfile(id = "missing-user", name = "Missing"))
        assertEquals(0, deleteCalls)
        assertFalse(viewModel.removeProfileSuccess)
        assertTrue(viewModel.removeProfileFailed)
        assertEquals("Unable to remove profile.", viewModel.removeProfileError)
    }

    @Test
    fun fetchRemoveProfile_whenServiceFails_exposesErrorAndPermitsRetry() = runBlocking {
        val user1 = UserProfile(id = "u1", name = "Alice")
        val fakeRepo = FakeProfileRepository(listOf(user1))
        var shouldFail = true
        val failingRepo = object : ProfileRepository by fakeRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                if (shouldFail) throw IllegalStateException("Firestore error")
                fakeRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = failingRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = failingRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()

        viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertFalse(viewModel.isRemovingProfile)
        assertFalse(viewModel.removeProfileSuccess)
        assertTrue(viewModel.removeProfileFailed)
        assertEquals("Unable to remove profile.", viewModel.removeProfileError)
        assertEquals(1, viewModel.profiles.size)

        shouldFail = false
        viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertFalse(viewModel.isRemovingProfile)
        assertTrue(viewModel.removeProfileSuccess)
        assertFalse(viewModel.removeProfileFailed)
        assertNull(viewModel.removeProfileError)
        assertTrue(viewModel.profiles.isEmpty())
    }

    @Test
    fun fetchRemoveProfile_duplicateRemovalRequestsArePrevented() = runTest {
        val user1 = UserProfile(id = "u1", name = "Alice")
        val fakeRepo = FakeProfileRepository(listOf(user1))
        val gate = CompletableDeferred<Unit>()
        var deleteCalls = 0
        val slowRepo = object : ProfileRepository by fakeRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                deleteCalls++
                gate.await()
                fakeRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = slowRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = slowRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()

        val job1 = launch(Dispatchers.Unconfined) {
            viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))
        }
        assertTrue(viewModel.isRemovingProfile)

        val job2 = launch(Dispatchers.Unconfined) {
            viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))
        }
        job2.join()

        gate.complete(Unit)
        job1.join()

        assertEquals(1, deleteCalls)
        assertFalse(viewModel.isRemovingProfile)
        assertTrue(viewModel.removeProfileSuccess)
        assertTrue(viewModel.profiles.isEmpty())
    }

    @Test
    fun removeProfile_multipleCallsBeforeFirstCoroutineExecutes_preventDuplicates() = runTest {
        val standardDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(standardDispatcher)
        try {
            val user1 = UserProfile(id = "u1", name = "Alice")
            val fakeRepo = FakeProfileRepository(listOf(user1))
            var deleteCalls = 0
            val trackingRepo = object : ProfileRepository by fakeRepo {
                override suspend fun deleteProfile(id: String, imageId: String?) {
                    deleteCalls++
                    fakeRepo.deleteProfile(id, imageId)
                }
            }
            val deletionService = createDeletionService(profileRepo = trackingRepo)
            val viewModel = AdminController(
                campsiteRepository = FakeCampsiteRepository(),
                profileRepository = trackingRepo,
                deletionService = deletionService,
                currentUserId = "admin-1",
            )

            viewModel.removeProfile(user1)
            viewModel.removeProfile(user1)
            assertTrue(viewModel.isRemovingProfile)

            testScheduler.advanceUntilIdle()

            assertEquals(1, deleteCalls)
            assertFalse(viewModel.isRemovingProfile)
            assertTrue(viewModel.removeProfileSuccess)
            assertTrue(viewModel.profiles.isEmpty())
        } finally {
            Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        }
    }

    @Test
    fun fetchRemoveProfile_whenRefreshFailsAfterDeletion_keepsProfileRemovedAndSuccessTrue() = runBlocking {
        val user1 = UserProfile(id = "u1", name = "Alice")
        val user2 = UserProfile(id = "u2", name = "Bob")
        val fakeRepo = FakeProfileRepository(listOf(user1, user2))
        var failGetAll = false
        val flakyRefreshRepo = object : ProfileRepository by fakeRepo {
            override suspend fun getAllProfiles(): List<UserProfile> {
                if (failGetAll) throw IllegalStateException("Refresh network error")
                return fakeRepo.getAllProfiles()
            }
        }
        val deletionService = createDeletionService(profileRepo = flakyRefreshRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = flakyRefreshRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()
        assertEquals(listOf("u1", "u2"), viewModel.profiles.map { it.id })

        failGetAll = true
        viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertTrue(viewModel.removeProfileSuccess)
        assertFalse(viewModel.removeProfileFailed)
        assertNull(viewModel.removeProfileError)
        assertEquals(listOf("u2"), viewModel.profiles.map { it.id })
    }

    @Test
    fun fetchRemoveProfile_ownerProfile_updatesOwnershipState() = runBlocking {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val entrant = UserProfile(id = "user-2", name = "Sam")
        val profileRepo = FakeProfileRepository(listOf(owner, entrant))
        val campsiteRepo = FakeCampsiteRepository(
            listOf(Campsite(id = "c1", ownerId = "owner-1", name = "Mountain View")),
        )
        val deletionService = createDeletionService(profileRepo = profileRepo, campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()
        assertTrue("owner-1" in viewModel.ownerProfileIds)

        viewModel.fetchRemoveProfile(owner, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertTrue(viewModel.removeProfileSuccess)
        assertFalse("owner-1" in viewModel.ownerProfileIds)
        assertEquals(listOf("user-2"), viewModel.profiles.map { it.id })
    }

    @Test
    fun fetchRemoveProfile_doesNotAffectCampsiteRemovalState() = runBlocking {
        val user1 = UserProfile(id = "u1", name = "Alice")
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Camp One")
        val profileRepo = FakeProfileRepository(listOf(user1))
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite))
        val deletionService = createDeletionService(profileRepo = profileRepo, campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        // Trigger campsite removal failure first
        viewModel.fetchRemoveCampsite(Campsite(id = "missing", name = "Missing"))
        assertTrue(viewModel.removeFailed)
        assertEquals("Unable to remove campsite.", viewModel.removeError)

        // Removing a profile must keep campsite removal state untouched
        viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))
        assertTrue(viewModel.removeProfileSuccess)
        assertFalse(viewModel.removeProfileFailed)
        assertTrue(viewModel.removeFailed)
        assertEquals("Unable to remove campsite.", viewModel.removeError)

        // Clearing profile removal state must not clear campsite removal state
        viewModel.clearProfileRemovalState()
        assertFalse(viewModel.removeProfileSuccess)
        assertTrue(viewModel.removeFailed)
        assertEquals("Unable to remove campsite.", viewModel.removeError)
    }

    @Test
    fun fetchRemoveProfile_removedUsersDeviceHasProfileReturnsFalse() = runBlocking {
        val user1 = UserProfile(id = "device-u1", name = "Alice")
        val profileRepo = FakeProfileRepository(listOf(user1))
        val identity = DeviceIdentityManager("device-u1", profileRepo)
        val deletionService = createDeletionService(profileRepo = profileRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        assertTrue(identity.hasProfile())

        viewModel.fetchRemoveProfile(user1, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertTrue(viewModel.removeProfileSuccess)
        assertFalse(identity.hasProfile())
    }

    @Test
    fun fetchRemoveProfile_existingMessagesRemainAvailableInLogs() = runBlocking {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val entrant = UserProfile(id = "entrant-1", name = "Sam")
        val profileRepo = FakeProfileRepository(listOf(owner, entrant))
        val reservation = Reservation(
            id = "res-1",
            userId = "entrant-1",
            ownerId = "owner-1",
            campsiteId = "c1",
            campsiteName = "Mountain View",
            checkIn = "2027-06-01",
            checkOut = "2027-06-03",
        )
        val messages = listOf(
            Message(
                id = "m1",
                reservationId = "res-1",
                senderId = "entrant-1",
                text = "Is firewood provided?",
                createdAt = 1_809_000_000_000L,
            ),
        )
        val messageRepo = FakeMessageRepository(messages)
        val reservationRepo = FakeReservationRepository(listOf(reservation))
        val deletionService = createDeletionService(
            profileRepo = profileRepo,
            reservationRepo = reservationRepo,
        )

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            messageRepository = messageRepo,
            reservationRepository = reservationRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        viewModel.fetchRemoveProfile(entrant, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))
        assertTrue(viewModel.removeProfileSuccess)

        viewModel.fetchMessageLogs()
        val log = viewModel.getConversation("res-1")
        assertEquals(listOf("Is firewood provided?"), log?.messages?.map { it.text })
        assertEquals("Deleted user", log?.entrantName)
        assertEquals("Priya", log?.ownerName)
    }

    @Test
    fun fetchRemoveOwner_successfulRemoval_updatesProfilesCampsitesAndOwnershipState() = runBlocking {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val other = UserProfile(id = "user-2", name = "Sam")
        val c1 = Campsite(id = "c1", ownerId = "owner-1", name = "Priya Camp")
        val c2 = Campsite(id = "c2", ownerId = "user-2", name = "Sam Camp")
        val profileRepo = FakeProfileRepository(listOf(owner, other))
        val campsiteRepo = FakeCampsiteRepository(listOf(c1, c2))
        val deletionService = createDeletionService(profileRepo = profileRepo, campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()
        assertTrue("owner-1" in viewModel.ownerProfileIds)
        assertEquals(2, viewModel.campsites.size)

        viewModel.fetchRemoveOwner(
            owner,
            reason = "Policy violation",
            now = 1_809_000_000_000L,
            today = LocalDate.of(2027, 4, 29),
        )

        assertFalse(viewModel.isRemovingOwner)
        assertTrue(viewModel.removeOwnerSuccess)
        assertFalse(viewModel.removeOwnerFailed)
        assertNull(viewModel.removeOwnerError)
        assertNull(profileRepo.getProfile("owner-1"))
        assertTrue(campsiteRepo.getCampsite("c1")?.removed == true)
        assertFalse("owner-1" in viewModel.ownerProfileIds)
        assertEquals(listOf("user-2"), viewModel.profiles.map { it.id })
        assertEquals(listOf("c2"), viewModel.campsites.map { it.id })
    }

    @Test
    fun fetchRemoveOwner_ownProfile_isRejectedAtControllerLevel() = runBlocking {
        val admin = UserProfile(id = "admin-1", name = "Admin Owner", isAdmin = true)
        val profileRepo = FakeProfileRepository(listOf(admin))
        val campsiteRepo = FakeCampsiteRepository(listOf(Campsite(id = "c1", ownerId = "admin-1", name = "Admin Camp")))
        val deletionService = createDeletionService(profileRepo = profileRepo, campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        viewModel.fetchRemoveOwner(admin, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertFalse(viewModel.isRemovingOwner)
        assertFalse(viewModel.removeOwnerSuccess)
        assertTrue(viewModel.removeOwnerFailed)
        assertEquals("You cannot remove your own profile.", viewModel.removeOwnerError)
        assertFalse(campsiteRepo.getCampsite("c1")!!.removed)
    }

    @Test
    fun fetchRemoveOwner_nonOwnerProfile_isRejectedWithoutCallingDeletion() = runBlocking {
        val entrant = UserProfile(id = "user-1", name = "Entrant")
        val profileRepo = FakeProfileRepository(listOf(entrant))
        var deleteCalls = 0
        val trackingRepo = object : ProfileRepository by profileRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                deleteCalls++
                profileRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = trackingRepo)

        val viewModel = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = trackingRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        viewModel.fetchRemoveOwner(entrant, now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertEquals(0, deleteCalls)
        assertFalse(viewModel.isRemovingOwner)
        assertFalse(viewModel.removeOwnerSuccess)
        assertTrue(viewModel.removeOwnerFailed)
        assertEquals("User does not own any active campsites.", viewModel.removeOwnerError)
    }

    @Test
    fun fetchRemoveOwner_whenServiceFails_exposesErrorAndPermitsRetry() = runBlocking {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val baseProfileRepo = FakeProfileRepository(listOf(owner))
        var shouldFail = true
        val failingProfileRepo = object : ProfileRepository by baseProfileRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                if (shouldFail) throw IllegalStateException("Firestore error")
                baseProfileRepo.deleteProfile(id, imageId)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(listOf(Campsite(id = "c1", ownerId = "owner-1", name = "Camp")))
        val deletionService = createDeletionService(profileRepo = failingProfileRepo, campsiteRepo = campsiteRepo)

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = failingProfileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )
        viewModel.fetchProfiles()

        viewModel.fetchRemoveOwner(owner, reason = "Violation", now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertFalse(viewModel.isRemovingOwner)
        assertFalse(viewModel.removeOwnerSuccess)
        assertTrue(viewModel.removeOwnerFailed)
        assertEquals("Unable to remove owner.", viewModel.removeOwnerError)

        shouldFail = false
        viewModel.fetchRemoveOwner(owner, reason = "Violation", now = 1_809_000_000_000L, today = LocalDate.of(2027, 4, 29))

        assertFalse(viewModel.isRemovingOwner)
        assertTrue(viewModel.removeOwnerSuccess)
        assertFalse(viewModel.removeOwnerFailed)
        assertNull(viewModel.removeOwnerError)
        assertTrue(viewModel.profiles.isEmpty())
        assertTrue(viewModel.campsites.isEmpty())
    }

    @Test
    fun fetchRemoveOwner_retryInFreshControllerAfterCampsitesDetached_revokesSurvivingLottery() = runBlocking {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val coOwner = UserProfile(id = "owner-2", name = "Dan")
        val removedOwnSite = Campsite(id = "c1", ownerId = "owner-1", name = "Priya Camp", removed = true)
        val remainingCoSite = Campsite(id = "c2", ownerId = "owner-2", name = "Dan Camp")
        val survivingDrawn = Lottery(
            id = "drawn-shared",
            ownerId = "owner-1",
            ownerIds = listOf("owner-1", "owner-2"),
            campsiteIds = listOf("c2"),
            drawnAt = 1_808_000_000_000L,
        )
        val profileRepo = FakeProfileRepository(listOf(owner, coOwner))
        val campsiteRepo = FakeCampsiteRepository(listOf(removedOwnSite, remainingCoSite))
        val lotteryRepo = FakeLotteryRepository(
            initialLotteries = listOf(survivingDrawn),
            campsiteRepository = campsiteRepo,
        )
        val deletionService = createDeletionService(
            profileRepo = profileRepo,
            campsiteRepo = campsiteRepo,
            lotteryRepo = lotteryRepo,
        )

        val viewModel = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
            lotteryRepository = lotteryRepo,
        )

        viewModel.fetchRemoveOwner(
            owner,
            reason = "Policy violation",
            now = 1_809_000_000_000L,
            today = LocalDate.of(2027, 4, 29),
        )

        assertTrue(viewModel.removeOwnerSuccess)
        assertNull(profileRepo.getProfile("owner-1"))
        val updatedLottery = lotteryRepo.getLottery("drawn-shared")!!
        assertTrue(updatedLottery.creatorRevoked)
        assertEquals(listOf("owner-2"), updatedLottery.ownerIds)
    }
}
