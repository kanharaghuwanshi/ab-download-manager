package com.abdownloadmanager.shared.ui.widget

import androidx.compose.ui.graphics.Color
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource


@Composable
fun PrimaryMainIconButton(
    icon: IconSource,
    contentDescription: StringSource,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    if (LocalCompactControls.current) {
        IconActionButton(
            icon = icon,
            contentDescription = contentDescription,
            modifier = modifier,
            enabled = enabled,
            onClick = onClick,
            backgroundColor = myColors.primary,
            disabledBackgroundColor = myColors.primary,
            contentColor = myColors.onPrimary,
            borderColor = Color.Transparent,
        )
        return
    }
    val backgroundColor = Brush.horizontalGradient(
        myColors.primaryGradientColors.map {
            it / 30
        }
    )
    val borderColor = Brush.horizontalGradient(
        myColors.primaryGradientColors
    )
    val disabledBorderColor = Brush.horizontalGradient(
        myColors.primaryGradientColors.map {
            it / 50
        }
    )
    IconActionButtonWithBrush(
        icon = icon,
        contentDescription = contentDescription,
        modifier = modifier,
        enabled = enabled,
        onClick = onClick,
        backgroundColor = backgroundColor,
        disabledBackgroundColor = backgroundColor,
        borderColor = borderColor,
        disabledBorderColor = disabledBorderColor,
    )
}
