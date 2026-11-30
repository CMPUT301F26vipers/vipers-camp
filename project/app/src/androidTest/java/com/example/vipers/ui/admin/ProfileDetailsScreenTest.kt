/*
 * ProfileDetailsScreenTest.kt
 * UI tests for ProfileDetailsScreen (US 03.05.01, US 03.07.01).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProfileDetailsScreenTest {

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
    fun removeOwnerButton_visibleForEligibleOwner_hiddenForNonOwnerAndCurrentAdmin() {
        val admin = UserProfile(id = "admin-1", name = "Admin Owner", isAdmin = true)
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val entrant = UserProfile(id = "entrant-1", name = "Sam")
        val profileRepo = FakeProfileRepository(listOf(admin, owner, entrant))
        val campsiteRepo = FakeCampsiteRepository(
            listOf(
                Campsite(id = "c1", ownerId = "admin-1", name = "Admin Camp"),
                Campsite(id = "c2", ownerId = "owner-1", name = "Priya Camp"),
            ),
        )
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = createDeletionService(profileRepo = profileRepo, campsiteRepo = campsiteRepo),
            currentUserId = "admin-1",
        )
        runBlocking { controller.fetchProfiles() }

        // Eligible owner: Remove Owner button is displayed
        composeRule.setContent {
            VipersTheme {
                ProfileDetailsScreen(profileId = "owner-1", onBack = {}, controller = controller)
            }
        }
        composeRule.onNodeWithTag("button_remove_owner").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun removeOwnerButton_hiddenForNonOwner() {
        val entrant = UserProfile(id = "entrant-1", name = "Sam")
        val profileRepo = FakeProfileRepository(listOf(entrant))
        val controller = AdminController(
            campsiteRepository = FakeCampsiteRepository(),
            profileRepository = profileRepo,
            currentUserId = "admin-1",
        )
        runBlocking { controller.fetchProfiles() }

        composeRule.setContent {
            VipersTheme {
                ProfileDetailsScreen(profileId = "entrant-1", onBack = {}, controller = controller)
            }
        }
        composeRule.onNodeWithTag("button_remove_owner").assertDoesNotExist()
    }

    @Test
    fun removeOwnerButton_hiddenForCurrentAdminEvenIfOwner() {
        val admin = UserProfile(id = "admin-1", name = "Admin Owner", isAdmin = true)
        val profileRepo = FakeProfileRepository(listOf(admin))
        val campsiteRepo = FakeCampsiteRepository(
            listOf(Campsite(id = "c1", ownerId = "admin-1", name = "Admin Camp")),
        )
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            currentUserId = "admin-1",
        )
        runBlocking { controller.fetchProfiles() }

        composeRule.setContent {
            VipersTheme {
                ProfileDetailsScreen(profileId = "admin-1", onBack = {}, controller = controller)
            }
        }
        composeRule.onNodeWithTag("button_remove_owner").assertDoesNotExist()
    }

    @Test
    fun tappingRemoveOwnerOpensDialog_withOptionalReason_andCancelDismissesWithoutRemoving() {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val profileRepo = FakeProfileRepository(listOf(owner))
        val campsiteRepo = FakeCampsiteRepository(
            listOf(Campsite(id = "c1", ownerId = "owner-1", name = "Priya Camp")),
        )
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = createDeletionService(profileRepo = profileRepo, campsiteRepo = campsiteRepo),
            currentUserId = "admin-1",
        )
        runBlocking { controller.fetchProfiles() }
        var backCalled = false

        composeRule.setContent {
            VipersTheme {
                ProfileDetailsScreen(
                    profileId = "owner-1",
                    onBack = { backCalled = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_owner").performScrollTo().performClick()

        composeRule.onNodeWithText("Remove owner Priya?").assertIsDisplayed()
        composeRule.onNodeWithText("remove all owned campsites", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("owner_removal_reason_input").performTextInput("Policy violation")
        composeRule.onNodeWithTag("cancel_remove_owner_button").performClick()

        composeRule.onNodeWithText("Remove owner Priya?").assertDoesNotExist()
        assertFalse(backCalled)
        assertNotNull(runBlocking { profileRepo.getProfile("owner-1") })
        assertFalse(runBlocking { campsiteRepo.getCampsite("c1")!!.removed })
    }

    @Test
    fun failedRemovalDisplaysErrorAndPermitsRetry_thenCallsOnBack() {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val baseProfileRepo = FakeProfileRepository(listOf(owner))
        var shouldFail = true
        val failingProfileRepo = object : ProfileRepository by baseProfileRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                if (shouldFail) throw IllegalStateException("Firestore error")
                baseProfileRepo.deleteProfile(id, imageId)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(
            listOf(Campsite(id = "c1", ownerId = "owner-1", name = "Priya Camp")),
        )
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = failingProfileRepo,
            deletionService = createDeletionService(profileRepo = failingProfileRepo, campsiteRepo = campsiteRepo),
            currentUserId = "admin-1",
        )
        runBlocking { controller.fetchProfiles() }
        var backCalled = false

        composeRule.setContent {
            VipersTheme {
                ProfileDetailsScreen(
                    profileId = "owner-1",
                    onBack = { backCalled = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_owner").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_remove_owner_button").performClick()

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("owner_removal_error").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Unable to remove owner.").assertIsDisplayed()
        assertFalse(backCalled)

        shouldFail = false
        composeRule.onNodeWithTag("confirm_remove_owner_button").performClick()

        composeRule.waitUntil(5_000) { backCalled }
        assertTrue(backCalled)
        assertNull(runBlocking { baseProfileRepo.getProfile("owner-1") })
        assertTrue(runBlocking { campsiteRepo.getCampsite("c1")!!.removed })
    }

    @Test
    fun removalInProgressDisablesDialogActions() {
        val owner = UserProfile(id = "owner-1", name = "Priya")
        val baseProfileRepo = FakeProfileRepository(listOf(owner))
        val gate = CompletableDeferred<Unit>()
        val slowProfileRepo = object : ProfileRepository by baseProfileRepo {
            override suspend fun deleteProfile(id: String, imageId: String?) {
                gate.await()
                baseProfileRepo.deleteProfile(id, imageId)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(
            listOf(Campsite(id = "c1", ownerId = "owner-1", name = "Priya Camp")),
        )
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = slowProfileRepo,
            deletionService = createDeletionService(profileRepo = slowProfileRepo, campsiteRepo = campsiteRepo),
            currentUserId = "admin-1",
        )
        runBlocking { controller.fetchProfiles() }
        var backCalled = false

        composeRule.setContent {
            VipersTheme {
                ProfileDetailsScreen(
                    profileId = "owner-1",
                    onBack = { backCalled = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_owner").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_remove_owner_button").performClick()

        composeRule.onNodeWithTag("owner_removal_progress").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_owner_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("cancel_remove_owner_button").assertIsNotEnabled()

        gate.complete(Unit)

        composeRule.waitUntil(5_000) { backCalled }
        assertNull(runBlocking { baseProfileRepo.getProfile("owner-1") })
    }
}
