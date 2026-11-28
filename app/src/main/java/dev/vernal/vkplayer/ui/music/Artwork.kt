package dev.vernal.vkplayer.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage

@Composable
fun Artwork(uri: String?, modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.small) {
	Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
		contentAlignment = Alignment.Center) {
		if (uri == null) Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
		else AsyncImage(uri, contentDescription = null, modifier = Modifier.fillMaxSize(),
			contentScale = ContentScale.Crop, error = rememberVectorPainter(Icons.Default.MusicNote))
	}
}
