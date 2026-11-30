/*
 * ImageDetailsScreenTest.kt
 * UI tests for ImageDetailsScreen (US 03.03.01, US 03.06.01).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakePhotoReader
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.ImageAsset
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

class ImageDetailsScreenTest {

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
    fun tappingRemoveOpensConfirmationDialog_cancelDismissesWithoutDeleting() {
        val image = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Pine Ridge", 1000L,
        ).copy(id = "img-1")
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Pine Ridge", imageId = "img-1")
        val imageRepo = FakeImageRepository(listOf(image))
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite), imageRepo)
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = imageRepo,
            deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = imageRepo),
        )
        var backCalled = false

        composeRule.setContent {
            VipersTheme {
                ImageDetailsScreen(
                    imageId = "img-1",
                    onBack = { backCalled = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_image").performClick()

        composeRule.onNodeWithText("Remove image?").assertIsDisplayed()
        composeRule.onNodeWithText("This can't be undone.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_remove_image_button").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_image_button").assertIsDisplayed()

        composeRule.onNodeWithTag("cancel_remove_image_button").performClick()

        composeRule.onNodeWithText("Remove image?").assertDoesNotExist()
        assertFalse(backCalled)
        assertNotNull(runBlocking { imageRepo.getImage("img-1") })
        assertNotNull(runBlocking { campsiteRepo.getCampsite("c1")?.imageId })
    }

    @Test
    fun failedRemovalDisplaysErrorAndPermitsRetry_thenReturnsOnSuccess() {
        val image = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Pine Ridge", 1000L,
        ).copy(id = "img-1")
        val campsite = Campsite(id = "c1", ownerId = "o1", name = "Pine Ridge", imageId = "img-1")
        val baseRepo = FakeImageRepository(listOf(image))
        var shouldFail = true
        val failingRepo = object : ImageRepository by baseRepo {
            override suspend fun deleteImage(id: String) {
                if (shouldFail) throw IllegalStateException("Firestore error")
                baseRepo.deleteImage(id)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(listOf(campsite), failingRepo)
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = failingRepo,
            deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = failingRepo),
        )
        var backCalled = false

        composeRule.setContent {
            VipersTheme {
                ImageDetailsScreen(
                    imageId = "img-1",
                    onBack = { backCalled = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_image").performClick()
        composeRule.onNodeWithTag("confirm_remove_image_button").performClick()

        composeRule.onNodeWithTag("image_removal_error").assertIsDisplayed()
        composeRule.onNodeWithText("Unable to remove image.").assertIsDisplayed()
        composeRule.onNodeWithText("Remove image?").assertIsDisplayed()
        assertFalse(backCalled)

        shouldFail = false
        composeRule.onNodeWithTag("confirm_remove_image_button").performClick()

        composeRule.waitUntil(5_000) { backCalled }
        assertTrue(backCalled)
        assertNull(runBlocking { baseRepo.getImage("img-1") })
        assertNull(runBlocking { campsiteRepo.getCampsite("c1")?.imageId })
    }

    @Test
    fun removalInProgressShowsLoadingAndDisablesActions() {
        val image = ImageAsset.fromJpeg(
            FakePhotoReader.SAMPLE_JPEG, "o1", ImageAsset.OWNER_CAMPSITE, "c1", "Pine Ridge", 1000L,
        ).copy(id = "img-1")
        val baseRepo = FakeImageRepository(listOf(image))
        val gate = CompletableDeferred<Unit>()
        val slowRepo = object : ImageRepository by baseRepo {
            override suspend fun deleteImage(id: String) {
                gate.await()
                baseRepo.deleteImage(id)
            }
        }
        val campsiteRepo = FakeCampsiteRepository(images = slowRepo)
        val controller = AdminController(
            campsiteRepository = campsiteRepo,
            profileRepository = FakeProfileRepository(),
            imageRepository = slowRepo,
            deletionService = createDeletionService(campsiteRepo = campsiteRepo, imageRepo = slowRepo),
        )
        var backCalled = false

        composeRule.setContent {
            VipersTheme {
                ImageDetailsScreen(
                    imageId = "img-1",
                    onBack = { backCalled = true },
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_image").performClick()
        composeRule.onNodeWithTag("confirm_remove_image_button").performClick()

        composeRule.onNodeWithTag("image_removal_progress").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_image_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("cancel_remove_image_button").assertIsNotEnabled()

        gate.complete(Unit)

        composeRule.waitUntil(5_000) { backCalled }
        assertNull(runBlocking { baseRepo.getImage("img-1") })
    }
}
