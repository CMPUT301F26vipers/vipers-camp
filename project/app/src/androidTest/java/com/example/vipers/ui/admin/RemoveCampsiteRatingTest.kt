/*
 * RemoveCampsiteRatingTest.kt
 * Connected acceptance tests for US 03.09.01: Remove Campsite Ratings (Admin) (A10).
 * Verifies that:
 * AC 1: Admin opening campsite details sees each rating with a Remove action,
 *       and confirms before it is removed.
 * AC 2: Removed rating no longer counts in the campsite's average rating.
 * AC 3: Only admins see this action.
 * Uses fake repositories, so tests run on the emulator without touching remote Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vipers.AppContainer
import com.example.vipers.CampApp
import com.example.vipers.data.fake.FakeCampsiteRepository
import com.example.vipers.data.fake.FakeImageRepository
import com.example.vipers.data.fake.FakeLotteryRepository
import com.example.vipers.data.fake.FakeMessageRepository
import com.example.vipers.data.fake.FakeNotificationRepository
import com.example.vipers.data.fake.FakeProfileRepository
import com.example.vipers.data.fake.FakeRatingRepository
import com.example.vipers.data.fake.FakeReservationRepository
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.Rating
import com.example.vipers.domain.model.Region
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.ui.campsites.CampsiteDetailsController
import com.example.vipers.ui.campsites.CampsiteDetailsScreen
import com.example.vipers.ui.campsites.RateCampsiteController
import com.example.vipers.ui.theme.VipersTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class RemoveCampsiteRatingTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val adminUserId = "admin-jordan"
    private val spamUserId = "entrant-spammer"
    private val normalUserId = "entrant-bob"

    private val sampleCampsite = Campsite(
        id = "campsite-jasper",
        ownerId = "owner-priya",
        name = "Jasper Lakeside Sites",
        address = "Jasper, AB",
        region = Region.JASPER,
        maxOccupancy = 6,
        pricePerNightCents = 6000,
        rules = "Quiet hours 10 PM to 7 AM",
        cancellationPolicy = "Free cancellation up to 48 hours before check-in.",
        ratingSum = 6,
        ratingCount = 2,
    )

    private val spamRating = Rating(
        id = "campsite-jasper_$spamUserId",
        campsiteId = sampleCampsite.id,
        userId = spamUserId,
        stars = 1,
        ratingRemoved = false,
    )

    private val validRating = Rating(
        id = "campsite-jasper_$normalUserId",
        campsiteId = sampleCampsite.id,
        userId = normalUserId,
        stars = 5,
        ratingRemoved = false,
    )

    private val profiles = listOf(
        UserProfile(id = adminUserId, name = "Jordan Admin", isAdmin = true),
        UserProfile(id = spamUserId, name = "Spam User"),
        UserProfile(id = normalUserId, name = "Bob Jones"),
    )

    private fun setContainer(
        campsiteRepo: FakeCampsiteRepository,
        ratingRepo: FakeRatingRepository,
        profileRepo: FakeProfileRepository,
    ) {
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as CampApp
        app.container = AppContainer(
            deviceId = adminUserId,
            profileRepository = profileRepo,
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            reservationRepository = FakeReservationRepository(),
            messageRepository = FakeMessageRepository(),
            notificationRepository = FakeNotificationRepository(),
            imageRepository = FakeImageRepository(),
            ratingRepository = ratingRepo,
        )
    }

    @Test
    fun ac1_adminSeesRatingsWithRemoveButton_andConfirmsRemoval() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(
            campsiteRepository = campsiteRepo,
            initial = listOf(spamRating, validRating),
        )
        val profileRepo = FakeProfileRepository(profiles)
        setContainer(campsiteRepo, ratingRepo, profileRepo)

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = adminUserId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    isAdmin = true,
                    controller = controller,
                )
            }
        }

        // AC 1: Admin sees Admin Ratings section and Remove button for spam user
        composeRule.onNodeWithTag("admin_ratings_section")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag("button_remove_rating_$spamUserId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        // Confirmation dialog appears
        composeRule.onNodeWithTag("dialog_remove_rating")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("dialog_remove_rating_title")
            .assertIsDisplayed()

        // Confirm removal
        composeRule.onNodeWithTag("confirm_remove_rating_button")
            .performClick()

        // Dialog disappears and spam rating is no longer displayed
        composeRule.onNodeWithTag("dialog_remove_rating")
            .assertDoesNotExist()
        composeRule.onNodeWithTag("button_remove_rating_$spamUserId")
            .assertDoesNotExist()

        // Valid rating for Bob Jones remains
        composeRule.onNodeWithTag("button_remove_rating_$normalUserId")
            .assertIsDisplayed()

        // AC 2: Removed rating no longer counts in average (now 5 / 1 = 5.0)
        runBlocking {
            val updatedCampsite = campsiteRepo.getCampsite(sampleCampsite.id)
            assertNotNull(updatedCampsite)
            assertEquals(5, updatedCampsite?.ratingSum)
            assertEquals(1, updatedCampsite?.ratingCount)
            assertEquals(5.0, updatedCampsite?.averageRating() ?: 0.0, 0.01)

            // Rating document is marked removed
            val removedRating = ratingRepo.getRating(sampleCampsite.id, spamUserId)
            assertNull(removedRating)
        }
    }

    @Test
    fun ac1_adminCancelsRemoval_ratingRemains() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(
            campsiteRepository = campsiteRepo,
            initial = listOf(spamRating),
        )
        val profileRepo = FakeProfileRepository(profiles)
        setContainer(campsiteRepo, ratingRepo, profileRepo)

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = adminUserId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    isAdmin = true,
                    controller = controller,
                )
            }
        }

        composeRule.onNodeWithTag("button_remove_rating_$spamUserId")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithTag("dialog_remove_rating")
            .assertIsDisplayed()

        // Cancel removal
        composeRule.onNodeWithTag("cancel_remove_rating_button")
            .performClick()

        // Dialog closes, rating button remains
        composeRule.onNodeWithTag("dialog_remove_rating")
            .assertDoesNotExist()
        composeRule.onNodeWithTag("button_remove_rating_$spamUserId")
            .assertIsDisplayed()

        // Stats remain untouched
        runBlocking {
            val campsite = campsiteRepo.getCampsite(sampleCampsite.id)
            assertEquals(6, campsite?.ratingSum)
            assertEquals(2, campsite?.ratingCount)
        }
    }

    @Test
    fun ac3_nonAdminDoesNotSeeRemoveActions() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(
            campsiteRepository = campsiteRepo,
            initial = listOf(spamRating),
        )
        val profileRepo = FakeProfileRepository(profiles)
        setContainer(campsiteRepo, ratingRepo, profileRepo)

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = normalUserId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    isAdmin = false,
                    controller = controller,
                )
            }
        }

        // AC 3: Only admins see this action
        composeRule.onNodeWithTag("admin_ratings_section")
            .assertDoesNotExist()
        composeRule.onNodeWithTag("button_remove_rating_$spamUserId")
            .assertDoesNotExist()
    }
}
