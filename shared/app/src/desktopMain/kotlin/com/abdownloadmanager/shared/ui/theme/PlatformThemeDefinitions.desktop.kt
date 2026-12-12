package com.abdownloadmanager.shared.ui.theme

import androidx.compose.foundation.LocalIndication
import com.abdownloadmanager.shared.util.ui.LocalMyColors
import com.abdownloadmanager.shared.ui.widget.compact.FlatIndication
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.MyShapes
import com.abdownloadmanager.shared.util.ui.theme.MySpacings
import com.abdownloadmanager.shared.util.ui.theme.TextSizes
import io.github.oikvpqya.compose.fastscroller.ScrollbarStyle
import io.github.oikvpqya.compose.fastscroller.ThumbStyle
import io.github.oikvpqya.compose.fastscroller.TrackStyle

@Composable
actual fun PlatformDependentProviders(content: @Composable (() -> Unit)) {
    CompositionLocalProvider(
        LocalContextMenuRepresentation provides myContextMenuRepresentation(),
        // MyIDM (D-045): the flat look is the default of the whole desktop app
        LocalCompactControls provides true,
        LocalMyColors provides myColors.copy(flat = true),
        LocalIndication provides FlatIndication(myColors.onBackground),
        content = content,
    )
}

@Composable
actual fun myPlatformScrollbarStyle(): ScrollbarStyle {
    val shape = RoundedCornerShape(4.dp)
    return ScrollbarStyle(
        minimalHeight = 16.dp,
        thickness = 6.dp,
        thumbStyle = ThumbStyle(
            shape = shape,
            unhoverColor = myColors.onBackground / 10,
            hoverColor = myColors.onBackground / 30,
        ),
        trackStyle = TrackStyle(
            unhoverColor = Color.Transparent,
            hoverColor = Color.Transparent,
            shape = RectangleShape,
        ),
        hoverDurationMillis = 300,
    )
}

private val desktopTextSizes = TextSizes(
    xs = 10.sp,
    sm = 11.sp,
    base = 13.sp,
    lg = 15.sp,
    xl = 17.sp,
    x2l = 19.sp,
    x3l = 20.sp,
    x4l = 22.sp,
    x5l = 24.sp,
)
private val desktopSpacings = MySpacings(
    thumbSize = 28.dp,
    iconSize = 16.dp,
    smallSpace = 4.dp,
    mediumSpace = 8.dp,
    largeSpace = 16.dp,
)

val desktopShapes = MyShapes(
    defaultRounded = RoundedCornerShape(6.dp)
)

@Composable
actual fun myPlatformTextSizes(): TextSizes {
    return desktopTextSizes
}

@Composable
actual fun myPlatformShapes(): MyShapes {
    return desktopShapes
}

@Composable
actual fun myPlatformSpacing(): MySpacings {
    return desktopSpacings
}
