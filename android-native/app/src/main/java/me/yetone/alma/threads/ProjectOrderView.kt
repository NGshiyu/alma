// Arrange projects for this phone. The list follows the Mac's sidebar
// order until the reader drags something here; from then on the phone
// keeps its own order (the Mac's is left alone) until "Restore Computer Order".
// Port of Threads/ProjectOrderView.swift.

package me.yetone.alma.threads

import me.yetone.alma.design.lift
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import me.yetone.alma.app.AppModel
import me.yetone.alma.design.*
import me.yetone.alma.support.Haptics
import kotlin.math.roundToInt

@Composable
fun ProjectOrderView(app: AppModel, onDismiss: () -> Unit) {
    val projects = ThreadGrouping.ordered(app.projectWorkspaces, app.projectOrder, { it.id }, { it.displayName })
    val followsMac = app.phoneProjectOrder == null

    IosSheet(onDismiss = onDismiss, background = Theme.Surface.grouped, medium = true) {
        // Measured at the medium detent: title centred 37pt below the
        // sheet's top edge, the list 102pt below it.
        Box(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 16.dp)) {
            Box(Modifier.align(Alignment.Center)) { NavTitle("Projects") }
            Box(Modifier.align(Alignment.CenterEnd)) { NavTextButton("Done") { onDismiss() } }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 42.dp).iosBottomSafeArea()) {
            IosSection(
                footer = if (followsMac) "Following the order on your computer. Drag to arrange projects for this device only."
                else "Arranged on this device. Your computer keeps its own order.",
            ) {
                ReorderList(projects.map { it.id to it.displayName }) { ids ->
                    Haptics.selection()
                    app.updatePhoneProjectOrder(ids)
                }
            }
            IosSection {
                IosRow(onClick = if (followsMac) null else ({ Haptics.selection(); app.updatePhoneProjectOrder(null) }), separator = false) {
                    // A disabled List button reads secondaryLabel on iOS (measured 140 over white), not tertiary.
                    T("Restore Computer Order", IosFont.body, if (followsMac) Sys.secondaryLabel else Theme.accent)
                }
            }
        }
    }
}

/** An edit-mode list: rows dragged by their trailing grip, the others making
 *  room. [face] stands before the name, a folder unless said otherwise. */
@Composable
internal fun ReorderList(
    items: List<Pair<String, String>>,
    faceWidth: Dp = 22.dp,
    face: @Composable (String) -> Unit = { Sym("folder", 15.dp, Sys.secondaryLabel) },
    onMove: (List<String>) -> Unit,
) {
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var rowH by remember { mutableIntStateOf(1) }
    val from = items.indexOfFirst { it.first == dragging }
    val target = if (from < 0) -1 else (from + (dragY / rowH).roundToInt()).coerceIn(0, items.lastIndex)

    Column {
        items.forEachIndexed { i, (id, name) ->
            val isDragged = id == dragging
            val shift = when {
                from < 0 || isDragged -> 0f
                from < target && i in (from + 1)..target -> -rowH.toFloat()
                from > target && i in target until from -> rowH.toFloat()
                else -> 0f
            }
            val animShift by animateFloatAsState(shift, Motion.snappy(), label = "shift")
            val lift by animateFloatAsState(if (isDragged) 1.03f else 1f, Motion.snappy(), label = "lift")
            Box(
                Modifier.zIndex(if (isDragged) 1f else 0f)
                    .onSizeChanged { rowH = maxOf(1, it.height) }
                    .graphicsLayer {
                        translationY = if (isDragged) dragY else animShift
                        scaleX = lift; scaleY = lift
                    }
                    .then(if (isDragged) Modifier.lift(12.dp) else Modifier)
                    .background(Theme.Surface.cell),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.width(faceWidth), contentAlignment = Alignment.Center) { face(id) }
                    T(name, IosFont.body, Theme.Text.primary, maxLines = 1, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(52.dp).pointerInput(id, items) {
                            detectDragGestures(
                                onDragStart = { Haptics.impact(Haptics.Impact.Light); dragging = id; dragY = 0f },
                                onDragEnd = {
                                    val f = items.indexOfFirst { it.first == dragging }
                                    val t = if (f < 0) -1 else (f + (dragY / rowH).roundToInt()).coerceIn(0, items.lastIndex)
                                    if (f >= 0 && t != f) {
                                        val ids = items.map { it.first }.toMutableList()
                                        ids.add(t, ids.removeAt(f))
                                        onMove(ids)
                                    }
                                    dragging = null; dragY = 0f
                                },
                                onDragCancel = { dragging = null; dragY = 0f },
                            ) { change, amount -> change.consume(); dragY += amount.y }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        // UIKit's reorder control: three 20pt bars, 1.33pt thick, 4.67pt apart.
                        val ink = Sys.tertiaryLabel
                        androidx.compose.foundation.Canvas(Modifier.size(20.dp, 11.dp)) {
                            val t = 1.33.dp.toPx(); val gap = 4.67.dp.toPx(); val c = size.height / 2
                            for (k in -1..1) drawLine(ink, androidx.compose.ui.geometry.Offset(t / 2, c + k * gap), androidx.compose.ui.geometry.Offset(size.width - t / 2, c + k * gap), t, androidx.compose.ui.graphics.StrokeCap.Round)
                        }
                    }
                }
                if (i < items.lastIndex && !isDragged) Hairline(Modifier.align(Alignment.BottomStart).padding(start = 26.5.dp + faceWidth))
            }
        }
    }
}
