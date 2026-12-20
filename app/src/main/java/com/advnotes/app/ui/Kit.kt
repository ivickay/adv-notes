package com.advnotes.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.advnotes.app.i18n.tr
import kotlin.math.roundToInt

/** Every menu and pop-out panel of the app: rounded, in the theme's panel colour, with an optional title. */
@Composable
fun PanelMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(expanded, onDismissRequest, modifier, shape = RoundedCornerShape(18.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 0.dp, shadowElevation = 10.dp) {
        if (title != null) Text(title, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        content()
    }

/** An icon on one of the slim bars. The one in use stands out in the accent on a rounded patch. */
@Composable
fun BarButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) cs.primaryContainer else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(22.dp), tint = (if (selected) cs.primary else cs.onSurface).copy(alpha = if (enabled) 1f else 0.35f)) }
}

/** One entry of a [ContextBar]. */
class BarAction(val label: String, val strong: Boolean = false, val danger: Boolean = false, val panel: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null, val onClick: () -> Unit = {})

/**
 * The menu for something on the page: one line of words above [target] (px in the parent of size [area]; below it
 * when there is no room), pointing at it. What doesn't belong in the line is under "More".
 */
@Composable
fun ContextBar(target: Rect, area: IntSize, actions: List<BarAction>, more: List<BarAction> = emptyList()) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val gap = with(density) { 14.dp.toPx() }; val edge = with(density) { 8.dp.toPx() }; val tip = with(density) { 7.dp.toPx() }
    val above = target.top - size.height - gap > edge
    val y = (if (above) target.top - size.height - gap else target.bottom + gap).coerceAtMost((area.height - size.height - edge).coerceAtLeast(edge))
    val mid = target.center.x.coerceIn(0f, area.width.toFloat())
    val x = (mid - size.width / 2f).coerceIn(edge, (area.width - size.width - edge).coerceAtLeast(edge))
    Box(Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }.alpha(if (size == IntSize.Zero) 0f else 1f)) {
        val tipX = (mid - x).coerceIn(tip * 3, (size.width - tip * 3).coerceAtLeast(tip * 3))
        Box(Modifier.offset { IntOffset((tipX - tip).roundToInt(), if (above) (size.height - tip * 1.3f).roundToInt() else (-tip * 0.7f).roundToInt()) }
            .size(14.dp).rotate(45f).background(cs.surfaceContainerHigh, RoundedCornerShape(3.dp)))
        Surface(
            Modifier.widthIn(max = with(density) { (area.width - 2 * edge).coerceAtLeast(100f).toDp() }).onSizeChanged { size = it },
            shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHigh, contentColor = cs.onSurface, shadowElevation = 8.dp,
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()).height(44.dp).padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                actions.forEach { ContextWord(it) }
                if (more.isNotEmpty()) ContextWord(BarAction(tr("More"), panel = { close -> more.forEach { a -> PanelItem(a.label, danger = a.danger) { close(); a.onClick() } } }), tr("More actions"))
            }
        }
    }
}

@Composable
private fun ContextWord(a: BarAction, description: String? = null) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).clickable { if (a.panel != null) open = true else a.onClick() }
                .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(a.label, maxLines = 1, style = MaterialTheme.typography.bodyMedium, fontWeight = if (a.strong) FontWeight.SemiBold else FontWeight.Normal,
                color = if (a.danger) cs.error else if (a.strong) cs.primary else cs.onSurface)
        }
        if (a.panel != null) PanelMenu(open, { open = false }) { a.panel.invoke(this) { open = false } }
    }
}

/** A line of a [PanelMenu]: words, with an icon where that helps. */
@Composable
fun PanelItem(label: String, icon: ImageVector? = null, danger: Boolean = false, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val ink = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().widthIn(min = 190.dp).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = ink); Spacer(Modifier.width(14.dp)) }
        Text(label, Modifier.weight(1f, fill = trailing != null), color = ink, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.invoke()
    }
}

/** A place in a sidebar (library, settings). */
@Composable
fun SideItem(icon: ImageVector, label: String, selected: Boolean, modifier: Modifier = Modifier, count: Int? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) cs.primaryContainer else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (selected) cs.primary else cs.onSurface
        Icon(icon, null, Modifier.size(20.dp), tint = ink); Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count != null) Text("$count", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    }
}

/** The title line of a page: a back arrow when there is somewhere to go, the title, and its icons on the right. */
@Composable
fun PageHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) BarButton(L.ArrowBack, tr("Back"), onClick = onBack)
        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
