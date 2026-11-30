/*
 * CampsiteDetailsScreen.kt
 * The entrant's view of one campsite (mockups E05 and E05b, US 01.01.05, US 01.01.06), opened by
 * tapping a search result on Home: all its details, the lottery they can join with its registration
 * deadline, and an action to join the waiting list. A winner's Reserve button opens the Reserve
 * screen (US 01.04.01). Entrants with a completed stay can rate the campsite (mockup E09,
 * US 01.13.01) and post a review (US 01.13.02). CampsiteDetailsController loads the data.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Surface
import com.example.vipers.ui.theme.Border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vipers.domain.model.Campsite
import com.example.vipers.domain.model.EntryStatus
import com.example.vipers.domain.model.Lottery
import com.example.vipers.domain.model.LotteryEntry
import com.example.vipers.ui.common.FullPhoto
import com.example.vipers.ui.common.TopBar
import com.example.vipers.ui.theme.Divider
import com.example.vipers.ui.theme.GreenFill
import com.example.vipers.ui.theme.Primary
import com.example.vipers.ui.theme.TextMain
import com.example.vipers.ui.theme.TextMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Campsite Details screen (mockups E05, E05b): the campsite's photo, name, location, guests,
 * price and rating, its active lottery or "No active lottery", then its description, tags,
 * region, rules and cancellation policy. Tests pass their own [controller] with fake repositories.
 *
 * @param campsiteId ID of the campsite being viewed.
 * @param onBack Called when pressing back; Home keeps its search text.
 * @param onJoinClick Called when tapping the join action; navigates to the lottery details screen.
 * @param onReserve Called with the won lottery's ID when tapping Reserve (US 01.04.01).
 * @param isAdmin True if viewed by an admin, enabling review removal (US 03.10.01).
 * @param controller ViewModel that loads the campsite and its active lottery.
 * @param rateController ViewModel that manages rating eligibility and submission (US 01.13.01).
 */
@Composable
fun CampsiteDetailsScreen(
    campsiteId: String,
    onBack: () -> Unit,
    onJoinClick: (String) -> Unit = {},
    onReserve: (String) -> Unit = {},
    isAdmin: Boolean = false,
    controller: CampsiteDetailsController =
        viewModel(factory = CampsiteDetailsController.factory(campsiteId)),
    rateController: RateCampsiteController =
        viewModel(factory = RateCampsiteController.factory(campsiteId)),
) {
    var showRateDialog by remember { mutableStateOf(false) }
    var reviewToRemove by remember { mutableStateOf<CampsiteReviewItem?>(null) }
    var ratingToRemove by remember { mutableStateOf<CampsiteRatingItem?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                controller.loadData()
                rateController.loadData()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val campsite = controller.campsite

    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(title = "Campsite", onBack = onBack)

        when {
            controller.loading && campsite == null ->
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            controller.error != null -> Text(controller.error!!, Modifier.padding(16.dp))
            campsite == null -> Text("Campsite not found.", Modifier.padding(16.dp))
            else -> Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // the whole promo photo, or a placeholder if there's none (US 02.01.02b)
                FullPhoto(
                    campsite.imageId,
                    contentDescription = "Campsite photo",
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("details_photo"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        campsite.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(campsite.summaryText(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ratingWithCount(campsite),
                            modifier = Modifier.testTag("campsite_rating"),
                        )
                        if (rateController.canRate) {
                            TextButton(
                                onClick = { showRateDialog = true },
                                modifier = Modifier.testTag("button_rate_campsite"),
                            ) {
                                Text("Rate", color = Primary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                LotteryBox(
                    lottery = controller.activeLottery,
                    userEntry = controller.userEntry,
                    spotsLeft = controller.spotsLeft,
                    isOwner = controller.isOwner,
                    isJoined = controller.isJoined,
                    isFull = controller.isFull,
                    onJoinClick = onJoinClick,
                    onReserve = onReserve,
                )
                if (controller.otherOpenLotteries.isNotEmpty()) {
                    OtherOpenLotteriesSection(
                        lotteries = controller.otherOpenLotteries,
                        onLotteryClick = onJoinClick,
                    )
                }
                CampsiteDetails(campsite, showSummary = false)
                CampsiteMapButton(campsite, Modifier.fillMaxWidth())

                ReviewsSection(
                    reviews = controller.reviews,
                    isAdmin = isAdmin,
                    error = controller.removeReviewError,
                    onRemoveReview = { reviewToRemove = it },
                )

                if (isAdmin) {
                    AdminRatingsSection(
                        ratings = controller.ratings,
                        error = controller.removeRatingError,
                        onRemoveRating = { ratingToRemove = it },
                    )
                }

                if (reviewToRemove != null) {
                    AlertDialog(
                        onDismissRequest = { reviewToRemove = null },
                        title = {
                            Text(
                                "Remove review?",
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("dialog_remove_review_title"),
                            )
                        },
                        text = {
                            Text(
                                "Are you sure you want to remove this review?",
                                modifier = Modifier.testTag("dialog_remove_review_text"),
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val target = reviewToRemove
                                    if (target != null) {
                                        controller.removeReview(target.userId)
                                        reviewToRemove = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                modifier = Modifier.testTag("confirm_remove_review_button"),
                            ) {
                                Text("Remove")
                            }
                        },
                        dismissButton = {
                            OutlinedButton(
                                onClick = { reviewToRemove = null },
                                modifier = Modifier.testTag("cancel_remove_review_button"),
                            ) {
                                Text("Cancel")
                            }
                        },
                        modifier = Modifier.testTag("dialog_remove_review"),
                    )
                }

                if (ratingToRemove != null) {
                    AlertDialog(
                        onDismissRequest = { ratingToRemove = null },
                        title = {
                            Text(
                                "Remove rating?",
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("dialog_remove_rating_title"),
                            )
                        },
                        text = {
                            Text(
                                "Are you sure you want to remove this rating? The campsite's " +
                                    "average rating will be updated.",
                                modifier = Modifier.testTag("dialog_remove_rating_text"),
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val target = ratingToRemove
                                    if (target != null) {
                                        controller.removeRating(target.userId)
                                        ratingToRemove = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                modifier = Modifier.testTag("confirm_remove_rating_button"),
                            ) {
                                Text("Remove")
                            }
                        },
                        dismissButton = {
                            OutlinedButton(
                                onClick = { ratingToRemove = null },
                                modifier = Modifier.testTag("cancel_remove_rating_button"),
                            ) {
                                Text("Cancel")
                            }
                        },
                        modifier = Modifier.testTag("dialog_remove_rating"),
                    )
                }

                if (showRateDialog) {
                    RateCampsiteDialog(
                        campsiteName = campsite.name,
                        controller = rateController,
                        onDismiss = {
                            showRateDialog = false
                            controller.loadData()
                        },
                    )
                }
            }
        }
    }
}

/** Displays campsite ratings with Remove actions for admins (US 03.09.01). */
@Composable
private fun AdminRatingsSection(
    ratings: List<CampsiteRatingItem>,
    error: String? = null,
    onRemoveRating: (CampsiteRatingItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_ratings_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Ratings",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("admin_ratings_title"),
        )

        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .testTag("remove_rating_error"),
            )
        }

        if (ratings.isEmpty()) {
            Text(
                text = "No ratings yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted,
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .testTag("no_ratings_text"),
            )
        } else {
            for (item in ratings) {
                AdminRatingItemCard(
                    rating = item,
                    onRemove = { onRemoveRating(item) },
                )
            }
        }
    }
}

@Composable
private fun AdminRatingItemCard(
    rating: CampsiteRatingItem,
    onRemove: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rating_item_${rating.userId}"),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, color = Border),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rating.authorName.ifBlank { "Anonymous" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("rating_author_${rating.userId}"),
                )
                Text(
                    text = "★ ${rating.stars} / 5",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFF5A623),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("rating_stars_${rating.userId}"),
                )
            }

            Button(
                onClick = onRemove,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("button_remove_rating_${rating.userId}"),
            ) {
                Text("Remove")
            }
        }
    }
}

/**
 * Displays the list of entrant reviews for this campsite (mockup E05, US 01.13.02).
 * Shows author name, star rating, formatted date, and review text.
 */
@Composable
private fun ReviewsSection(
    reviews: List<CampsiteReviewItem>,
    isAdmin: Boolean = false,
    error: String? = null,
    onRemoveReview: (CampsiteReviewItem) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("reviews_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Reviews",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("reviews_section_title"),
        )

        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .testTag("remove_review_error"),
            )
        }

        if (reviews.isEmpty()) {
            Text(
                text = "No reviews yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted,
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .testTag("no_reviews_text"),
            )
        } else {
            for (review in reviews) {
                ReviewCard(
                    review = review,
                    isAdmin = isAdmin,
                    onRemove = { onRemoveReview(review) },
                )
            }
        }
    }
}

@Composable
private fun ReviewCard(
    review: CampsiteReviewItem,
    isAdmin: Boolean = false,
    onRemove: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(8.dp),
            )
            .padding(12.dp)
            .testTag("review_item_${review.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = review.authorName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("review_author"),
                )
                Text(
                    text = "★ ${review.stars}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFF5A623),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("review_stars"),
                )
            }
            if (review.createdAt > 0L) {
                Text(
                    text = formatReviewDate(review.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    modifier = Modifier.testTag("review_date"),
                )
            }
        }

        Text(
            text = review.reviewText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("review_text"),
        )

        if (isAdmin) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = onRemove,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("button_remove_review_${review.userId}"),
                ) {
                    Text("Remove")
                }
            }
        }
    }
}

/** Formats a timestamp in ms to "MMM d, yyyy" format. */
internal fun formatReviewDate(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    val date = Date(timestamp)
    return SimpleDateFormat("MMM d, yyyy", Locale.US).format(date)
}

/** The rating as on mockup E05, e.g. "★ 4.5 (12)", or "No ratings yet". */
private fun ratingWithCount(campsite: Campsite): String {
    if (campsite.ratingCount == 0) return campsite.ratingText()
    return "${campsite.ratingText()} (${campsite.ratingCount})"
}

/**
 * The green box with the active [lottery]'s registration deadline, remaining waiting list spots,
 * nights, and waiting list action (E05), a grey "No active lottery" box when there is none (E05b),
 * or the entrant's draw results after a completed draw (E07b, E07c). A winner's Reserve button
 * calls [onReserve] with the lottery's ID (US 01.04.01).
 */
@Composable
private fun LotteryBox(
    lottery: Lottery?,
    userEntry: LotteryEntry? = null,
    spotsLeft: Int? = null,
    isOwner: Boolean = false,
    isJoined: Boolean = false,
    isFull: Boolean = false,
    onJoinClick: (String) -> Unit = {},
    onReserve: (String) -> Unit = {},
) {
    val now = System.currentTimeMillis()
    val isLost = userEntry?.status == EntryStatus.LOST
    val isWon = userEntry?.status == EntryStatus.WON && lottery?.drawnAt != null
    val isExpired = isWon && userEntry?.isExpired(lottery!!, now) == true
    val boxColor = if (lottery != null && !isLost && !isExpired) GreenFill else Divider

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(boxColor, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("lottery_box"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when {
            lottery == null -> {
                Text("No active lottery", color = TextMuted, fontWeight = FontWeight.SemiBold)
            }
            isWon -> {
                if (isExpired) {
                    Text(
                        "This offer has expired",
                        color = TextMuted,
                        fontWeight = FontWeight.SemiBold,
                    )
                    lottery.nightsDescription?.let { nights ->
                        Text(
                            "Available: $nights",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                    }
                } else {
                    Text(
                        "You won! Reserve by ${formatDate(lottery.bookingEnd)}",
                        color = Primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    lottery.nightsDescription?.let { nights ->
                        Text(
                            "Available: $nights",
                            style = MaterialTheme.typography.bodySmall,
                            color = Primary,
                        )
                    }
                    Button(
                        onClick = { onReserve(lottery.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .testTag("reserve_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text("Reserve")
                    }
                }
            }
            isLost -> {
                Text(
                    "Not selected this time",
                    color = TextMain,
                    fontWeight = FontWeight.SemiBold,
                )
                if (lottery.drawnAt != null) {
                    Text(
                        "The draw ran on ${formatDate(lottery.drawnAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                lottery.nightsDescription?.let { nights ->
                    Text(
                        "Available: $nights",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
            }
            else -> {
                val headline = if (spotsLeft != null) {
                    val spotsText = if (spotsLeft == 1) "1 spot left" else "$spotsLeft spots left"
                    "Lottery open until ${formatDate(lottery.registrationEnd)} · $spotsText"
                } else {
                    "Lottery open until ${formatDate(lottery.registrationEnd)}"
                }
                Text(
                    headline,
                    color = Primary,
                    fontWeight = FontWeight.SemiBold,
                )
                lottery.nightsDescription?.let { nights ->
                    Text(
                        "Available: $nights",
                        style = MaterialTheme.typography.bodySmall,
                        color = Primary,
                    )
                }
                if (!isOwner) {
                    when {
                        isJoined -> {
                            Button(
                                onClick = { onJoinClick(lottery.id) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .testTag("joined_lottery_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                            ) {
                                Text("On Waiting List · View")
                            }
                        }
                        isFull -> {
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .testTag("full_lottery_button"),
                            ) {
                                Text("Waiting List Full")
                            }
                        }
                        else -> {
                            Button(
                                onClick = { onJoinClick(lottery.id) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .testTag("join_lottery_button"),
                            ) {
                                Text("Join Waiting List")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Links to additional open lotteries covering this campsite via [onLotteryClick]. */
@Composable
private fun OtherOpenLotteriesSection(
    lotteries: List<Lottery>,
    onLotteryClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("other_open_lotteries_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Other open lotteries",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        lotteries.forEach { lottery ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GreenFill, RoundedCornerShape(10.dp))
                    .clickable { onLotteryClick(lottery.id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("other_open_lottery_${lottery.id}"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "Open until ${formatDate(lottery.registrationEnd)}",
                        color = Primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    lottery.nightsDescription?.let { nights ->
                        Text(
                            "Available: $nights",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMain,
                        )
                    }
                }
                Text(
                    "View",
                    color = Primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
