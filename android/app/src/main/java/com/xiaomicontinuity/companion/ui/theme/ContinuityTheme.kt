package com.xiaomicontinuity.companion.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object ContinuityColors {
    val PageBg = Color(0xFFF4F7FC)
    val CardSurface = Color(0xFFFFFFFF)
    val CardBorder = Color(0xFFE8EEF6)
    val Divider = Color(0xFFEEF2F7)

    val BrandBlue = Color(0xFF1677FF)
    val BrandBlueEnd = Color(0xFF2F8BFF)
    val BrandBlueTint = Color(0x1F1677FF)

    val Success = Color(0xFF20B978)
    val SuccessText = Color(0xFF169C63)
    val SuccessTint = Color(0x1E20B978)

    val Warning = Color(0xFFE99A38)
    val WarningTint = Color(0x1FE99A38)

    val Danger = Color(0xFFE5484D)
    val DangerTint = Color(0x1EE5484D)

    val ClipboardPurple = Color(0xFF735CEB)
    val ClipboardTint = Color(0x1E735CEB)

    val TextPrimary = Color(0xFF1D2636)
    val TextSecondary = Color(0xFF6E7B8F)
}

private val ContinuityLightScheme = lightColorScheme(
    primary = ContinuityColors.BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6F0FF),
    onPrimaryContainer = ContinuityColors.BrandBlue,
    secondary = ContinuityColors.Success,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3F7EE),
    onSecondaryContainer = ContinuityColors.SuccessText,
    tertiary = ContinuityColors.ClipboardPurple,
    background = ContinuityColors.PageBg,
    onBackground = ContinuityColors.TextPrimary,
    surface = ContinuityColors.CardSurface,
    onSurface = ContinuityColors.TextPrimary,
    surfaceVariant = Color(0xFFEDF2FA),
    onSurfaceVariant = ContinuityColors.TextSecondary,
    outline = ContinuityColors.CardBorder,
    outlineVariant = ContinuityColors.Divider,
    error = ContinuityColors.Danger
)

@Composable
fun ContinuityTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ContinuityLightScheme,
        content = content
    )
}

@Composable
fun ContinuityCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    cornerRadius: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = ContinuityColors.CardSurface,
        border = BorderStroke(1.dp, ContinuityColors.CardBorder),
        shadowElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}
