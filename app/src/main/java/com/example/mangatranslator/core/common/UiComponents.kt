package com.example.mangatranslator.core.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.ModelStatus
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaTranslatorTopBar(
    title: String,
    canNavigateBack: Boolean,
    onNavigateBack: () -> Unit
) {
    CenterAlignedTopAppBar(
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        navigationIcon = {
            if (canNavigateBack) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back"
                    )
                }
            }
        }
    )
}

@Composable
fun StatusPill(
    label: String,
    tone: StatusTone,
    modifier: Modifier = Modifier
) {
    val containerColor = when (tone) {
        StatusTone.POSITIVE -> MaterialTheme.colorScheme.primaryContainer
        StatusTone.WARNING -> MaterialTheme.colorScheme.tertiaryContainer
        StatusTone.ERROR -> MaterialTheme.colorScheme.errorContainer
        StatusTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (tone) {
        StatusTone.POSITIVE -> MaterialTheme.colorScheme.onPrimaryContainer
        StatusTone.WARNING -> MaterialTheme.colorScheme.onTertiaryContainer
        StatusTone.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

enum class StatusTone {
    POSITIVE,
    WARNING,
    ERROR,
    NEUTRAL
}

fun ModelStatus.toStatusTone(): StatusTone {
    return when (this) {
        ModelStatus.READY, ModelStatus.DOWNLOADED -> StatusTone.POSITIVE
        ModelStatus.INITIALIZING, ModelStatus.DOWNLOADING, ModelStatus.UPDATE_AVAILABLE -> StatusTone.WARNING
        ModelStatus.FAILED -> StatusTone.ERROR
        ModelStatus.NOT_DOWNLOADED -> StatusTone.NEUTRAL
    }
}

fun GeminiConfigStatus.toStatusTone(): StatusTone {
    return when (this) {
        GeminiConfigStatus.CONNECTION_READY, GeminiConfigStatus.API_KEY_CONFIGURED -> StatusTone.POSITIVE
        GeminiConfigStatus.CONNECTION_NOT_TESTED -> StatusTone.WARNING
        GeminiConfigStatus.CONNECTION_FAILED -> StatusTone.ERROR
        GeminiConfigStatus.API_KEY_MISSING -> StatusTone.NEUTRAL
    }
}

@Composable
fun PaddingValues.plus(extra: Dp): PaddingValues {
    val layoutDirection = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(layoutDirection) + extra,
        top = calculateTopPadding() + extra,
        end = calculateEndPadding(layoutDirection) + extra,
        bottom = calculateBottomPadding() + extra
    )
}

fun formatByteSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return "Not verified"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        val kb = bytes / 1024.0
        String.format(Locale.US, "%.0f KB", kb)
    }
}
