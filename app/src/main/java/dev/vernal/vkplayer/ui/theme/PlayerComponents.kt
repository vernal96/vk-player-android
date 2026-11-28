package dev.vernal.vkplayer.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PlayerPanel(
	modifier: Modifier = Modifier,
	shape: Shape = MaterialTheme.shapes.extraLarge,
	content: @Composable () -> Unit,
) {
	Surface(
		modifier = modifier,
		shape = shape,
		color = MaterialTheme.colorScheme.surface,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
		content = content,
	)
}

@Composable
internal fun PlayerHeader(
	title: String,
	modifier: Modifier = Modifier,
	leading: @Composable (() -> Unit)? = null,
	actions: @Composable RowScope.() -> Unit = {},
) {
	Row(
		modifier.fillMaxWidth().heightIn(min = 48.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		leading?.invoke()
		Text(
			title, Modifier.weight(1f).semantics { heading() },
			style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
			maxLines = 2, overflow = TextOverflow.Ellipsis,
		)
		actions()
	}
}

@Composable
internal fun PlayerSearchField(
	value: String,
	onValueChange: (String) -> Unit,
	label: String,
	modifier: Modifier = Modifier,
	onSearch: (() -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	OutlinedTextField(
		value, onValueChange,
		modifier = modifier,
		label = { Text(label) },
		singleLine = true,
		leadingIcon = if (onSearch == null) { { Icon(Icons.Default.Search, null) } } else null,
		trailingIcon = onSearch?.let { submit ->
			{ IconButton(onClick = submit, enabled = value.isNotBlank()) { Icon(Icons.Default.Search, "Найти") } }
		},
		keyboardOptions = if (onSearch != null) KeyboardOptions(imeAction = ImeAction.Search) else KeyboardOptions.Default,
		keyboardActions = if (onSearch != null) KeyboardActions(onSearch = { onSearch() }) else KeyboardActions.Default,
		shape = MaterialTheme.shapes.large,
		colors = OutlinedTextFieldDefaults.colors(
			focusedContainerColor = colors.surface,
			unfocusedContainerColor = colors.surface,
			unfocusedBorderColor = colors.outlineVariant,
		),
	)
}
