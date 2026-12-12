package com.abdownloadmanager.shared.ui.configurable

import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.div
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import com.abdownloadmanager.shared.ui.widget.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import ir.amirab.util.ifThen

@Composable
fun RenderConfigurableGroup(
    group: ConfigurableGroup,
    modifier: Modifier,
    itemPadding: PaddingValues = PaddingValues(),
    spaceBy: Dp = 8.dp,
    showDividers: Boolean = false, // MyIDM: thin lines between items, for compact lists
) {
    val enabled by group.nestedEnabled.collectAsState()
    val visible by group.nestedVisible.collectAsState()
    val title by group.groupTitle.collectAsState()
    Column(
        modifier
            .clip(myShapes.defaultRounded)
            .background(myColors.surface / 0.5f)
    ) {
        title?.rememberString()?.let {
            Text(
                text = it,
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .padding(start = if (showDividers) 16.dp else 8.dp)
                    .padding(vertical = 8.dp)
            )
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(myColors.onSurface / 0.1f)
            )
        }
        group.mainConfigurable?.let {
            RenderConfigurable(
                it,
                configurableUiProps = ConfigurableUiProps(
                    modifier = Modifier.fillMaxWidth()
                        .ifThen(title != null && !showDividers) {
                            padding(top = 4.dp)
                        }
                        .ifThen(visible && !showDividers) {
                            padding(bottom = 4.dp)
                        },
                    itemPaddingValues = itemPadding
                )

            )
        }
        AnimatedVisibility(visible) {
            Column(
                Modifier
                    .ifThen(group.mainConfigurable != null && !showDividers) {
                        padding(top = 4.dp)
                    },
                verticalArrangement = Arrangement.spacedBy(spaceBy)
            ) {
                // the first visible item has no line above it, unless it follows the main one
                var needsDivider = group.mainConfigurable != null
                group.nestedConfigurable.forEach {
                    val itemVisible by it.visible.collectAsState()
                    if (showDividers && itemVisible) {
                        if (needsDivider) {
                            Spacer(
                                Modifier
                                    .padding(horizontal = 16.dp)
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(myColors.onSurface / 0.06f)
                            )
                        }
                        needsDivider = true
                    }
                    RenderConfigurable(
                        cfg = it,
                        configurableUiProps = ConfigurableUiProps(
                            modifier = Modifier
                                .fillMaxWidth(),
                            itemPaddingValues = itemPadding
                        ),
                        groupInfo = ConfigGroupInfo(
                            enabled = enabled,
                            visible = visible,
                        ),
                    )
                }
            }
        }
    }

}

