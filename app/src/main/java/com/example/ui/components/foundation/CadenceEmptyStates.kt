package com.example.ui.components.foundation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceSpacing
import com.example.ui.theme.DisplayFontFamily

/**
 * Reusable M3 Expressive empty/error state card with optional primary and secondary pill actions.
 */
@Composable
fun CadenceEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    primaryActionLabel: String? = null,
    primaryActionIcon: ImageVector? = null,
    onPrimaryAction: (() -> Unit)? = null,
    primaryActionTestTag: String? = null,
    secondaryActionLabel: String? = null,
    secondaryActionIcon: ImageVector? = null,
    onSecondaryAction: (() -> Unit)? = null,
    secondaryActionTestTag: String? = null,
    testTag: String? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    CadenceExpressiveCard(
        modifier = modifier.fillMaxWidth(),
        shape = CadenceShapes.cardLarge,
        containerColor = colorScheme.surfaceContainerLow,
        contentPadding = PaddingValues(
            horizontal = CadenceSpacing.xl,
            vertical = CadenceSpacing.xxl
        ),
        testTag = testTag
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CadenceSpacing.sm)
        ) {
            Surface(
                shape = CadenceShapes.card,
                color = colorScheme.primaryContainer,
                contentColor = colorScheme.onPrimaryContainer,
                modifier = Modifier.size(60.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (primaryActionLabel != null && onPrimaryAction != null) {
                Spacer(modifier = Modifier.height(CadenceSpacing.xxs))
                Button(
                    onClick = onPrimaryAction,
                    shape = CadenceShapes.pill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CadenceSpacing.minTouchTarget)
                        .then(
                            if (primaryActionTestTag != null) {
                                Modifier.testTag(primaryActionTestTag)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    if (primaryActionIcon != null) {
                        Icon(
                            imageVector = primaryActionIcon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(CadenceSpacing.xs))
                    }
                    Text(
                        text = primaryActionLabel,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (secondaryActionLabel != null && onSecondaryAction != null) {
                FilledTonalButton(
                    onClick = onSecondaryAction,
                    shape = CadenceShapes.pill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CadenceSpacing.minTouchTarget)
                        .then(
                            if (secondaryActionTestTag != null) {
                                Modifier.testTag(secondaryActionTestTag)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    if (secondaryActionIcon != null) {
                        Icon(
                            imageVector = secondaryActionIcon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(CadenceSpacing.xs))
                    }
                    Text(
                        text = secondaryActionLabel,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
