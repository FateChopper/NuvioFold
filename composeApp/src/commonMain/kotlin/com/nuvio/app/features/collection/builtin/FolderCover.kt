package com.nuvio.app.features.collection.builtin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.features.collection.CollectionFolder

/** A still picture of any folder, built-in or not, for small tiles: its image, the app's drawing, its emoji or its initials. */
@Composable
internal fun FolderCover(folder: CollectionFolder, modifier: Modifier = Modifier, showTitle: Boolean) {
    val art = folder.builtInArt()
    if (art != null) {
        BuiltInFolderCover(art, folder.title.takeIf { showTitle }, modifier)
        return
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val image = folder.coverImageUrl?.takeIf { it.isNotBlank() }
        when {
            image != null -> AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            !folder.coverEmoji.isNullOrBlank() -> Text(folder.coverEmoji, fontSize = 32.sp)
            else -> Text(folder.title.take(2).uppercase(), style = MaterialTheme.typography.headlineSmall)
        }
        if (showTitle) {
            Text(
                folder.title,
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                    .padding(start = 10.dp, end = 10.dp, top = 20.dp, bottom = 8.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
