package com.yanxu.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.LocalReduceMotion
import kotlin.math.roundToInt

@Composable
fun SoftSurface(
    modifier: Modifier = Modifier,
    radius: Dp = 16.dp,
    inset: Boolean = false,
    padding: Dp = 16.dp,
    spacing: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius.coerceAtMost(16.dp))
    Column(
        modifier.clip(shape).background(if (inset) FarmColors.Shade else FarmColors.Surface)
            .border(1.dp, FarmColors.Border, shape).padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

@Composable
fun ActionButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true,
    enabled: Boolean = true, busy: Boolean = false, icon: Glyph? = null, large: Boolean = false,
) = FarmButton(text, onClick, modifier, primary, enabled, busy, icon, large)

private val LocalSlidingActiveIndex = staticCompositionLocalOf { 0 }

@Composable
fun SlidingSelection(
    selected: Int, count: Int, accent: Boolean = false,
    onSelect: ((Int) -> Unit)? = null, content: @Composable () -> Unit,
) {
    val reduced = LocalReduceMotion.current
    var drag by remember { mutableStateOf<Float?>(null) }
    var trackWidth by remember { mutableFloatStateOf(0f) }
    val selectedNow by rememberUpdatedState(selected)
    val onSelectNow by rememberUpdatedState(onSelect)
    val target = drag ?: selected.toFloat()
    val offset by animateFloatAsState(target, tween(if (reduced || drag != null) 0 else 260), label = "selection")
    val visual = if (drag != null) target.roundToInt().coerceIn(0, count - 1) else selected
    val track = Modifier.fillMaxWidth().onSizeChanged { trackWidth = it.width.toFloat() }
    Box(track.then(if (onSelect == null) Modifier else Modifier.pointerInput(count) {
        detectHorizontalDragGestures(
            onDragStart = { drag = selectedNow.toFloat() },
            onDragCancel = { drag = null },
            onDragEnd = {
                val destination = (drag ?: selectedNow.toFloat()).roundToInt().coerceIn(0, count - 1)
                drag = null
                if (destination != selectedNow) onSelectNow?.invoke(destination)
            },
        ) { change, amount ->
            if (trackWidth > 0) {
                change.consume()
                drag = ((drag ?: selectedNow.toFloat()) + amount / (trackWidth / count)).coerceIn(0f, (count - 1).toFloat())
            }
        }
    })) {
        Canvas(Modifier.matchParentSize().clearAndSetSemantics {}) {
            val width = size.width / count
            translate(left = width * offset) {
                drawRoundRect(if (accent) FarmColors.Olive else FarmColors.Selected,
                    size = Size(width, size.height), cornerRadius = CornerRadius(8.dp.toPx()))
            }
        }
        CompositionLocalProvider(LocalSlidingActiveIndex provides visual) { content() }
    }
}

@Composable
fun IconAction(icon: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick, modifier.semantics { contentDescription = label }) { AppIcon(icon) }
}

@Composable
fun EntryRow(title: String, icon: Glyph, subtitle: String? = null, onClick: () -> Unit) {
    FarmPanel(Modifier.fillMaxWidth(), padding = 8.dp) { FarmRow(title, icon, onClick, subtitle) }
}

@Composable
fun Segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, accent: Boolean = false) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FarmColors.Shade).padding(4.dp)) {
        SlidingSelection(selected, labels.size, accent, onSelect) {
            val visual = LocalSlidingActiveIndex.current
            Row(Modifier.fillMaxWidth()) {
                labels.forEachIndexed { index, label ->
                    Box(Modifier.weight(1f).heightIn(min = 44.dp)
                        .selectable(selected == index, role = Role.Tab) { onSelect(index) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center) {
                        Text(label, style = compactActionTextStyle(), textAlign = TextAlign.Center,
                            color = if (accent && index == visual) Color.White else if (selected == index) FarmColors.OliveDark else FarmColors.Quiet)
                    }
                }
            }
        }
    }
}

@Composable
fun PageColumn(
    modifier: Modifier = Modifier, state: ScrollState = rememberScrollState(), spacing: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reveal = remember(state) { PageScrollReveal(state) }
    CompositionLocalProvider(LocalPageScrollReveal provides reveal) {
        Column(modifier.fillMaxSize().onGloballyPositioned { reveal.viewport = it }.verticalScroll(state)
            .padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

@Composable
fun Notice(message: String, retry: (() -> Unit)? = null) {
    FarmPanel(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(Glyph.Info, Modifier.size(20.dp), FarmColors.OliveDark)
            Text(message.trimEnd().trimEnd('。'), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
        if (retry != null) TextButton(onClick = retry) { Text("重新连接") }
    }
}

@Composable
fun BusyState() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), color = FarmColors.Olive)
    }
}

@Composable
fun ConfirmDialog(
    title: String, message: String, action: String, busy: Boolean = false,
    onDismiss: () -> Unit, onConfirm: () -> Unit, error: String? = null,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message.trimEnd().trimEnd('。'))
                error?.let { Text(it.trimEnd().trimEnd('。'), color = FarmColors.Error) }
            }
        },
        containerColor = FarmColors.Surface,
        tonalElevation = 0.dp,
        confirmButton = { TextButton(enabled = !busy, onClick = onConfirm) { Text(if (busy) "请稍候…" else action) } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) {
            Text(if (title.contains("未保存") || title.contains("放弃")) "继续编辑" else "取消")
        } },
    )
}

@Composable
fun Decoration(modifier: Modifier = Modifier) {
    Canvas(modifier.size(85.dp).clearAndSetSemantics {}) {
        val ink = FarmColors.HoneyEdge.copy(alpha = .4f)
        val w = size.width
        val h = size.height
        drawPath(Path().apply {
            moveTo(w * .17f, h * .95f)
            cubicTo(w * .4f, h * .65f, w * .6f, h * .3f, w * .85f, h * .06f)
        }, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}
