/*
 * BrowseCampsitesScreen.kt
 * Shows the list of campsites for admins, with campsite removal (US 03.01.01, US 03.04.01, mockup A02, A03).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vipers.domain.model.Campsite
import com.example.vipers.ui.common.TopBar
import com.example.vipers.ui.theme.Border
import com.example.vipers.ui.theme.GreenFill
import com.example.vipers.ui.theme.Shapes

/** Displays campsites for admin browsing. */
@Composable
fun BrowseCampsitesScreen(
    onBack: () -> Unit,
    onOpenCampsite: (String) -> Unit = {},
    controller: AdminController = viewModel(factory = AdminController.Factory)
) {
    var searchText by rememberSaveable { mutableStateOf("") }
    var campsiteToRemove by remember { mutableStateOf<Campsite?>(null) }

    LaunchedEffect(controller.removeSuccess) {
        if (controller.removeSuccess) {
            campsiteToRemove = null
            controller.clearRemovalState()
        }
    }

    val filteredCampsites = controller.campsites.filter {
        it.matchesSearch(searchText)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        TopBar(title = "All Campsites", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = "Search",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                placeholder = { Text("Search campsites") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }

        when {
            controller.isLoading && controller.campsites.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            controller.loadFailed && controller.campsites.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Could not load campsites.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.padding(8.dp))
                    Button(onClick = { controller.loadCampsites() }) {
                        Text("Retry")
                    }
                }
            }
            filteredCampsites.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchText.isBlank()) {
                            "No campsites found."
                        } else {
                            "No matching campsites."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredCampsites, key = { it.id }) { campsite ->
                        BrowseCampsiteItem(
                            campsite = campsite,
                            ownerName = controller.getOwnerName(campsite.ownerId),
                            onClick = { onOpenCampsite(campsite.id) },
                            onRemove = {
                                controller.clearRemovalState()
                                campsiteToRemove = campsite
                            }
                        )
                    }
                }
            }
        }
    }

    if (campsiteToRemove != null) {
        val campsite = campsiteToRemove!!
        RemoveCampsiteDialog(
            campsite = campsite,
            controller = controller,
            onDismiss = {
                campsiteToRemove = null
                controller.clearRemovalState()
            },
            onConfirm = {
                controller.removeCampsite(campsite)
            }
        )
    }
}

/** Confirmation dialog for removing a campsite (US 03.01.01, mockup A03). */
@Composable
private fun RemoveCampsiteDialog(
    campsite: Campsite,
    controller: AdminController,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {
            if (!controller.isRemoving) {
                onDismiss()
            }
        },
        title = {
            Text("Remove ${campsite.name}?")
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Are you sure you want to remove ${campsite.name}? This will take the campsite " +
                        "out of listings, cancel its active reservations, and close affected lotteries. " +
                        "Multi-campsite lotteries will remain active if other eligible campsites are still available.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (controller.isRemoving) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(24.dp)
                                .testTag("removal_progress")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Removing campsite…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (controller.removeFailed) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = controller.removeError ?: "Unable to remove campsite.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("removal_error")
                        )
                        Button(
                            onClick = onConfirm,
                            enabled = !controller.isRemoving,
                            modifier = Modifier.testTag("button_retry")
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!controller.isRemoving) {
                        onConfirm()
                    }
                },
                enabled = !controller.isRemoving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("confirm_remove_button")
            ) {
                Text("Remove")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !controller.isRemoving,
                modifier = Modifier.testTag("cancel_remove_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

/** Displays a campsite in the admin list. */
@Composable
private fun BrowseCampsiteItem(
    campsite: Campsite,
    ownerName: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = Shapes.medium,
        border = BorderStroke(1.dp, Border),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(GreenFill, RoundedCornerShape(8.dp))
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = campsite.name,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = if (campsite.address.isNotBlank() && ownerName.isNotBlank()) {
                    "${campsite.address} · $ownerName"
                } else {
                    campsite.address.ifBlank { ownerName }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = onRemove,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("button_remove_${campsite.id}")
            ) {
                Text("Remove")
            }
        }
    }
}
