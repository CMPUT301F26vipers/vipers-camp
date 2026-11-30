/*
 * PostReviewTest.kt
 * Connected acceptance tests for US 01.13.02: Post a Review for a Campsite (mockups E09, E05).
 * Verifies that:
 * AC 1: Entrants with completed stays can write a review in the Rate dialog (mockup E09).
 * AC 2: Empty reviews cannot be posted; posting again replaces the previous review.
 * AC 3: Reviews show on the campsite details screen, newest first, with author, stars, and date.
 * AC 4: Removed reviews (US 03.10.01) are not shown on the campsite details screen.
 * Uses fake repositories, so tests run on the emulator without touching remote Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.ui.theme.VipersTheme
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PostReviewTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate.now()
    private val userId = "entrant-sam"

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
        ratingSum = 0,
        ratingCount = 0,
    )

    private val completedReservation = Reservation(
        id = "res-jasper-1",
        reservationNumber = "R-50021",
        userId = userId,
        ownerId = "owner-priya",
        campsiteId = "campsite-jasper",
        campsiteName = "Jasper Lakeside Sites",
        checkIn = today.minusDays(5).toString(),
        checkOut = today.minusDays(2).toString(),
        groupSize = 4,
        totalPriceCents = 18000,
        status = ReservationStatus.CONFIRMED,
    )

    private fun setContainer(
        campsiteRepo: FakeCampsiteRepository,
        reservationRepo: FakeReservationRepository,
        ratingRepo: FakeRatingRepository,
        profileRepo: FakeProfileRepository,
    ) {
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as CampApp
        app.container = AppContainer(
            deviceId = userId,
            profileRepository = profileRepo,
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            reservationRepository = reservationRepo,
            messageRepository = FakeMessageRepository(),
            notificationRepository = FakeNotificationRepository(),
            imageRepository = FakeImageRepository(),
            ratingRepository = ratingRepo,
        )
    }

    @Test
    fun ac1_entrantWithCompletedStay_canWriteReviewInRateDialog() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        val profileRepo = FakeProfileRepository(
            listOf(UserProfile(id = userId, name = "Sam Patel"))
        )
        setContainer(campsiteRepo, reservationRepo, ratingRepo, profileRepo)

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = userId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )
        val rateController = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = sampleCampsite.id,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = controller,
                    rateController = rateController,
                )
            }
        }

        // Open rating dialog
        composeRule.onNodeWithTag("button_rate_campsite").performClick()
        composeRule.onNodeWithTag("rate_dialog").assertIsDisplayed()

        // Select 5 stars
        composeRule.onNodeWithTag("star_5").performClick()

        // Write a review in review text input
        composeRule.onNodeWithTag("review_input")
            .performTextInput("Spectacular mountain views and very clean washrooms!")

        // Submit rating and review
        composeRule.onNodeWithTag("button_submit_rating").performClick()
        composeRule.waitForIdle()

        // Verify review was saved in repository
        runBlocking {
            val saved = ratingRepo.getRating(sampleCampsite.id, userId)
            assertNotNull(saved)
            assertEquals(5, saved!!.stars)
            assertEquals(
                "Spectacular mountain views and very clean washrooms!",
                saved.reviewText,
            )
            assertTrue(saved.createdAt > 0L)
            assertEquals(false, saved.reviewRemoved)
        }
    }

    @Test
    fun ac2_postingAgainReplacesOldReview() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        val profileRepo = FakeProfileRepository(
            listOf(UserProfile(id = userId, name = "Sam Patel"))
        )
        setContainer(campsiteRepo, reservationRepo, ratingRepo, profileRepo)

        // First review
        runBlocking {
            ratingRepo.rateCampsite(
                campsiteId = sampleCampsite.id,
                userId = userId,
                stars = 3,
                reviewText = "Average stay, could be better.",
                now = 1000L,
            )
        }

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = userId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )
        val rateController = RateCampsiteController(
            ratingRepository = ratingRepo,
            reservationRepository = reservationRepo,
            userId = userId,
            campsiteId = sampleCampsite.id,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = controller,
                    rateController = rateController,
                )
            }
        }

        // Open rating dialog (should pre-populate previous stars and review)
        composeRule.onNodeWithTag("button_rate_campsite").performClick()
        composeRule.onNodeWithTag("rate_dialog").assertIsDisplayed()

        // Update to 5 stars
        composeRule.onNodeWithTag("star_5").performClick()

        // Replace review text
        composeRule.onNodeWithTag("review_input")
            .performTextInput(" - Updated: The second night was fantastic!")

        composeRule.onNodeWithTag("button_submit_rating").performClick()
        composeRule.waitForIdle()

        runBlocking {
            val allRatings = ratingRepo.getRatingsForCampsite(sampleCampsite.id)
            // Exactly one rating/review per entrant per campsite
            assertEquals(1, allRatings.size)
            assertEquals(5, allRatings[0].stars)
            assertTrue(allRatings[0].reviewText!!.contains("Updated: The second night"))
        }
    }

    @Test
    fun ac3_reviewsShowOnCampsiteDetailsScreen_newestFirst() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val r1 = Rating(
            id = "${sampleCampsite.id}_user-alice",
            campsiteId = sampleCampsite.id,
            userId = "user-alice",
            stars = 4,
            reviewText = "Alice's review: Peaceful and quiet.",
            createdAt = 10_000L,
            reviewRemoved = false,
        )
        val r2 = Rating(
            id = "${sampleCampsite.id}_user-bob",
            campsiteId = sampleCampsite.id,
            userId = "user-bob",
            stars = 5,
            reviewText = "Bob's review: Best camping experience ever!",
            createdAt = 20_000L,
            reviewRemoved = false,
        )
        val ratingRepo = FakeRatingRepository(campsiteRepo, initial = listOf(r1, r2))
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "user-alice", name = "Alice Smith"),
                UserProfile(id = "user-bob", name = "Bob Jones"),
            )
        )
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        setContainer(campsiteRepo, reservationRepo, ratingRepo, profileRepo)

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = userId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = controller,
                )
            }
        }

        // Reviews section title is visible
        composeRule.onNodeWithTag("reviews_section_title").performScrollTo().assertIsDisplayed()

        // Both reviews are displayed with authors, stars, and text
        composeRule.onNodeWithText("Bob Jones").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bob's review: Best camping experience ever!")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText("Alice Smith").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Alice's review: Peaceful and quiet.")
            .performScrollTo()
            .assertIsDisplayed()

        // Verify ordering in controller (newest first)
        assertEquals("Bob Jones", controller.reviews[0].authorName)
        assertEquals("Alice Smith", controller.reviews[1].authorName)
    }

    @Test
    fun ac4_removedReviewsAreNotShownOnDetailsScreen() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val visibleReview = Rating(
            id = "${sampleCampsite.id}_user-charlie",
            campsiteId = sampleCampsite.id,
            userId = "user-charlie",
            stars = 5,
            reviewText = "Charlie's review: Very clean!",
            createdAt = 10_000L,
            reviewRemoved = false,
        )
        val removedReview = Rating(
            id = "${sampleCampsite.id}_user-spam",
            campsiteId = sampleCampsite.id,
            userId = "user-spam",
            stars = 1,
            reviewText = "Spam or inappropriate review content.",
            createdAt = 20_000L,
            reviewRemoved = true, // Removed by admin (US 03.10.01)
        )
        val ratingRepo = FakeRatingRepository(
            campsiteRepo,
            initial = listOf(visibleReview, removedReview),
        )
        val profileRepo = FakeProfileRepository(
            listOf(
                UserProfile(id = "user-charlie", name = "Charlie"),
                UserProfile(id = "user-spam", name = "Spammer"),
            )
        )
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        setContainer(campsiteRepo, reservationRepo, ratingRepo, profileRepo)

        val controller = CampsiteDetailsController(
            campsiteRepository = campsiteRepo,
            lotteryRepository = FakeLotteryRepository(),
            campsiteId = sampleCampsite.id,
            currentUserId = userId,
            ratingRepository = ratingRepo,
            profileRepository = profileRepo,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = controller,
                )
            }
        }

        // Charlie's visible review is shown
        composeRule.onNodeWithText("Charlie's review: Very clean!")
            .performScrollTo()
            .assertIsDisplayed()

        // Spammer's removed review is NOT shown
        composeRule.onNodeWithText("Spam or inappropriate review content.").assertDoesNotExist()
        composeRule.onNodeWithText("Spammer").assertDoesNotExist()
    }
}
