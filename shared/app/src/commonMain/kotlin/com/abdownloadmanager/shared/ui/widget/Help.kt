package com.abdownloadmanager.shared.ui.widget

import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.widget.MyIcon

@Composable
fun Help(
    content: String,
    modifier: Modifier = Modifier,
) {
    var showHelpContent by remember { mutableStateOf(false) }
    val onRequestCloseShowHelpContent = {
        showHelpContent = false
    }
    Column(modifier) {
        MyIcon(
            MyIcons.question,
            "Hint",
            Modifier
                .clip(CircleShape)
                .clickable {
                    showHelpContent = !showHelpContent
                }
                .border(
                    1.dp,
                    if (showHelpContent) myColors.primary
                    else Color.Transparent,
                    CircleShape
                )
                .background(if (LocalCompactControls.current) Color.Transparent else myColors.surface)
                .padding(if (LocalCompactControls.current) 2.dp else 4.dp)
                .size(if (LocalCompactControls.current) 13.dp else 12.dp),
            tint = myColors.onSurface / if (LocalCompactControls.current && !showHelpContent) 0.6f else 1f,
        )
        if (showHelpContent) {
            TooltipPopup(
                onRequestCloseShowHelpContent = onRequestCloseShowHelpContent,
                content = content,
            )
        }
    }
}
