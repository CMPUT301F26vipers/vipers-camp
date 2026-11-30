/*
 * RemoveCampsiteReviewTest.kt
 * Connected acceptance tests for US 03.10.01: Remove Campsite Reviews (Admin) (A10, E05).
 * Verifies that:
 * AC 1: Admin opening campsite details sees each review with a Remove action,
 *       and confirms before it is removed.
 * AC 2: A removed review no longer shows on the campsite details screen.
 * AC 3: Only admins see this action.
 * Uses fake repositories, so tests run on the emulator without touching remote Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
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
import com.example.vipers.ui.theme.VipersTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RemoveCampsiteReviewTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val adminUserId = "admin-jordan"
    private val spamUserId = "entrant-alice"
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
        reviewText = "Policy violating offensive review text",
        createdAt = 1000L,
    )

    private val validRating = Rating(
        id = "campsite-jasper_$normalUserId",
        campsiteId = sampleCampsite.id,
        userId = normalUserId,
        stars = 5,
        reviewText = "Wonderful campsite and great scenery!",
        createdAt = 2000L,
    )

    private val profiles = listOf(
        UserProfile(id = adminUserId, name = "Jordan Admin", isAdmin = true),
        UserProfile(id = spamUserId, name = "Alice Smith"),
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
    fun ac1_and_ac2_adminSeesReviewWithRemoveButton_andConfirmsRemoval() {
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

        // AC 1: Admin sees the review with Remove action
        composeRule.onNodeWithTag("button_remove_review_$spamUserId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        // Confirmation dialog appears
        composeRule.onNodeWithTag("dialog_remove_review")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("dialog_remove_review_title")
            .assertIsDisplayed()

        // Confirm removal
        composeRule.onNodeWithTag("confirm_remove_review_button")
            .performClick()

        // Dialog disappears
        composeRule.onNodeWithTag("dialog_remove_review")
            .assertDoesNotExist()

        // AC 2: Removed review no longer shows on campsite details screen
        composeRule.onNodeWithTag("button_remove_review_$spamUserId")
            .assertDoesNotExist()
        composeRule.onNodeWithText("Policy violating offensive review text")
            .assertDoesNotExist()

        // Valid review for Bob Jones remains displayed
        composeRule.onNodeWithText("Wonderful campsite and great scenery!")
            .performScrollTo()
            .assertIsDisplayed()

        // Soft delete verified in repository (stars remain, reviewRemoved is true)
        runBlocking {
            val rating = ratingRepo.getRating(sampleCampsite.id, spamUserId)
            assertTrue(rating?.reviewRemoved == true)
            assertEquals(1, rating?.stars)
            assertFalse(rating?.hasVisibleReview == true)
        }
    }

    @Test
    fun ac1_adminCancelsRemoval_reviewRemains() {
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

        composeRule.onNodeWithTag("button_remove_review_$spamUserId")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithTag("dialog_remove_review")
            .assertIsDisplayed()

        // Cancel removal
        composeRule.onNodeWithTag("cancel_remove_review_button")
            .performClick()

        // Dialog closes, review remains visible
        composeRule.onNodeWithTag("dialog_remove_review")
            .assertDoesNotExist()
        composeRule.onNodeWithTag("button_remove_review_$spamUserId")
            .assertIsDisplayed()

        runBlocking {
            val rating = ratingRepo.getRating(sampleCampsite.id, spamUserId)
            assertFalse(rating?.reviewRemoved == true)
            assertTrue(rating?.hasVisibleReview == true)
        }
    }

    @Test
    fun ac3_nonAdminDoesNotSeeRemoveAction() {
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

        // AC 3: Non-admin sees the review text, but NOT the Remove button
        composeRule.onNodeWithText("Policy violating offensive review text")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag("button_remove_review_$spamUserId")
            .assertDoesNotExist()
    }
}
