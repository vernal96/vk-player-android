package dev.vernal.vkplayer.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
	VIDEO("Видео", Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary),
	MUSIC("Музыка", Icons.Outlined.MusicNote, Icons.Filled.MusicNote),
	SETTINGS("Аккаунт", Icons.Outlined.Person, Icons.Filled.Person),
}

@Composable
internal fun PlayerBottomBar(selectedTab: Tab?, onSelect: (Tab) -> Unit, miniPlayer: @Composable () -> Unit) {
	val colors = MaterialTheme.colorScheme
	val insets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
		.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
	Box(
		modifier = Modifier.fillMaxWidth().windowInsetsPadding(insets)
			.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 7.dp),
		contentAlignment = Alignment.Center,
	) {
		Surface(
			modifier = Modifier.widthIn(max = 544.dp).fillMaxWidth(),
			shape = MaterialTheme.shapes.extraLarge,
			color = colors.surface,
			border = BorderStroke(1.dp, colors.outlineVariant),
			shadowElevation = 4.dp,
		) {
			Column {
				miniPlayer()
				BoxWithConstraints(Modifier.fillMaxWidth().padding(5.dp)) {
					val stacked = maxWidth < 296.dp || LocalDensity.current.fontScale > 1.15f
					Row(
						modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
						horizontalArrangement = Arrangement.spacedBy(4.dp),
					) {
						Tab.entries.forEach { tab ->
							NavigationTab(tab, selectedTab == tab, stacked, Modifier.weight(1f).fillMaxHeight()) {
								onSelect(tab)
							}
						}
					}
				}
			}
		}
	}
}

@Composable
private fun NavigationTab(tab: Tab, selected: Boolean, stacked: Boolean, modifier: Modifier, onClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	val background by animateColorAsState(if (selected) colors.secondaryContainer else Color.Transparent)
	val foreground by animateColorAsState(if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
	val item = modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(19.dp)).background(background)
		.selectable(selected = selected, role = Role.Tab, onClick = onClick)
		.padding(horizontal = 3.dp, vertical = 6.dp)
	val content: @Composable () -> Unit = {
		Icon(if (selected) tab.selectedIcon else tab.icon, null, Modifier.size(21.dp), tint = foreground)
		Text(
			text = tab.label,
			color = foreground,
			style = MaterialTheme.typography.labelMedium,
			fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
			textAlign = TextAlign.Center,
		)
	}
	if (stacked) {
		Column(item, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
			horizontalAlignment = Alignment.CenterHorizontally) { content() }
	} else {
		Row(item, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
			verticalAlignment = Alignment.CenterVertically) { content() }
	}
}
