package com.abdownloadmanager.shared.ui.widget.menu.custom

import com.abdownloadmanager.shared.ui.widget.compact.fadeInOnShow
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors

@Composable
fun MenuColumn(
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = LocalMenuBoxClip.current
    Column(
        Modifier.Companion
            .fadeInOnShow()
            .shadow(if (LocalCompactControls.current) 8.dp else 24.dp, shape)
//                .verticalScroll(rememberScrollState())
            .clip(shape)
            .width(IntrinsicSize.Max)
            .widthIn(120.dp)
            .border(1.dp, if (LocalCompactControls.current) myColors.menuBorderColor else myColors.surface, shape)
            .background(myColors.menuGradientBackground)
            .padding(if (LocalCompactControls.current) 4.dp else 0.dp)
    ) {
        content()
    }
}
