package com.abdownloadmanager.desktop.pages.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.pages.home.sections.SearchBox
import com.abdownloadmanager.desktop.window.custom.WindowIcon
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.RenderConfigurableGroup
import com.abdownloadmanager.shared.ui.widget.Handle
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.needScroll
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.resources.myStringResource

// MyIDM: flat settings page (D-042): search and pages on the left, titled sections without cards on the right

@Composable
private fun SideBar(
    settingsComponent: DesktopSettingsComponent,
    modifier: Modifier = Modifier,
) {
    val currentPage by settingsComponent.currentPage.collectAsState()
    val searchText by settingsComponent.searchText.collectAsState()
    Column(
        modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SearchBox(
            text = searchText,
            onTextChange = settingsComponent::search,
            placeholder = myStringResource(Res.string.search),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        for (page in settingsComponent.pages) {
            SideBarItem(
                icon = page.icon,
                name = page.name.rememberString(),
                isSelected = searchText.isBlank() && currentPage == page,
                onClick = { settingsComponent.setCurrentPage(page) },
            )
            if (page in settingsComponent.lastPagesOfGroups) {
                Spacer(
                    Modifier
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(myColors.onBackground / 0.1f)
                )
            }
        }
    }
}

@Composable
private fun SideBarItem(icon: IconSource, name: String, isSelected: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val background by animateColorAsState(
        myColors.onBackground / when {
            isSelected -> 0.12f
            isHovered -> 0.05f
            else -> 0f
        },
        tween(120),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(myShapes.defaultRounded)
            .background(background)
            .hoverable(interactionSource)
            .selectable(
                selected = isSelected,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WithContentAlpha(if (isSelected) 1f else 0.85f) {
            MyIcon(icon, null, Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                name,
                Modifier.weight(1f),
                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                fontSize = myTextSizes.base,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun SettingsPage(
    settingsComponent: DesktopSettingsComponent,
    onDismissRequest: () -> Unit,
) {
    WindowIcon(MyIcons.appIcon)
    CompositionLocalProvider(LocalCompactControls provides true) {
        Column {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(myColors.onBackground / 0.1f)
            )
            Row {
                var sideBarWidth by remember { mutableStateOf(200.dp) }
                SideBar(settingsComponent, Modifier.width(sideBarWidth))
                Box(Modifier.width(5.dp).fillMaxHeight()) {
                    Spacer(
                        Modifier
                            .fillMaxHeight()
                            .width(1.dp)
                            .background(myColors.onBackground / 0.1f)
                    )
                    Handle(Modifier.matchParentSize(), orientation = Orientation.Horizontal) {
                        sideBarWidth = (sideBarWidth + it).coerceIn(150.dp..300.dp)
                    }
                }
                SettingsContent(settingsComponent)
            }
        }
    }
}

@Composable
private fun SettingsContent(settingsComponent: DesktopSettingsComponent) {
    val currentConfigurables by settingsComponent.configurables.collectAsState()
    val currentPage by settingsComponent.currentPage.collectAsState()
    val searchText by settingsComponent.searchText.collectAsState()
    val isSearching = searchText.isNotBlank()
    AnimatedContent(
        targetState = (if (isSearching) null else currentPage) to currentConfigurables,
        // a page change is animated, typing in the search box is not
        contentKey = { (page, _) -> page },
        // the default fades out first and scales, which reads as a flicker
        transitionSpec = {
            (fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 40 }) togetherWith fadeOut(tween(90))
        },
    ) { (_, groups) ->
        if (groups.isEmpty()) {
            WithContentAlpha(0.6f) {
                Text("No settings found", Modifier.fillMaxSize().wrapContentSize())
            }
            return@AnimatedContent
        }
        val scrollState = rememberScrollState()
        val scrollbarAdapter = rememberScrollbarAdapter(scrollState)
        Row {
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(start = 12.dp, end = 18.dp, top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                for (group in groups) {
                    RenderConfigurableGroup(
                        group,
                        Modifier,
                        itemPadding = PaddingValues(vertical = 10.dp),
                    )
                }
            }
            if (scrollbarAdapter.needScroll()) {
                MultiplatformVerticalScrollbar(
                    adapter = scrollbarAdapter,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .padding(end = 2.dp),
                )
            }
        }
    }
}
