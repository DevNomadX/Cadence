package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.playback.AudioOutputDevice
import com.example.playback.AudioOutputRouteType
import com.example.playback.AudioOutputState
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.opaqueOver

val PLAYBACK_SPEED_OPTIONS: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

fun audioOutputIconFor(routeType: AudioOutputRouteType): ImageVector = when (routeType) {
    AudioOutputRouteType.BLUETOOTH -> CadenceIcons.BluetoothAudio
    AudioOutputRouteType.WIRED_HEADSET -> CadenceIcons.Headphones
    AudioOutputRouteType.USB_AUDIO -> CadenceIcons.Usb
    AudioOutputRouteType.EXTERNAL -> CadenceIcons.SpeakerGroup
    AudioOutputRouteType.SPEAKER -> CadenceIcons.Speaker
}

/**
 * Lightweight Material 3 fallback modal sheet for Audio Output / Device Switching when
 * Android's native System Media Output Switcher dialog is unavailable on a given ROM.
 * Lists connected [AudioOutputDevice] routes with active route status and a quick jump to
 * system Sound / Bluetooth settings.
 */
@Composable
fun AudioOutputSheetContent(
    outputState: AudioOutputState,
    onOpenSoundSettings: (openBluetooth: Boolean) -> Unit
) {
    val sheetBg = MaterialTheme.colorScheme.surfaceContainerLow
    val cardBg = MaterialTheme.colorScheme.surfaceContainer.opaqueOver(sheetBg, 0.96f)
    val activeBg = MaterialTheme.colorScheme.primaryContainer.opaqueOver(sheetBg, 0.94f)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.opaqueOver(sheetBg, 0.85f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("audio_output_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = audioOutputIconFor(outputState.activeRoute),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.audio_output_sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.audio_output_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            outputState.devices.forEachIndexed { index, device ->
                val isBluetooth = device.routeType == AudioOutputRouteType.BLUETOOTH
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (device.isActive) activeBg else cardBg,
                    border = if (device.isActive) null else BorderStroke(1.dp, borderColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onOpenSoundSettings(isBluetooth) }
                        .testTag("audio_output_device_${index}_${device.routeType.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = audioOutputIconFor(device.routeType),
                            contentDescription = null,
                            tint = if (device.isActive) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (device.isActive) FontWeight.Bold else FontWeight.Medium,
                                color = if (device.isActive) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(
                                    if (device.isActive) R.string.audio_output_active else R.string.audio_output_connected
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (device.isActive) {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (device.isActive) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = stringResource(R.string.audio_output_active),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = { onOpenSoundSettings(false) },
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("audio_output_system_settings_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.audio_output_open_sound_settings),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

fun formatSpeedLabel(speed: Float): String {
    val formatted = "%.2f".format(java.util.Locale.US, speed).trimEnd('0').trimEnd('.')
    return "${formatted}x"
}
