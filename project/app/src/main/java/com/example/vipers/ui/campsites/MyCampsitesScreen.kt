/*
 * MyCampsitesScreen.kt
 *
 * The Campsites tab (mockup O01, US 02.03.01). Displays the list of campsites owned by the current
 * user, each with a small copy of its promo photo (US 02.01.02b) and real lottery status.
 * Sent Notifications opens the owner's sent list (US 02.10.02).
 *
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vipers.R
import com.example.vipers.domain.model.Campsite
import com.example.vipers.ui.common.Placeholder
import com.example.vipers.ui.common.SavedPhoto
import com.example.vipers.ui.common.TopBar
import com.example.vipers.ui.theme.Border
import com.example.vipers.ui.theme.Shapes

/** The user's own campsites. The "+" in the top bar calls [onAddCampsite]. */
@Composable
fun MyCampsitesScreen(
    onAddCampsite: () -> Unit,
    onOpenReservations: () -> Unit,
    onOpenSent: () -> Unit,
    onOpenCampsite: (String) -> Unit,
    viewModel: MyCampsitesController = viewModel(factory = MyCampsitesController.Factory)
) {
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(
            title = "My Campsites",
            actions = {
                IconButton(onClick = onAddCampsite) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = "Add campsite")
                }
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedButton(
                onClick = onOpenReservations,
                modifier = Modifier.weight(1f).height(50.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                Text(
                    text = "Reservations",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            OutlinedButton(
                onClick = onOpenSent,
                modifier = Modifier.weight(1f).height(50.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                Text(
                    text = "Sent Notifications",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // reload each time the screen opens, so a campsite just added shows up
        LaunchedEffect(Unit) { viewModel.loadCampsites() }
        val campsites = viewModel.campsites

        when {
            viewModel.loading && campsites.isEmpty() && viewModel.error == null -> {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            viewModel.error != null && campsites.isEmpty() -> {
                Text(
                    text = viewModel.error!!,
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            campsites.isEmpty() -> {
                Placeholder("You haven't listed any campsites yet.")
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(campsites) { campsite ->
                        CampsiteItem(
                            campsite = campsite,
                            lotteryStatus = viewModel.lotteryStatuses[campsite.id] ?: "No lottery",
                            onClick = { onOpenCampsite(campsite.id) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Displays a summary card for a single campsite, matching mockup O01.
 * Includes promo photo thumbnail, campsite name, address and real lottery status, and chevron icon.
 *
 * @param campsite The [Campsite] data object to display.
 * @param lotteryStatus Current lottery status label (mockup O01).
 * @param onClick Callback triggered when the user taps anywhere on the card.
 */
@Composable
fun CampsiteItem(
    campsite: Campsite,
    lotteryStatus: String = "No lottery",
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = Shapes.medium,
        border = BorderStroke(1.dp, color = Border),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // the campsite's promo photo, or a placeholder if it has none (US 02.01.02b)
            SavedPhoto(
                campsite.imageId,
                contentDescription = "Photo of ${campsite.name}",
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(56.dp),
                placeholderIcon = R.drawable.ic_campsite,
            )

            Spacer(modifier = Modifier.width(16.dp))

            // Text Details
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = campsite.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = if (campsite.address.isNotBlank()) {
                        "${campsite.address} · Lottery status: $lotteryStatus"
                    } else {
                        "Lottery status: $lotteryStatus"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Chevron Icon replaced with local drawable
            Icon(
                painter = painterResource(id = R.drawable.ic_chevron_right),
                contentDescription = "View details",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}