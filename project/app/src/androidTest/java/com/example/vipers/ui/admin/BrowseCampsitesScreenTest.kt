/*
 * BrowseCampsitesScreenTest.kt
 * UI tests for BrowseCampsitesScreen (US 03.01.01, US 03.04.01).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BrowseCampsitesScreenTest {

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
    fun campsitesBelongingToDifferentOwners_appearInList() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "owner1", name = "Alice Smith"),
                UserProfile(id = "owner2", name = "Bob Jones")
            )
        )
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Mountain View").assertIsDisplayed()
        composeRule.onNodeWithText("Lakeside Camp").assertIsDisplayed()
    }

    @Test
    fun eachCampsiteDisplaysNameLocationAndOwnerDisplayName() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View", address = "Banff, AB"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp", address = "Jasper, AB")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "owner1", name = "Alice Smith"),
                UserProfile(id = "owner2", name = "Bob Jones")
            )
        )
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Mountain View").assertIsDisplayed()
        composeRule.onNodeWithText("Banff, AB · Alice Smith").assertIsDisplayed()

        composeRule.onNodeWithText("Lakeside Camp").assertIsDisplayed()
        composeRule.onNodeWithText("Jasper, AB · Bob Jones").assertIsDisplayed()
    }

    @Test
    fun searchFieldFiltersCampsitesCorrectly() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Search campsites").performTextInput("Mountain")

        composeRule.onNodeWithText("Mountain View").assertIsDisplayed()
        composeRule.onNodeWithText("Lakeside Camp").assertDoesNotExist()
    }

    @Test
    fun emptyRepositoryDisplaysNoCampsitesFoundMessage() {
        val campsiteRepo = FakeCampsiteRepository(emptyList())
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("No campsites found.").assertIsDisplayed()
    }

    @Test
    fun searchWithNoMatchingCampsitesDisplaysNoMatchingCampsitesMessage() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithText("Search campsites").performTextInput("NonExistent")

        composeRule.onNodeWithText("No matching campsites.").assertIsDisplayed()
    }

    @Test
    fun clickingBackButtonInvokesOnBackCallback() {
        val campsiteRepo = FakeCampsiteRepository(emptyList())
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)
        var backClicked = false

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = { backClicked = true }, controller = controller)
            }
        }

        composeRule.onNodeWithContentDescription("Back").performClick()

        assertTrue(backClicked)
    }

    @Test
    fun clickingCampsiteRowInvokesOnOpenCampsiteCallback() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View", address = "Banff, AB")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)
        var openedCampsiteId: String? = null

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(
                    onBack = {},
                    onOpenCampsite = { openedCampsiteId = it },
                    controller = controller
                )
            }
        }

        composeRule.onNodeWithText("Mountain View").performClick()

        assertEquals("c1", openedCampsiteId)
    }

    @Test
    fun removeButtonAppearsOnAdminCampsiteRows() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_c1").assertIsDisplayed()
        composeRule.onNodeWithTag("button_remove_c2").assertIsDisplayed()
        composeRule.onAllNodesWithText("Remove").assertCountEquals(2)
    }

    @Test
    fun tappingRemoveOpensConfirmationDialogShowingCorrectCampsite() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_c1").performClick()

        composeRule.onNodeWithText("Remove Mountain View?").assertIsDisplayed()
        composeRule.onNodeWithText("Are you sure you want to remove Mountain View?", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("cancel its active reservations", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_remove_button").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_button").assertIsDisplayed()
    }

    @Test
    fun cancelDoesNotRemoveCampsite() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo)
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService
        )

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_c1").performClick()
        composeRule.onNodeWithText("Remove Mountain View?").assertIsDisplayed()

        composeRule.onNodeWithTag("cancel_remove_button").performClick()

        composeRule.onNodeWithText("Remove Mountain View?").assertDoesNotExist()
        composeRule.onNodeWithText("Mountain View").assertIsDisplayed()
        assertEquals(1, controller.campsites.size)
    }

    @Test
    fun confirmRemovesCampsiteFromAdminList() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View"),
            Campsite(id = "c2", ownerId = "owner2", name = "Lakeside Camp")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val deletionService = createDeletionService(campsiteRepo = campsiteRepo)
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = profileRepo,
            deletionService = deletionService
        )

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_c1").performClick()
        composeRule.onNodeWithTag("confirm_remove_button").performClick()

        composeRule.onNodeWithText("Remove Mountain View?").assertDoesNotExist()
        composeRule.onNodeWithText("Mountain View").assertDoesNotExist()
        composeRule.onNodeWithText("Lakeside Camp").assertIsDisplayed()
        assertEquals(1, controller.campsites.size)
        assertEquals("c2", controller.campsites.single().id)
    }

    @Test
    fun tappingCampsiteRowOpensDetailsAndDoesNotTriggerRemoval() {
        val campsites = listOf(
            Campsite(id = "c1", ownerId = "owner1", name = "Mountain View")
        )
        val campsiteRepo = FakeCampsiteRepository(campsites)
        val profileRepo = FakeProfileRepository()
        val controller = AdminController(campsiteRepo, profileRepo)
        var openedId: String? = null

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(
                    onBack = {},
                    onOpenCampsite = { openedId = it },
                    controller = controller
                )
            }
        }

        composeRule.onNodeWithText("Mountain View").performClick()

        assertEquals("c1", openedId)
        composeRule.onNodeWithText("Remove Mountain View?").assertDoesNotExist()
    }

    @Test
    fun failedRemovalDisplaysErrorAndPermitsRetry() {
        val campsite = Campsite(id = "c1", ownerId = "owner1", name = "Mountain View")
        val fakeRepo = FakeCampsiteRepository(listOf(campsite))
        var shouldFail = true
        val failingRepo = object : CampsiteRepository by fakeRepo {
            override suspend fun removeCampsite(id: String) {
                if (shouldFail) throw IllegalStateException("Database error")
                fakeRepo.removeCampsite(id)
            }
        }
        val deletionService = createDeletionService(campsiteRepo = failingRepo)
        val controller = AdminController(
            campsiteRepository = failingRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService
        )

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        // Tap Remove on row and confirm
        composeRule.onNodeWithTag("button_remove_c1").performClick()
        composeRule.onNodeWithTag("confirm_remove_button").performClick()

        // Error is displayed and dialog remains visible
        composeRule.onNodeWithTag("removal_error").assertIsDisplayed()
        composeRule.onNodeWithText("Unable to remove campsite.").assertIsDisplayed()
        composeRule.onNodeWithText("Mountain View").assertIsDisplayed()

        // Fix repository and retry via the existing Remove button without re-selecting campsite
        shouldFail = false
        composeRule.onNodeWithTag("confirm_remove_button").performClick()

        // Success: dialog dismissed, campsite removed from list
        composeRule.onNodeWithText("Remove Mountain View?").assertDoesNotExist()
        composeRule.onNodeWithText("Mountain View").assertDoesNotExist()
        assertTrue(controller.campsites.isEmpty())
    }

    @Test
    fun repeatedConfirmationDoesNotInitiateDuplicateRemovals() {
        val campsite = Campsite(id = "c1", ownerId = "owner1", name = "Mountain View")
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
        val controller = AdminController(
            campsiteRepository = slowRepo,
            profileRepository = FakeProfileRepository(),
            deletionService = deletionService
        )

        composeRule.setContent {
            VipersTheme {
                BrowseCampsitesScreen(onBack = {}, controller = controller)
            }
        }

        composeRule.onNodeWithTag("button_remove_c1").performClick()

        // Click remove to start removal
        composeRule.onNodeWithTag("confirm_remove_button").performClick()

        // While removing, confirm button is disabled and progress is shown
        composeRule.onNodeWithTag("confirm_remove_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("removal_progress").assertIsDisplayed()

        // Repeated clicks on disabled button do nothing
        composeRule.onNodeWithTag("confirm_remove_button").performClick()

        // Unblock removal
        gate.complete(Unit)

        // Ensure exactly 1 removal was initiated
        composeRule.waitUntil(5_000) { controller.campsites.isEmpty() }
        assertEquals(1, removeCalls)
    }
}
