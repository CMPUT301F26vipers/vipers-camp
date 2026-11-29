/*
 * RateCampsiteTest.kt
 * Connected acceptance tests for US 01.13.01: Rate a Campsite (mockups E09, E14b).
 * Verifies that:
 * AC 1 & AC 5: Entrants with completed stays see the "Rate" option; ineligible entrants do not.
 * AC 2: Entrant selects 1 to 5 stars and submits.
 * AC 3: Rating again replaces the old one (only one rating per campsite per entrant).
 * AC 4: Average rating on Home and Details includes the new rating.
 * Mockup E14b: Past tab on My Reservations provides the Rate option for completed stays.
 * Uses fake repositories, so tests run on the emulator without touching remote Firestore.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.example.vipers.domain.model.Region
import com.example.vipers.domain.model.Reservation
import com.example.vipers.domain.model.ReservationStatus
import com.example.vipers.domain.model.UserProfile
import com.example.vipers.ui.navigation.AppNavigation
import com.example.vipers.ui.navigation.Routes
import com.example.vipers.ui.theme.VipersTheme
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class RateCampsiteTest {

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
    ) {
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as CampApp
        app.container = AppContainer(
            deviceId = userId,
            profileRepository = FakeProfileRepository(
                listOf(UserProfile(id = userId, name = "Sam Patel"))
            ),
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
    fun ac1_completedStayShowsRateOption() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        setContainer(campsiteRepo, reservationRepo, ratingRepo)

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = CampsiteDetailsController(
                        campsiteRepo,
                        FakeLotteryRepository(),
                        sampleCampsite.id,
                        userId,
                    ),
                    rateController = RateCampsiteController(
                        ratingRepo,
                        reservationRepo,
                        userId,
                        sampleCampsite.id,
                    ),
                )
            }
        }

        // AC 1: entrant with completed stay sees "Rate" button
        composeRule.onNodeWithTag("button_rate_campsite").assertIsDisplayed()
    }

    @Test
    fun ac5_ineligibleStayDoesNotShowRateOption() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val emptyReservationRepo = FakeReservationRepository()
        setContainer(campsiteRepo, emptyReservationRepo, ratingRepo)

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = CampsiteDetailsController(
                        campsiteRepo,
                        FakeLotteryRepository(),
                        sampleCampsite.id,
                        userId,
                    ),
                    rateController = RateCampsiteController(
                        ratingRepo,
                        emptyReservationRepo,
                        userId,
                        sampleCampsite.id,
                    ),
                )
            }
        }

        // AC 5: Ineligible entrant (no reservations) does not see "Rate" button
        composeRule.onNodeWithTag("button_rate_campsite").assertDoesNotExist()
    }

    @Test
    fun ac2_entrantPicksStarsAndSubmits() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        val rateController = RateCampsiteController(
            ratingRepo,
            reservationRepo,
            userId,
            sampleCampsite.id,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = CampsiteDetailsController(
                        campsiteRepo,
                        FakeLotteryRepository(),
                        sampleCampsite.id,
                        userId,
                    ),
                    rateController = rateController,
                )
            }
        }

        // Open rating dialog
        composeRule.onNodeWithTag("button_rate_campsite").performClick()
        composeRule.onNodeWithTag("rate_dialog").assertIsDisplayed()

        // Pick 4 stars
        composeRule.onNodeWithTag("star_4").performClick()
        composeRule.onNodeWithTag("star_rating_label").assertTextEquals("4 out of 5 stars")

        // Submit rating
        composeRule.onNodeWithTag("button_submit_rating").performClick()
        composeRule.waitForIdle()

        // Verify rating was saved in repository
        runBlocking {
            val saved = ratingRepo.getRating(sampleCampsite.id, userId)
            assertNotNull(saved)
            assertEquals(4, saved!!.stars)
            assertEquals("campsite-jasper_entrant-sam", saved.id)

            val updatedCampsite = campsiteRepo.getCampsite(sampleCampsite.id)!!
            assertEquals(4, updatedCampsite.ratingSum)
            assertEquals(1, updatedCampsite.ratingCount)
        }
    }

    @Test
    fun ac3_ratingAgainReplacesOldRating() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))

        // Pre-rate 2 stars
        runBlocking {
            ratingRepo.rateCampsite(sampleCampsite.id, userId, 2)
        }

        val rateController = RateCampsiteController(
            ratingRepo,
            reservationRepo,
            userId,
            sampleCampsite.id,
        )

        composeRule.setContent {
            VipersTheme {
                CampsiteDetailsScreen(
                    campsiteId = sampleCampsite.id,
                    onBack = {},
                    controller = CampsiteDetailsController(
                        campsiteRepo,
                        FakeLotteryRepository(),
                        sampleCampsite.id,
                        userId,
                    ),
                    rateController = rateController,
                )
            }
        }

        // Open rating dialog; previous rating (2 stars) should be preselected
        composeRule.onNodeWithTag("button_rate_campsite").performClick()
        composeRule.onNodeWithTag("star_rating_label").assertTextEquals("2 out of 5 stars")

        // Select 5 stars and submit
        composeRule.onNodeWithTag("star_5").performClick()
        composeRule.onNodeWithTag("star_rating_label").assertTextEquals("5 out of 5 stars")
        composeRule.onNodeWithTag("button_submit_rating").performClick()
        composeRule.waitForIdle()

        // Verify only 1 rating exists with 5 stars
        runBlocking {
            val allRatings = ratingRepo.getRatingsForCampsite(sampleCampsite.id)
            assertEquals(1, allRatings.size)
            assertEquals(5, allRatings.first().stars)

            val updatedCampsite = campsiteRepo.getCampsite(sampleCampsite.id)!!
            assertEquals(5, updatedCampsite.ratingSum)
            assertEquals(1, updatedCampsite.ratingCount)
            assertEquals(5.0, updatedCampsite.averageRating(), 0.001)
        }
    }

    @Test
    fun ac4_averageRatingIncludesNewRatingOnHomeAndDetails() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        setContainer(campsiteRepo, reservationRepo, ratingRepo)

        composeRule.setContent {
            VipersTheme { AppNavigation(isAdmin = false, onLoadDemoData = {}) }
        }

        // Initially on Home: campsite has no ratings
        composeRule.onNodeWithText("Jasper Lakeside Sites").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("No ratings yet", substring = true).assertIsDisplayed()

        // Tap campsite to open details
        composeRule.onNodeWithText("Jasper Lakeside Sites").performClick()
        composeRule.onNodeWithText("No ratings yet", substring = true).assertIsDisplayed()

        // Tap Rate and give 5 stars
        composeRule.onNodeWithTag("button_rate_campsite").performClick()
        composeRule.onNodeWithTag("star_5").performClick()
        composeRule.onNodeWithTag("button_submit_rating").performClick()
        composeRule.waitForIdle()

        // Details screen now displays updated average rating
        composeRule.onNodeWithTag("campsite_rating").assertTextContains("★ 5.0 (1)")

        // Back to Home: search card also displays updated rating
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Jasper Lakeside Sites").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("★ 5.0", substring = true).assertIsDisplayed()
    }

    @Test
    fun mockupE14b_pastTabShowsRateButtonForCompletedStays() {
        val campsiteRepo = FakeCampsiteRepository(listOf(sampleCampsite))
        val ratingRepo = FakeRatingRepository(campsiteRepo)
        val reservationRepo = FakeReservationRepository(listOf(completedReservation))
        setContainer(campsiteRepo, reservationRepo, ratingRepo)

        composeRule.setContent {
            VipersTheme { AppNavigation(isAdmin = false, onLoadDemoData = {}) }
        }

        // Navigate to Reservations -> Past tab
        composeRule.onNodeWithTag("tab_${Routes.RESERVATIONS}").performClick()
        composeRule.onNodeWithText("Past").performClick()
        composeRule.waitForIdle()

        // Completed stay displays the "Rate" button (Mockup E14b)
        composeRule.onNodeWithTag("button_rate_campsite")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        // Opens Rate Campsite dialog (Mockup E09)
        composeRule.onNodeWithTag("rate_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Rate campsite").assertIsDisplayed()
        composeRule.onNodeWithTag("star_rating_label").assertIsDisplayed()

        // Dismiss dialog
        composeRule.onNodeWithTag("button_cancel_rating").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rate_dialog").assertDoesNotExist()
    }
}
