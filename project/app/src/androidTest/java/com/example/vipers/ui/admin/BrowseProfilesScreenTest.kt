/*
 * BrowseProfilesScreenTest.kt
 * UI tests for BrowseProfilesScreen (US 03.02.01, US 03.05.01).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.domain.repository.CampsiteRepository
import com.example.vipers.domain.repository.ImageRepository
import com.example.vipers.domain.repository.LotteryRepository
import com.example.vipers.domain.repository.NotificationRepository
import com.example.vipers.domain.repository.ProfileRepository
import com.example.vipers.domain.repository.ReservationRepository
import com.example.vipers.domain.service.DeletionService
import com.example.vipers.domain.service.NotificationService
import com.example.vipers.ui.theme.VipersTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BrowseProfilesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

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
    fun profileCards_showCorrectNameEmailAndPhone() {
        val profiles = listOf(
            UserProfile(
                id = "u1",
                name = "Alice Smith",
                email = "alice@example.com",
                phone = "555-0101"
            )
        )
        val profileRepo = FakeProfileRepository(profiles)
        val campsiteRepo = FakeCampsiteRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Alice Smith").assertIsDisplayed()
        composeRule.onNodeWithText("alice@example.com · 555-0101").assertIsDisplayed()
    }

    @Test
    fun usersWhoOwnCampsites_showOwner_whileUsersWithoutCampsites_showEntrant() {
        val profiles = listOf(
            UserProfile(id = "owner1", name = "Alice Smith"),
            UserProfile(id = "entrant1", name = "Bob Jones")
        )
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View", removed = false)
        )
        val profileRepo = FakeProfileRepository(profiles)
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Alice Smith").assertIsDisplayed()
        composeRule.onNodeWithText("Owner").assertIsDisplayed()

        composeRule.onNodeWithText("Bob Jones").assertIsDisplayed()
        composeRule.onNodeWithText("Entrant").assertIsDisplayed()
    }

    @Test
    fun searchFieldFiltersProfilesCorrectly() {
        val profiles = listOf(
            UserProfile(id = "u1", name = "Alice Smith", email = "alice@example.com"),
            UserProfile(id = "u2", name = "Bob Jones", email = "bob@example.com")
        )
        val profileRepo = FakeProfileRepository(profiles)
        val campsiteRepo = FakeCampsiteRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Search profiles").performTextInput("Alice")

        composeRule.onNodeWithText("Alice Smith").assertIsDisplayed()
        composeRule.onNodeWithText("Bob Jones").assertDoesNotExist()
    }

    @Test
    fun failedProfileLoad_showsAppropriateErrorAndRetry() {
        val failingProfileRepo = object : ProfileRepository by FakeProfileRepository() {
            override suspend fun getAllProfiles(): List<UserProfile> {
                throw IllegalStateException("Database error")
            }
        }
        val campsiteRepo = FakeCampsiteRepository()
        val controller = AdminController(campsiteRepo, failingProfileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Unable to load profiles.").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun retrySuccessfullyLoadsProfiles_afterFailureIsCleared() {
        var shouldFail = true
        val profiles = listOf(UserProfile(id = "u1", name = "Alice Smith"))
        val baseProfileRepo = FakeProfileRepository(profiles)
        val flappyProfileRepo = object : ProfileRepository by baseProfileRepo {
            override suspend fun getAllProfiles(): List<UserProfile> {
                if (shouldFail) throw IllegalStateException("Database error")
                return baseProfileRepo.getAllProfiles()
            }
        }
        val campsiteRepo = FakeCampsiteRepository()
        val controller = AdminController(campsiteRepo, flappyProfileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Unable to load profiles.").assertIsDisplayed()

        shouldFail = false
        composeRule.onNodeWithText("Retry").performClick()

        composeRule.onNodeWithText("Alice Smith").assertIsDisplayed()
    }

    @Test
    fun campsiteLoading_doesNotClearProfileLoadingStateOrCausePrematureEmptyState() {
        val deferred = CompletableDeferred<Unit>()
        val profiles = listOf(UserProfile(id = "u1", name = "Alice Smith"))
        val delayedProfileRepo = object : ProfileRepository by FakeProfileRepository(profiles) {
            override suspend fun getAllProfiles(): List<UserProfile> {
                deferred.await()
                return profiles
            }
        }
        val campsiteRepo = FakeCampsiteRepository(listOf(Campsite(id = "c1", name = "Pine Camp")))
        val controller = AdminController(campsiteRepo, delayedProfileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        // Even though campsite loading has finished (isLoading is false), profiles are still loading
        // (isProfilesLoading is true). The screen must not show "No profiles found." prematurely.
        composeRule.onNodeWithText("No profiles found.").assertDoesNotExist()

        // Unblock profile loading
        deferred.complete(Unit)

        // Profiles now appear
        composeRule.onNodeWithText("Alice Smith").assertIsDisplayed()
    }

    @Test
    fun clickingBackButtonInvokesOnBackCallback() {
        val profileRepo = FakeProfileRepository()
        val campsiteRepo = FakeCampsiteRepository()
        val controller = AdminController(campsiteRepo, profileRepo)
        var backClicked = false

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = { backClicked = true }, controller = controller)
            }
        }

        composeRule.onNodeWithContentDescription("Back").performClick()

        assertTrue(backClicked)
    }

    @Test
    fun clickingProfileCardInvokesOnOpenProfileCallback() {
        val profiles = listOf(UserProfile(id = "u1", name = "Alice Smith"))
        val profileRepo = FakeProfileRepository(profiles)
        val campsiteRepo = FakeCampsiteRepository()
        val controller = AdminController(campsiteRepo, profileRepo)
        var openedProfileId: String? = null

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(
                    onBack = {},
                    onOpenProfile = { openedProfileId = it },
                    controller = controller
                )
            }
        }

        composeRule.onNodeWithText("Alice Smith").performClick()

        assertEquals("u1", openedProfileId)
    }

    @Test
    fun removeButtonAppearsForOtherProfilesButNotCurrentAdmin() {
        val profiles = listOf(
            UserProfile(id = "admin-1", name = "Admin User", isAdmin = true),
            UserProfile(id = "u1", name = "Alice Smith"),
            UserProfile(id = "u2", name = "Bob Jones"),
        )
        val profileRepo = FakeProfileRepository(profiles)
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            currentUserId = "admin-1",
        )

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_admin-1").assertDoesNotExist()
        composeRule.onNodeWithTag("button_remove_u1").assertIsDisplayed()
        composeRule.onNodeWithTag("button_remove_u2").assertIsDisplayed()
    }

    @Test
    fun tappingRemoveOpensConfirmationDialogWithoutNavigatingToDetails() {
        val profiles = listOf(
            UserProfile(id = "u1", name = "Alice Smith"),
        )
        val profileRepo = FakeProfileRepository(profiles)
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            currentUserId = "admin-1",
        )
        var openedProfileId: String? = null

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(
                    onBack = {},
                    onOpenProfile = { openedProfileId = it },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_u1").performClick()

        assertNull(openedProfileId)
        composeRule.onNodeWithText("Remove Alice Smith?").assertIsDisplayed()
        composeRule.onNodeWithText("delete their profile and photo", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_remove_profile_button").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_profile_button").assertIsDisplayed()
    }

    @Test
    fun cancelDoesNotRemoveProfile() {
        val profiles = listOf(
            UserProfile(id = "u1", name = "Alice Smith"),
        )
        val profileRepo = FakeProfileRepository(profiles)
        val deletionService = createDeletionService(profileRepo = profileRepo)
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_u1").performClick()
        composeRule.onNodeWithText("Remove Alice Smith?").assertIsDisplayed()

        composeRule.onNodeWithTag("cancel_remove_profile_button").performClick()

        composeRule.onNodeWithText("Remove Alice Smith?").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Smith").assertIsDisplayed()
        assertNotNull(runBlocking { profileRepo.getProfile("u1") })
    }

    @Test
    fun confirmRemovesProfileFromRepositoryAndList() {
        val profiles = listOf(
            UserProfile(id = "admin-1", name = "Admin User", isAdmin = true),
            UserProfile(id = "u1", name = "Alice Smith"),
        )
        val profileRepo = FakeProfileRepository(profiles)
        val deletionService = createDeletionService(profileRepo = profileRepo)
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_u1").performClick()
        composeRule.onNodeWithTag("confirm_remove_profile_button").performClick()

        composeRule.onNodeWithText("Remove Alice Smith?").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Smith").assertDoesNotExist()
        composeRule.onNodeWithText("Admin User").assertIsDisplayed()
        assertNull(runBlocking { profileRepo.getProfile("u1") })
    }

    @Test
    fun failedRemovalDisplaysErrorAndPermitsRetry() {
        val profiles = listOf(UserProfile(id = "u1", name = "Alice Smith"))
        val fakeRepo = FakeProfileRepository(profiles)
        var shouldFail = true
        val failingRepo = object : ProfileRepository by fakeRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                if (shouldFail) throw IllegalStateException("Firestore error")
                fakeRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = failingRepo)
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = failingRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_u1").performClick()
        composeRule.onNodeWithTag("confirm_remove_profile_button").performClick()

        composeRule.onNodeWithTag("profile_removal_error").assertIsDisplayed()
        composeRule.onNodeWithText("Unable to remove profile.").assertIsDisplayed()
        composeRule.onNodeWithText("Remove Alice Smith?").assertIsDisplayed()

        shouldFail = false
        composeRule.onNodeWithTag("confirm_remove_profile_button").performClick()

        composeRule.onNodeWithText("Remove Alice Smith?").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Smith").assertDoesNotExist()
        assertTrue(controller.profiles.isEmpty())
    }

    @Test
    fun removalInProgressDisablesDialogActions() {
        val profiles = listOf(UserProfile(id = "u1", name = "Alice Smith"))
        val fakeRepo = FakeProfileRepository(profiles)
        val gate = CompletableDeferred<Unit>()
        val slowRepo = object : ProfileRepository by fakeRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                gate.await()
                fakeRepo.deleteProfile(id, imageId)
            }
        }
        val deletionService = createDeletionService(profileRepo = slowRepo)
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = slowRepo,
            deletionService = deletionService,
            currentUserId = "admin-1",
        )

        composeRule.setContent {
            VipersTheme {
                BrowseProfilesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_u1").performClick()
        composeRule.onNodeWithTag("confirm_remove_profile_button").performClick()

        composeRule.onNodeWithTag("profile_removal_progress").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_profile_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("cancel_remove_profile_button").assertIsNotEnabled()

        gate.complete(Unit)

        composeRule.onNodeWithText("Remove Alice Smith?").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Smith").assertDoesNotExist()
    }
}
