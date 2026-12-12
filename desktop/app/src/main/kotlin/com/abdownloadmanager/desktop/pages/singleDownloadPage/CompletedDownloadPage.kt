package com.abdownloadmanager.desktop.pages.singleDownloadPage

import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.ui.widget.compact.*
import com.abdownloadmanager.shared.ui.widget.*
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.pages.home.DownloadItemTransferable
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.LocalSizeUnit
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.IconActionButton
import com.abdownloadmanager.shared.ui.widget.Tooltip
import com.abdownloadmanager.shared.util.ui.WithContentColor
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.desktop.isShiftPressed

@Composable
fun CompletedDownloadPage(
    component: DesktopSingleDownloadComponent,
    completedDownloadItemState: CompletedDownloadItemState,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MyIcon(
                icon = component.fileIconProvider.rememberIcon(completedDownloadItemState.name),
                contentDescription = null,
                modifier = Modifier.size(32.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = completedDownloadItemState.name,
                    maxLines = 1,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MyIcon(MyIcons.check, null, Modifier.size(14.dp), tint = myColors.success)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        myStringResource(Res.string.download_page_download_completed),
                        color = myColors.success,
                        fontSize = myTextSizes.sm,
                    )
                    WithContentAlpha(0.6f) {
                        Text(
                            "  ·  " + convertPositiveSizeToHumanReadable(
                                completedDownloadItemState.contentLength,
                                LocalSizeUnit.current,
                            ).rememberString(),
                            fontSize = myTextSizes.sm,
                        )
                    }
                }
            }
        }
        Actions(Modifier, component)
    }
}

@Composable
private fun Actions(
    modifier: Modifier,
    component: DesktopSingleDownloadComponent,
) {
    val iDownloadItemState by component.itemStateFlow.collectAsState()
    Column(modifier) {
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(myColors.onBackground / 0.08f)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PrimaryMainActionButton(
                myStringResource(Res.string.open),
                modifier = Modifier,
                onClick = {
                    component.openFile()
                },
                onLongClick = {
                    component.openFile(useChooser = true)
                }
            )
            Spacer(Modifier.width(8.dp))
            ActionButton(
                myStringResource(Res.string.open_folder),
                modifier = Modifier,
                onClick = {
                    component.openFolder()
                },
            )
            Spacer(Modifier.width(8.dp))
            val dragTheFileDescription = Res.string.drag_the_file_to_another_app.asStringSource()
            val windowInfo = LocalWindowInfo.current
            Tooltip(dragTheFileDescription) {
                IconActionButton(
                    icon = MyIcons.dragAndDrop,
                    contentDescription = dragTheFileDescription,
                    modifier = Modifier
                        .dragAndDropSource(
                            drawDragDecoration = {},
                            transferData = {
                                val completedDownloadItemState =
                                    iDownloadItemState as? CompletedDownloadItemState
                                        ?: return@dragAndDropSource null

                                val shiftPressed = isShiftPressed(windowInfo)
                                val supportedActions = listOf(
                                    if (shiftPressed) {
                                        DragAndDropTransferAction.Move
                                    } else {
                                        DragAndDropTransferAction.Copy
                                    }
                                )
                                DragAndDropTransferData(
                                    transferable = DragAndDropTransferable(
                                        DownloadItemTransferable(
                                            listOf(completedDownloadItemState)
                                        )
                                    ),
                                    supportedActions = supportedActions,
                                )
                            }
                        ),
                    onClick = {},
                )
            }

            Spacer(Modifier.weight(1f))
            UiButton(
                myStringResource(Res.string.close),
                variant = ButtonVariant.Ghost,
                onClick = component::close,
            )
        }
    }
}
