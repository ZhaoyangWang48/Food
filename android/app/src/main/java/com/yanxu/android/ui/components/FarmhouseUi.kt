package com.yanxu.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.data.str
import com.yanxu.android.data.PixelAssetRegistry
import com.yanxu.android.theme.FarmColors
import org.json.JSONObject

private val panelShape = RoundedCornerShape(16.dp)
private val buttonShape = RoundedCornerShape(12.dp)

/** The header owns the top inset, while the page or its parent owns the controls along the bottom. */
@Composable
internal fun Modifier.farmScreenInsets(): Modifier = windowInsetsPadding(
    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
)

internal fun Modifier.honeyWood() = background(FarmColors.Shade)

private fun Modifier.warmHeaderSurface() = background(FarmColors.Paper).drawBehind {
    val thickness = .5.dp.toPx()
    val y = size.height - thickness / 2
    drawLine(FarmColors.Border, Offset(0f, y), Offset(size.width, y), thickness)
}

@Composable
fun FarmHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    decorate: Boolean = false,
    backLabel: String? = null,
    backEnabled: Boolean = true,
    titleStyle: TextStyle = MaterialTheme.typography.headlineMedium,
) {
    Row(
        Modifier.fillMaxWidth().warmHeaderSurface()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .heightIn(min = 52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            val backColor = if (backEnabled) FarmColors.Ink else FarmColors.Quiet
            if (backLabel == null) {
                IconButton(onClick = onBack, enabled = backEnabled,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "返回" }) {
                    AppIcon(Glyph.Back, color = backColor)
                }
            } else {
                TextButton(
                    onClick = onBack, enabled = backEnabled,
                    modifier = Modifier.widthIn(max = 168.dp).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    AppIcon(Glyph.Back, Modifier.size(20.dp), backColor)
                    Spacer(Modifier.width(4.dp))
                    Text(backLabel, Modifier.weight(1f, fill = false), color = backColor,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Text(
            title,
            Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp).semantics { heading() },
            style = titleStyle,
            maxLines = if (onBack != null && backLabel != null) 2 else 1, overflow = TextOverflow.Ellipsis,
            textAlign = if (onBack == null) TextAlign.Start else TextAlign.Center,
        )
        if (decorate) {
            PixelAsset("ingredient.tomato", "", Modifier.size(32.dp), fallback = {})
        } else if (onBack != null && backLabel == null) {
            Spacer(Modifier.width(48.dp))
        }
    }
}

@Composable
fun FarmOptionsDialog(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }, confirmButton = { TextButton(onClick = close) { Text("完成") } }, containerColor = FarmColors.Surface)
}

@Composable
fun FarmPage(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    scrollable: Boolean = true,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (header != null) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { header() }
        }
        Column(
            Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(state) else Modifier)
                .padding(horizontal = 16.dp, vertical = if (scrollable) 16.dp else 6.dp)
                .then(if (footer == null) Modifier.navigationBarsPadding().imePadding() else Modifier),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
        if (footer != null) {
            HorizontalDivider(thickness = .5.dp, color = FarmColors.Border)
            Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().background(FarmColors.Paper)
                .navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                footer()
            }
        }
    }
}

@Composable
internal fun actionButtonTextStyle(primary: Boolean, large: Boolean = false) =
    MaterialTheme.typography.labelLarge.copy(
        fontSize = (if (large || primary) 16 else 15).sp,
        lineHeight = 22.sp,
        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
    )

@Composable
internal fun compactActionTextStyle() = MaterialTheme.typography.labelLarge

@Composable
fun FarmButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    busy: Boolean = false,
    icon: Glyph? = null,
    large: Boolean = false,
) {
    val ink = if (primary && (enabled || busy)) Color.White else FarmColors.Ink
    val size = modifier.fillMaxWidth().heightIn(min = if (large) 56.dp else 48.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            AppIcon(icon, Modifier.size(20.dp), ink)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            if (busy) "请稍候…" else text,
            modifier = Modifier.weight(1f, fill = false),
            style = actionButtonTextStyle(primary, large),
            color = if (enabled || busy) ink else FarmColors.Quiet,
            textAlign = TextAlign.Center,
        )
    }
    if (primary) {
        Button(onClick, size, enabled = enabled && !busy, shape = buttonShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = FarmColors.Olive, disabledContainerColor = if (busy) FarmColors.Olive else FarmColors.Shade,
            ), content = content)
    } else {
        OutlinedButton(onClick, size, enabled = enabled && !busy, shape = buttonShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, FarmColors.Border),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), content = content)
    }
}

@Composable
fun FarmUnsavedDialog(
    message: String,
    onContinue: () -> Unit,
    onDiscard: () -> Unit,
    onSave: (() -> Unit)? = null,
    busy: Boolean = false,
    error: String? = null,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onContinue() },
        containerColor = FarmColors.Surface,
        tonalElevation = 0.dp,
        title = { Text("保存修改？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                error?.let { Text(it, color = FarmColors.Error) }
                onSave?.let { FarmButton("保存修改", it, busy = busy, icon = Glyph.Check) }
                FarmButton("继续编辑", onContinue, primary = false, enabled = !busy)
            }
        },
        confirmButton = {
            TextButton(onClick = onDiscard, enabled = !busy) { Text("放弃修改", color = FarmColors.Error) }
        },
    )
}

@Composable
fun FarmPanel(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    padding: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.clip(panelShape).background(if (selected) FarmColors.Selected else FarmColors.Surface)
            .border(1.dp, if (selected) FarmColors.Olive else FarmColors.Border, panelShape).padding(padding),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun FarmTag(label: String, modifier: Modifier = Modifier, warm: Boolean = false) {
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(if (warm) FarmColors.AmberLight else FarmColors.Selected)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = if (warm) FarmColors.Ink else FarmColors.OliveDark)
    }
}

@Composable
fun FarmShortcut(
    title: String,
    icon: Glyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall,
) {
    FarmPanel(
        modifier.clip(panelShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 78.dp),
        padding = 12.dp,
    ) {
        AppIcon(icon, Modifier.size(20.dp), if (enabled) FarmColors.Olive else FarmColors.Quiet)
        Text(title, style = titleStyle, color = if (enabled) FarmColors.Ink else FarmColors.Quiet)
        if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
    }
}

@Composable
fun FarmChoice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.clip(shape).background(if (selected) FarmColors.Selected else FarmColors.Surface)
        .border(1.dp, if (selected) FarmColors.Olive else FarmColors.Border, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(text, style = compactActionTextStyle(), textAlign = TextAlign.Center,
                color = if (selected) FarmColors.OliveDark else FarmColors.Ink)
        }
    }
}

@Composable
fun FarmRow(
    title: String, icon: Glyph, onClick: () -> Unit, summary: String? = null,
    enabled: Boolean = true, textAlign: TextAlign = TextAlign.Start,
    titleStyle: TextStyle = MaterialTheme.typography.labelLarge,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(icon, Modifier.size(22.dp), FarmColors.Quiet)
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.fillMaxWidth(), style = titleStyle,
                textAlign = textAlign, color = if (enabled) FarmColors.Ink else FarmColors.Quiet)
            if (!summary.isNullOrBlank()) {
                Text(summary, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                    textAlign = textAlign, color = FarmColors.Quiet)
            }
        }
        Box(Modifier.width(if (textAlign == TextAlign.Center) 22.dp else 16.dp), contentAlignment = Alignment.CenterEnd) {
            AppIcon(Glyph.Next, Modifier.size(16.dp), FarmColors.Quiet)
        }
    }
}

@Composable
fun FarmPersonCard(
    person: JSONObject,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    summary: String? = null,
) {
    val action = if (selected == null) Modifier.clickable(role = Role.Button, onClick = onClick)
    else Modifier.selectable(selected, role = Role.Checkbox, onClick = onClick)
    FarmPanel(modifier.then(action), selected = selected == true, padding = 8.dp) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PersonAvatar(person, 66)
            if (selected == true) {
                AppIcon(Glyph.Check, Modifier.align(Alignment.TopEnd).size(18.dp), FarmColors.Olive)
            }
        }
        Text(
            person.str("displayName").ifBlank { "待填写称呼" },
            Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (!summary.isNullOrBlank()) {
            Text(summary, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center, color = FarmColors.Quiet, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun FarmDishArt(assetKey: String?, name: String, modifier: Modifier = Modifier) {
    RecipePhoto(name, modifier, assetKey)
}

@Composable
fun FarmIngredientArt(assetKey: String?, name: String, modifier: Modifier = Modifier, decorative: Boolean = false,
    trimTransparent: Boolean = false) {
    val key = PixelAssetRegistry.ingredientKey(assetKey, name)
    PixelAsset(key, if (decorative) "" else name, modifier, trimTransparent = trimTransparent) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AppIcon(Glyph.Leaf, Modifier.size(24.dp), FarmColors.Quiet)
        }
    }
}

@Composable
fun FarmExpandable(
    title: String,
    icon: Glyph,
    expanded: Boolean,
    onToggle: () -> Unit,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIcon(icon, Modifier.size(22.dp), FarmColors.Quiet)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
            }
            AppIcon(Glyph.Next, Modifier.size(16.dp).rotate(if (expanded) -90f else 90f), FarmColors.Quiet)
        }
        if (expanded) Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        HorizontalDivider(color = FarmColors.Border)
    }
}

@Composable
fun FarmIngredientLine(
    name: String,
    assetKey: String?,
    amount: String? = null,
    note: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FarmIngredientArt(assetKey, name, Modifier.size(64.dp), decorative = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleLarge)
            if (!note.isNullOrBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        }
        if (!amount.isNullOrBlank()) Text(amount, Modifier.widthIn(max = 104.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
        action?.invoke()
    }
}

@Composable
fun FarmKitchenZone(
    title: String,
    icon: Glyph,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIcon(icon, Modifier.size(20.dp), FarmColors.Quiet)
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        content()
    }
}

@Composable
fun FarmStepper(
    label: String,
    value: String,
    onDecrease: (() -> Unit)?,
    onIncrease: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = { onDecrease?.invoke() }, enabled = onDecrease != null,
            modifier = Modifier.size(48.dp).semantics { contentDescription = "减少$label" },
            shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(0.dp),
        ) { Text("−", style = MaterialTheme.typography.titleLarge) }
        Text(value, Modifier.widthIn(min = 40.dp).padding(horizontal = 4.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = { onIncrease?.invoke() }, enabled = onIncrease != null,
            modifier = Modifier.size(48.dp).semantics { contentDescription = "增加$label" },
            shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(0.dp),
        ) { AppIcon(Glyph.Plus, Modifier.size(18.dp), FarmColors.Quiet) }
    }
}
