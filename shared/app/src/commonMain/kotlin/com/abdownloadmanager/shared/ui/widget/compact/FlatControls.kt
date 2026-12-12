package com.abdownloadmanager.shared.ui.widget.compact

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource
import kotlinx.coroutines.launch

// MyIDM (D-045): shadcn/ui's components rebuilt in Compose; colors always come from the active theme.

const val FlatAnimationMillis = 140

enum class ButtonVariant { Primary, Secondary, Ghost, Destructive }

@Composable
fun UiButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Secondary,
    enabled: Boolean = true,
    icon: IconSource? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val background = when (variant) {
        ButtonVariant.Primary -> myColors.primary
        ButtonVariant.Secondary -> compactControlBackground
        ButtonVariant.Ghost -> Color.Transparent
        ButtonVariant.Destructive -> myColors.error / 0.14f
    }
    ActionButton(
        text = text,
        modifier = modifier,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        backgroundColor = SolidColor(background),
        disabledBackgroundColor = SolidColor(if (variant == ButtonVariant.Primary) background / 0.5f else background),
        borderColor = SolidColor(if (variant == ButtonVariant.Secondary) compactBorderColor else Color.Transparent),
        disabledBorderColor = SolidColor(Color.Transparent),
        // the ring has to be visible on a filled button too
        focusedBorderColor = SolidColor(if (variant == ButtonVariant.Primary) myColors.onBackground / 0.7f else myColors.primary),
        contentColor = when (variant) {
            ButtonVariant.Primary -> myColors.onPrimary
            ButtonVariant.Destructive -> myColors.error
            else -> myColors.onBackground
        },
        start = icon?.let {
            {
                MyIcon(it, null, Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
            }
        },
    )
}

/** thin progress track; [progress] null = unknown, shown as a faint full bar */
@Composable
fun UiProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    color: Color = myColors.primary,
    height: Dp = 6.dp,
) {
    val value by animateFloatAsState(progress?.coerceIn(0f, 1f) ?: 1f, tween(200))
    val track = myColors.onBackground / 0.1f
    val fill = if (progress == null) color / 0.35f else color
    Box(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(track)
            .drawBehind { drawRect(fill, size = Size(size.width * value, size.height)) }
    )
}

@Composable
fun UiBadge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = myColors.onBackground,
) {
    Text(
        text,
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color / 0.12f)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = color,
        fontSize = myTextSizes.xs,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
    )
}

/** a bordered block on the window's background */
@Composable
fun UiCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier
            .clip(shape)
            .background(myColors.onBackground / 0.03f)
            .border(1.dp, compactBorderColor, shape),
        content = content,
    )
}

@Composable
fun UiDivider(modifier: Modifier = Modifier) {
    Spacer(modifier.fillMaxWidth().height(1.dp).background(compactBorderColor))
}

@Composable
internal fun CompactTab(
    selected: Boolean,
    onClick: () -> Unit,
    icon: IconSource,
    title: StringSource,
) {
    WithContentAlpha(if (selected) 1f else 0.65f) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .padding(end = 2.dp)
                .clip(myShapes.defaultRounded)
                .background(if (selected) compactControlBackground else Color.Transparent)
                .clickable { onClick() }
                .heightIn(mySpacings.thumbSize)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            MyIcon(icon, null, Modifier.size(14.dp))
            Text(
                title.rememberString(),
                maxLines = 1,
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Medium, // same weight in both states: tabs don't move
            )
        }
    }
}

@Composable
internal fun CompactNavigationItem(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    WithContentAlpha(if (selected) 1f else 0.75f) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(myShapes.defaultRounded)
                .background(if (selected) compactControlBackground else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

/** menus, selects and tooltips fade in instead of popping up */
fun Modifier.fadeInOnShow(): Modifier = composed {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(120)) }
    graphicsLayer { this.alpha = alpha.value }
}

/** hover and press as a quiet tint instead of a ripple */
data class FlatIndication(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = FlatIndicationNode(interactionSource, color)
}

private class FlatIndicationNode(
    private val interactionSource: InteractionSource,
    private val color: Color,
) : Modifier.Node(), DrawModifierNode {
    private val alpha = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var hovers = 0
            var presses = 0
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is HoverInteraction.Enter -> hovers++
                    is HoverInteraction.Exit -> hovers--
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses--
                    else -> return@collect
                }
                val target = if (presses > 0) 0.12f else if (hovers > 0) 0.06f else 0f
                launch { alpha.animateTo(target, tween(FlatAnimationMillis)) }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (alpha.value > 0f) drawRect(color.copy(alpha = alpha.value))
    }
}
