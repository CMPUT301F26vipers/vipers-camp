/*
 * RateCampsiteDialog.kt
 * Dialog for rating a campsite with 1 to 5 stars and writing a review
 * (US 01.13.01, US 01.13.02, mockup E09).
 * Entrants pick 1 to 5 stars, write a review, and submit; submitting again replaces the previous
 * rating and review.
 * Known issues: none.
 */
package com.example.vipers.ui.campsites

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.vipers.R
import com.example.vipers.ui.theme.Border
import com.example.vipers.ui.theme.Error
import com.example.vipers.ui.theme.InputHeight
import com.example.vipers.ui.theme.InputShape
import com.example.vipers.ui.theme.Primary

private val StarActive = Color(0xFFF5A623)

/**
 * Dialog where the entrant selects 1 to 5 stars and writes a review (mockup E09).
 *
 * @param campsiteName Name of the campsite being rated.
 * @param controller Controller managing star selection, review text, and submission.
 * @param onDismiss Called when the dialog is dismissed or rating is submitted.
 */
@Composable
fun RateCampsiteDialog(
    campsiteName: String,
    controller: RateCampsiteController,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(controller) {
        controller.loadData()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("rate_dialog"),
        title = {
            Text(
                text = "Rate campsite",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (campsiteName.isNotBlank()) {
                    Text(
                        text = campsiteName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (i in 1..5) {
                        val isSelected = i <= controller.selectedStars
                        Icon(
                            painter = painterResource(R.drawable.ic_star),
                            contentDescription = "$i stars",
                            tint = if (isSelected) StarActive else Border,
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { controller.selectStars(i) }
                                .testTag("star_$i"),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${controller.selectedStars} out of 5 stars",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("star_rating_label"),
                )

                Spacer(Modifier.height(16.dp))
                ReviewInputField(
                    text = controller.reviewText,
                    onTextChange = { controller.updateReviewText(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("review_input"),
                )

                controller.saveError?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = err,
                        color = Error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("rate_error"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { controller.submitRating(onSuccess = onDismiss) },
                enabled = !controller.submitting && controller.canRate,
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                modifier = Modifier.testTag("button_submit_rating"),
            ) {
                if (controller.submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text("Submit")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("button_cancel_rating"),
            ) {
                Text("Cancel")
            }
        },
    )
}

/** 46dp outlined text field for entering a review, conforming to team InputHeight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewInputField(
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    BasicTextField(
        value = text,
        onValueChange = onTextChange,
        singleLine = false,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interactionSource,
        modifier = modifier.heightIn(min = InputHeight),
    ) { innerTextField ->
        OutlinedTextFieldDefaults.DecorationBox(
            value = text,
            innerTextField = innerTextField,
            enabled = true,
            singleLine = false,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactionSource,
            placeholder = { Text("Write a review (optional)") },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            container = {
                OutlinedTextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    shape = InputShape,
                )
            },
        )
    }
}
