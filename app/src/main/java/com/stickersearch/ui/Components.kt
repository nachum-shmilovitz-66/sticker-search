package com.stickersearch.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.stickersearch.Images
import com.stickersearch.Sticker
import com.stickersearch.StickerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The green "new version" dot, with a thin ring in the bar's colour so it shows on any background. */
@Composable
fun GreenDot(modifier: Modifier = Modifier) = Box(
    modifier.size(13.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(2.dp)
        .clip(CircleShape).background(Color(successGreen(isSystemInDarkTheme()))),
)

/** [icon] with the green dot at its corner while [show]. The icon's own description must say it in words too. */
@Composable
fun UpdateDot(show: Boolean, icon: @Composable () -> Unit) = Box {
    icon()
    // Out to the corner: at the icon's own edge it would cover the top dot of the three-dot menu.
    if (show) GreenDot(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-3).dp))
}

/** First frame of an image, decoded off the main thread through the shared thumbnail cache. */
@Composable
fun rememberThumb(id: String, px: Int, source: () -> ImageDecoder.Source): Bitmap? {
    val bmp by produceState<Bitmap?>(initialValue = Images.cached(id, px), id, px) {
        if (value == null) value = withContext(Dispatchers.IO) { Images.thumb(id, px, source) }
    }
    return bmp
}

@Composable
fun rememberStickerThumb(s: Sticker, px: Int = 256): Bitmap? {
    val app = LocalContext.current.applicationContext
    return rememberThumb(s.source.ifEmpty { s.file }, px) { StickerStore.imageSource(app, s) }
}

@Composable
fun rememberUriThumb(uri: Uri, px: Int = 256): Bitmap? {
    val cr = LocalContext.current.applicationContext.contentResolver
    return rememberThumb(uri.toString(), px) { ImageDecoder.createSource(cr, uri) }
}

/**
 * A sticker in a rounded tile. [dot] marks one that still needs a description;
 * [selected] draws the picker's check; [dimmed] fades one that is already added.
 */
@Composable
fun StickerTile(
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
    selected: Boolean = false,
    dimmed: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            // No box behind the sticker, as in WhatsApp; a tint and border only when selected.
            .then(if (selected) Modifier.background(cs.primary.copy(alpha = 0.18f)).border(3.dp, cs.primary, shape) else Modifier),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(if (selected) 10.dp else 2.dp)
                    .alpha(if (dimmed) 0.35f else 1f),
            )
        }
        if (dot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(cs.primary),
            )
        }
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(cs.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Check, contentDescription = "Selected", tint = cs.onPrimary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Full-size, animated preview (animated WebP plays). */
@Composable
fun StickerPreview(s: Sticker, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext
    AndroidView(
        modifier = modifier,
        factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
        update = { iv ->
            try {
                val d = ImageDecoder.decodeDrawable(StickerStore.imageSource(app, s))
                iv.setImageDrawable(d)
                (d as? AnimatedImageDrawable)?.start()
            } catch (_: Exception) {
                iv.setImageDrawable(null)
            }
        },
    )
}
