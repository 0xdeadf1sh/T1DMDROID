package com.polyphemus.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.LocalAnimationsEnabled
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.design.iconStyleForTheme
import com.polyphemus.core.design.navIcon

private val ITEM_MIN_W = 64.dp
private val ICON_DP = 26.dp
private const val SELECTED_FILL_ALPHA = 0.14f

/** General mode's bar: the wheel's ring, flat. [onSelect] owns the haptic, as for the wheel. */
@Composable
internal fun NavStrip(
    destinations: List<Destination>,
    currentRoute: String?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val style = iconStyleForTheme(LocalPolyphemusSemantics.current.id)
    val icons = remember(style, destinations) { destinations.map { navIcon(it.route, style) } }
    // Sub-screens are routed "<panel>/…", so they keep their panel lit.
    val selected = remember(currentRoute, destinations) {
        val panel = currentRoute?.substringBefore('/')
        destinations.indexOfFirst { it.route == panel }
    }
    val listState = rememberLazyListState()
    val animationsOn = LocalAnimationsEnabled.current

    LaunchedEffect(selected) {
        if (selected < 0) return@LaunchedEffect
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == selected }
        val inView = item != null &&
            item.offset >= info.viewportStartOffset &&
            item.offset + item.size <= info.viewportEndOffset
        if (inView) return@LaunchedEffect
        // One neighbour left of it, so the strip still reads as scrollable.
        val target = (selected - 1).coerceAtLeast(0)
        if (animationsOn) listState.animateScrollToItem(target) else listState.scrollToItem(target)
    }

    LazyRow(
        modifier,
        state = listState,
        contentPadding = PaddingValues(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(destinations, key = { _, d -> d.route }) { i, d ->
            val on = i == selected
            val ink = if (on) cs.primary else cs.onSurfaceVariant
            Column(
                Modifier
                    .widthIn(min = ITEM_MIN_W)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) cs.primary.copy(alpha = SELECTED_FILL_ALPHA) else Color.Transparent)
                    .semantics { this.selected = on }
                    .clickable(role = Role.Tab) { onSelect(i) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icons[i], contentDescription = null, tint = ink, modifier = Modifier.size(ICON_DP))
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(d.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
