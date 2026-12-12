package com.ppdev.rovaplayerv2.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.domain.Album
import com.ppdev.rovaplayerv2.domain.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val memory = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

/** Local scanner thumbnails only. Decode the full image only on detail/player screens. */
@Composable
fun Artwork(
    track: Track,
    modifier: Modifier,
    shape: Shape = shapes.medium,
    large: Boolean = false,
    description: String? = null,
) {
    val path = track.artwork?.path
    val key = "$path:$large"
    var image by remember(key) { mutableStateOf(memory.get(key)) }
    var missing by remember(key) { mutableStateOf(path == null) }
    if (path != null && image == null) {
        LaunchedEffect(key) {
            image = withContext(Dispatchers.IO) {
                memory.get(key) ?: BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                    inSampleSize = if (large) 1 else 4
                })?.also { memory.put(key, it) }
            }
            missing = image == null
        }
    }
    Box(modifier.clip(shape).background(colors.surfaceContainer)) {
        if (missing) CoverMotif(track.albumId.hashCode(), Modifier.matchParentSize())
        image?.let { Image(it.asImageBitmap(), description, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}

// The geometric album studies from the design double as stable, per-album missing-art covers.
private val swatches = listOf(
    Triple(0xFF2F4858, 0xFFF6AE2D, 0), Triple(0xFFD9CAB3, 0xFF6D2E46, 1),
    Triple(0xFF1B263B, 0xFFE0E1DD, 3), Triple(0xFF7A9E7E, 0xFFF1E3C8, 2),
    Triple(0xFF3D2C2E, 0xFFC97B63, 0), Triple(0xFF5B5F97, 0xFFFFC145, 1),
    Triple(0xFFE9E3D5, 0xFF2E4A3F, 2), Triple(0xFF0F1A20, 0xFF88A0A8, 3),
)

@Composable
fun CoverMotif(index: Int, modifier: Modifier) {
    val (base, ink, motif) = swatches[index.mod(swatches.size)]
    Canvas(modifier.clip(RectangleShape)) {
        drawRect(Color(base))
        val w = size.width
        val h = size.height
        when (motif) {
            0 -> drawCircle(Color(ink), w * .3f)
            1 -> drawRect(Color(ink), Offset(0f, h * .6f), Size(w, h * .4f))
            2 -> drawCircle(Color(ink), w * .44f, Offset(w * .84f, h * .84f))
            else -> drawRect(Color(ink), Offset(w * .38f, 0f), Size(w * .24f, h))
        }
    }
}

@Composable
fun PlaylistMosaic(tracks: List<Track>, modifier: Modifier, shape: Shape = shapes.medium) {
    val covers = remember(tracks) { tracks.distinctBy { it.albumId }.take(4) }
    Box(modifier.clip(shape).background(colors.surfaceContainer), contentAlignment = Alignment.Center) {
        when (covers.size) {
            0 -> Glyph(RovaIcons.Playlist, size = 28.dp, tint = colors.onSurfaceVariant)
            1 -> Artwork(covers.first(), Modifier.matchParentSize(), RectangleShape)
            else -> Column(Modifier.matchParentSize()) {
                repeat(2) { row ->
                    Row(Modifier.weight(1f)) {
                        repeat(2) { col ->
                            Artwork(covers[(row * 2 + col) % covers.size], Modifier.weight(1f).fillMaxHeight(), RectangleShape)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AlbumCard(album: Album, onClick: () -> Unit, modifier: Modifier = Modifier, subtitle: String = album.artist) {
    Column(modifier.rovaClick(onClick = onClick)) {
        Artwork(album.cover, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(8.dp))
        Text(album.title, style = type.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = type.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
