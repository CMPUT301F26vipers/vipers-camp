/*
 * ImageDetailsScreen.kt
 * Displays an enlarged view of an uploaded image for admins, with image removal (US 03.03.01, US 03.06.01, mockups A07b, A08).
 * Known issues: none.
 */
package com.example.vipers.ui.admin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vipers.domain.model.ImageAsset
import com.example.vipers.ui.common.FullPhoto
import com.example.vipers.ui.common.TopBar
import com.example.vipers.ui.theme.Border
import com.example.vipers.ui.theme.GreenFill
import com.example.vipers.ui.theme.Primary
import com.example.vipers.ui.theme.Shapes
import java.text.DateFormat
import java.util.Date

/** Displays an enlarged view of an uploaded image and its details. */
@Composable
fun ImageDetailsScreen(
    imageId: String,
    onBack: () -> Unit,
    controller: AdminController = viewModel(factory = AdminController.Factory)
) {
    var imageToRemove by remember { mutableStateOf<ImageAsset?>(null) }

    LaunchedEffect(controller.removeImageSuccess) {
        if (controller.removeImageSuccess) {
            imageToRemove = null
            controller.clearImageRemovalState()
            onBack()
        }
    }

    LaunchedEffect(imageId) {
        if (controller.images.isEmpty()) {
            controller.loadImages()
        }
    }

    val image = controller.getImage(imageId)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        TopBar(title = "Image", onBack = onBack)

        when {
            controller.imagesLoading && image == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            controller.imagesLoadFailed && image == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = controller.imageError ?: "Unable to load image.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { controller.loadImages() }) {
                        Text("Retry")
                    }
                }
            }
            image == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Image not found.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                val isCampsite = image.ownerType == ImageAsset.OWNER_CAMPSITE
                val typeLabel = if (isCampsite) "Campsite" else "Profile"
                val typeBg = if (isCampsite) GreenFill else MaterialTheme.colorScheme.secondaryContainer
                val typeColor = if (isCampsite) Primary else MaterialTheme.colorScheme.onSecondaryContainer

                val displayLabel = controller.getImageOwnerName(image)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    FullPhoto(
                        imageId = image.id,
                        contentDescription = displayLabel,
                        shape = Shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surface,
                        shape = Shapes.medium,
                        border = BorderStroke(1.dp, Border)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = displayLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f, fill = false)
                                )

                                Text(
                                    text = typeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = typeColor,
                                    modifier = Modifier
                                        .background(typeBg, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }

                            if (image.ownerId.isNotBlank()) {
                                ImageDetailField(
                                    label = if (isCampsite) "Campsite ID" else "Profile ID",
                                    value = image.ownerId
                                )
                            }

                            if (image.createdAt > 0L) {
                                ImageDetailField(
                                    label = "Uploaded",
                                    value = DateFormat.getDateInstance(DateFormat.MEDIUM)
                                        .format(Date(image.createdAt))
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            controller.clearImageRemovalState()
                            imageToRemove = image
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("button_remove_image")
                    ) {
                        Text("Remove")
                    }
                }
            }
        }
    }

    imageToRemove?.let { target ->
        RemoveImageDialog(
            ownerLabel = controller.getImageOwnerName(target),
            controller = controller,
            onDismiss = {
                imageToRemove = null
                controller.clearImageRemovalState()
            },
            onConfirm = {
                controller.removeImage(target)
            }
        )
    }
}

/** Confirmation dialog for removing an uploaded image (US 03.03.01, mockup A08). */
@Composable
private fun RemoveImageDialog(
    ownerLabel: String,
    controller: AdminController,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {
            if (!controller.isRemovingImage) {
                onDismiss()
            }
        },
        title = {
            Text("Remove image?")
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Are you sure you want to remove this image for $ownerLabel? This will " +
                        "delete the image and clear it from its campsite or profile if it is still " +
                        "in use. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (controller.isRemovingImage) {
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
                                .testTag("image_removal_progress")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Removing image…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (controller.removeImageFailed) {
                    Text(
                        text = controller.removeImageError ?: "Unable to remove image.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .testTag("image_removal_error")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!controller.isRemovingImage) {
                        onConfirm()
                    }
                },
                enabled = !controller.isRemovingImage,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("confirm_remove_image_button")
            ) {
                Text("Remove")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !controller.isRemovingImage,
                modifier = Modifier.testTag("cancel_remove_image_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

/** Displays a labelled field in the image details card. */
@Composable
private fun ImageDetailField(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}
