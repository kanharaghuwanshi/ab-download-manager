package com.abdownloadmanager.shared.ui.configurable

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes

/** MyIDM: a section without a card: heading, then rows with a thin line between them */
@Composable
internal fun RenderCompactConfigurableGroup(
    group: ConfigurableGroup,
    modifier: Modifier,
    itemPadding: PaddingValues,
) {
    val enabled by group.nestedEnabled.collectAsState()
    val nestedVisible by group.nestedVisible.collectAsState()
    val title by group.groupTitle.collectAsState()
    Column(modifier) {
        title?.rememberString()?.let {
            Text(
                text = it,
                fontSize = myTextSizes.lg,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        group.mainConfigurable?.let {
            key(it) {
                RenderConfigurable(
                    cfg = it,
                    configurableUiProps = ConfigurableUiProps(
                        modifier = Modifier.fillMaxWidth(),
                        itemPaddingValues = itemPadding,
                    ),
                )
            }
        }
        AnimatedVisibility(nestedVisible) {
            Column {
                // no line above the first visible row, unless it follows the main one
                var needsDivider = group.mainConfigurable != null
                for (cfg in group.nestedConfigurable) {
                    key(cfg) {
                        val visible by cfg.visible.collectAsState()
                        if (visible) {
                            if (needsDivider) {
                                Spacer(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(myColors.onBackground / 0.07f)
                                )
                            }
                            needsDivider = true
                        }
                        RenderConfigurable(
                            cfg = cfg,
                            configurableUiProps = ConfigurableUiProps(
                                modifier = Modifier.fillMaxWidth(),
                                itemPaddingValues = itemPadding,
                            ),
                            groupInfo = ConfigGroupInfo(
                                enabled = enabled,
                                visible = nestedVisible,
                            ),
                        )
                    }
                }
            }
        }
    }
}
