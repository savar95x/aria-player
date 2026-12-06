package dev.savar.aria.share

import android.graphics.Bitmap
import android.graphics.Typeface
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.resolveAsTypeface
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.savar.aria.ui.theme.pill
import dev.savar.aria.ui.theme.rounded

/**
 * Preview of the story card: swipe between layouts (Classic, Lyric when the song has lyrics, Full),
 * pick the lyric line for Lyric, then "Instagram story" (opens Instagram's share with the card and
 * copies the song name for its music sticker) or "Other apps".
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ShareStorySheet(content: StoryContent, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val layouts = remember(content) {
        StoryLayout.entries.filter { it != StoryLayout.Lyric || content.lyrics.isNotEmpty() }
    }
    val pager = rememberPagerState { layouts.size }
    var lyricLines by remember(content) { mutableStateOf(listOf(content.lyricIndex)) }
    var picking by remember { mutableStateOf(false) }
    // Draw the cards in the user's app font (their Font setting), like the rest of Aria.
    val resolver = LocalFontFamilyResolver.current
    val family = MaterialTheme.typography.titleLarge.fontFamily
    val regular by remember(family) { resolver.resolveAsTypeface(family, FontWeight.Normal) }
    val bold by remember(family) { resolver.resolveAsTypeface(family, FontWeight.Bold) }
    val fonts = StoryFonts(regular ?: Typeface.DEFAULT, bold ?: Typeface.DEFAULT_BOLD)
    // One rendered card per layout (the Lyric one re-rendered when the line changes).
    val cards = remember(content) { mutableStateMapOf<StoryLayout, Bitmap>() }
    val current = layouts[pager.currentPage]

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalPager(
                state = pager,
                contentPadding = PaddingValues(horizontal = 64.dp),
                pageSpacing = 16.dp,
                modifier = Modifier.height(440.dp),
            ) { page ->
                val layout = layouts[page]
                LaunchedEffect(layout, if (layout == StoryLayout.Lyric) lyricLines else null, fonts) {
                    cards[layout] = StoryCard.render(context, content, layout, fonts, lyricLines)
                }
                Box(
                    Modifier
                        .aspectRatio(9f / 16f)
                        .clip(rounded(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable(enabled = layout == StoryLayout.Lyric) { picking = true },
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = cards[layout]
                    if (bmp == null) LoadingIndicator() else Image(bmp.asImageBitmap(), contentDescription = "${layout.title} story")
                }
            }
            // Layout names as a quiet page indicator.
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                layouts.forEachIndexed { i, l ->
                    Text(
                        l.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (i == pager.currentPage) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                }
            }
            if (current == StoryLayout.Lyric) {
                TextButton(shape = pill(), onClick = { picking = true }) { Text("Choose lines") }
            } else {
                Text(
                    "Add the song with Instagram's music sticker: its name is copied when you share.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val card = cards[current]
                OutlinedButton(
                    shape = pill(),
                    enabled = card != null,
                    onClick = { card?.let { StoryCard.shareElsewhere(context, it, content) } },
                    modifier = Modifier.weight(1f),
                ) { Text("Other apps") }
                Button(
                    shape = pill(),
                    enabled = card != null,
                    onClick = {
                        card?.let {
                            StoryCard.shareToInstagram(context, it, content)
                            Toast.makeText(context, "Copied \"${content.searchText}\" for the music sticker", Toast.LENGTH_LONG).show()
                            onDismiss()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Instagram story") }
            }
        }
    }
    if (picking) {
        LyricLinePicker(
            lines = content.lyrics,
            initial = lyricLines,
            onDone = { lyricLines = it; picking = false },
            onDismiss = { picking = false },
        )
    }
}

private const val MAX_LINES = 5

/** Tick up to [MAX_LINES] lines; they show on the card in song order, one per row. */
@Composable
private fun LyricLinePicker(lines: List<String>, initial: List<Int>, onDone: (List<Int>) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf(initial.toSet()) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = ((initial.minOrNull() ?: 0) - 2).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick lines") },
        text = {
            Column {
                Text(
                    "Up to $MAX_LINES. ${picked.size} picked.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LazyColumn(Modifier.heightIn(max = 420.dp), state = list) {
                    itemsIndexed(lines) { i, line ->
                        if (line.isBlank()) return@itemsIndexed
                        val on = i in picked
                        val canAdd = picked.size < MAX_LINES
                        Text(
                            line,
                            style = MaterialTheme.typography.bodyLarge,
                            color = when {
                                on -> MaterialTheme.colorScheme.onSecondaryContainer
                                canAdd -> MaterialTheme.colorScheme.onSurface
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                            },
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .clip(rounded(12.dp))
                                .background(if (on) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                .clickable(enabled = on || canAdd) { picked = if (on) picked - i else picked + i }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(shape = pill(), enabled = picked.isNotEmpty(), onClick = { onDone(picked.sorted()) }) { Text("Done") }
        },
        dismissButton = { TextButton(shape = pill(), onClick = onDismiss) { Text("Cancel") } },
    )
}
