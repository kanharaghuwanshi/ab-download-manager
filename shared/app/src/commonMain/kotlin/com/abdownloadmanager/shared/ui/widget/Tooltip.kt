package com.abdownloadmanager.shared.ui.widget

import com.abdownloadmanager.shared.ui.widget.compact.fadeInOnShow
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import androidx.compose.foundation.BasicTooltipState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.WithContentColor
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import ir.amirab.util.compose.StringSource
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val TooltipDelay = 400L

@Composable
fun Tooltip(
    tooltip: StringSource,
    delayUntilShow: Long = TooltipDelay,
    anchor: Alignment = Alignment.TopCenter,
    alignment: Alignment = Alignment.TopCenter,
    content: @Composable () -> Unit,
) {
    val showHint = remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .detectTooltip(showHint)
    ) {
        if (showHint.value) {
            DelayedTooltipPopup(
                onRequestCloseShowHelpContent = {
                    showHint.value = false
                },
                content = tooltip.rememberString(),
                delay = delayUntilShow,
                anchor = anchor,
                alignment = alignment
            )
        }
        content()
    }
}

@Composable
fun TooltipPopup(
    onRequestCloseShowHelpContent: () -> Unit,
    content: String,
    anchor: Alignment = Alignment.TopCenter,
    alignment: Alignment = Alignment.TopCenter
) {
    Popup(
        popupPositionProvider = rememberMyComponentRectPositionProvider(
            anchor = anchor,
            alignment = alignment,
        ),
        onDismissRequest = onRequestCloseShowHelpContent
    ) {
        val shape = myShapes.defaultRounded
        val compact = LocalCompactControls.current
        Box(
            Modifier
                .fadeInOnShow()
                .padding(4.dp)
                .widthIn(max = if (compact) 280.dp else 240.dp)
                .shadow(if (compact) 6.dp else 4.dp, shape)
                .clip(shape)
                .background(myColors.surface)
                .border(1.dp, myColors.onSurface / 0.12f, shape)
                .then(if (compact) Modifier.padding(horizontal = 8.dp, vertical = 5.dp) else Modifier.padding(8.dp))
        ) {
            WithContentColor(myColors.onSurface) {
                Text(
                    content,
                    fontSize = if (compact) myTextSizes.sm else myTextSizes.base,
                )
            }
        }
    }
}

@Composable
fun DelayedTooltipPopup(
    onRequestCloseShowHelpContent: () -> Unit,
    content: String,
    delay: Long = TooltipDelay,
    anchor: Alignment = Alignment.TopCenter,
    alignment: Alignment = Alignment.TopCenter,
) {
    var showPopup by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(delay.milliseconds)
        showPopup = true
    }
    if (showPopup) {
        TooltipPopup(
            onRequestCloseShowHelpContent = onRequestCloseShowHelpContent,
            content = content,
            anchor = anchor,
            alignment = alignment,
        )
    }
}

expect fun Modifier.detectTooltip(
    state: MutableState<Boolean>
): Modifier
