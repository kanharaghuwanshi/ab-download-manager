package com.abdownloadmanager.shared.ui.widget

import com.abdownloadmanager.shared.ui.widget.compact.ButtonVariant
import com.abdownloadmanager.shared.ui.widget.compact.UiButton
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors


@Composable
fun PrimaryMainActionButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    if (LocalCompactControls.current) {
        UiButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            variant = ButtonVariant.Primary,
            enabled = enabled,
            onLongClick = onLongClick,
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
    ActionButton(
        text = text,
        modifier = modifier,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        backgroundColor = backgroundColor,
        disabledBackgroundColor = backgroundColor,
        borderColor = borderColor,
        disabledBorderColor = disabledBorderColor,
    )
}
