package dev.savar.aria.ui.screens

import dev.savar.aria.ui.theme.pill
import dev.savar.aria.ui.theme.rounded
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextOverflow
import dev.savar.aria.data.LyricsCandidate
import dev.savar.aria.ui.components.formatDuration
import kotlinx.coroutines.launch
import dev.savar.aria.data.LyricLine
import dev.savar.aria.data.Lyrics
import dev.savar.aria.data.LyricsState
import dev.savar.aria.ui.PlayerViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LyricsPane(
    state: LyricsState,
    vm: PlayerViewModel,
    finder: LyricsFinder,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().fadingEdges()) {
        when (state) {
            LyricsState.Loading -> LoadingIndicator(Modifier.align(Alignment.Center))
            is LyricsState.Found -> when (val lyrics = state.lyrics) {
                is Lyrics.Synced -> SyncedLyrics(lyrics.lines, vm)
                is Lyrics.Plain -> Text(
                    lyrics.text,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 32.dp),
                )
                Lyrics.Instrumental -> Text(
                    "♪  Instrumental",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LyricsState.NotFound -> ManualSearch("No lyrics found for this one", state.query, finder)
            is LyricsState.Failed -> ManualSearch("Couldn't reach the lyrics service", state.query, finder)
            is LyricsState.Editing -> ManualSearch("Find the right lyrics", state.query, finder)
        }
    }
}

/** Soft fade at the top and bottom so lines drift in and out instead of being cut. */
private fun Modifier.fadingEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
private fun SyncedLyrics(lines: List<LyricLine>, vm: PlayerViewModel) {
    var position by remember { mutableLongStateOf(vm.position()) }
    LaunchedEffect(Unit) {
        while (true) {
            position = vm.position()
            delay(120)
        }
    }
    // Lead by a moment so the highlight lands as the line is sung, not after.
    val current by remember(lines) { derivedStateOf { lines.indexOfLast { it.timeMs <= position + 250 } } }

    // Open already on the line being sung (not at the top, waiting for the next line to scroll).
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var lastTouch by remember { mutableLongStateOf(0L) }
    // Only a real scroll pauses following; the first composition (dragged = false) must not.
    LaunchedEffect(dragged) { if (dragged || lastTouch != 0L) lastTouch = SystemClock.uptimeMillis() }
    // Follow the song, unless you've just scrolled yourself.
    LaunchedEffect(current) {
        if (current >= 0 && !dragged && SystemClock.uptimeMillis() - lastTouch > 2500) {
            listState.animateScrollToItem(current)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // The active line sits about a third of the way down.
            contentPadding = PaddingValues(top = maxHeight * 0.3f, bottom = maxHeight * 0.6f),
        ) {
            itemsIndexed(lines) { i, line ->
                val active = i == current
                val onSurface = MaterialTheme.colorScheme.onSurface
                val color by animateColorAsState(
                    when {
                        active -> onSurface
                        i < current -> onSurface.copy(alpha = 0.3f)
                        else -> onSurface.copy(alpha = 0.45f)
                    },
                    label = "lyricColor",
                )
                val scale by animateFloatAsState(if (active) 1f else 0.94f, label = "lyricScale")
                Text(
                    line.text.ifBlank { "♪" },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = color,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .clip(rounded(12.dp))
                        .clickable {
                            vm.seekTo(line.timeMs)
                            lastTouch = 0L
                        }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                )
            }
        }
    }
}

/** What the search/paste screen can do; wired to LyricsRepository by the now-playing screen. */
class LyricsFinder(
    /** null = couldn't reach LRCLIB. */
    val search: suspend (String) -> List<LyricsCandidate>?,
    val choose: (Lyrics) -> Unit,
    val paste: (String) -> Unit,
    /** The song's own length, to show how close each result is. */
    val songDurationMs: Long,
)

/**
 * Search LRCLIB and **pick** the right result (Aria used to keep the first hit, and a wrong one
 * stuck), or paste your own lyrics for songs no service has (YouTube-only releases etc.).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ManualSearch(title: String, initial: String, finder: LyricsFinder) {
    var query by remember(initial) { mutableStateOf(initial) }
    var results by remember(initial) { mutableStateOf<List<LyricsCandidate>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run() {
        if (query.isBlank()) return
        searching = true
        scope.launch {
            val found = finder.search(query)
            offline = found == null
            results = found.orEmpty()
            searching = false
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Song and artist") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { run() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(shape = pill(), onClick = { run() }, enabled = query.isNotBlank() && !searching) {
                        Text("Search")
                    }
                    TextButton(shape = pill(), onClick = { pasting = true }) { Text("Paste your own") }
                }
            }
        }
        when {
            searching -> item { LoadingIndicator(Modifier.padding(top = 16.dp)) }
            offline -> item { Hint("Couldn't reach the lyrics service. Check your connection, or paste them yourself.") }
            results?.isEmpty() == true -> item { Hint("Nothing found. Try fewer words, or paste them yourself.") }
            else -> items(results.orEmpty()) { c -> CandidateRow(c, finder.songDurationMs) { finder.choose(c.lyrics) } }
        }
    }
    if (pasting) PasteLyricsDialog(onDismiss = { pasting = false }, onSave = { pasting = false; finder.paste(it) })
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun CandidateRow(c: LyricsCandidate, songDurationMs: Long, onClick: () -> Unit) {
    val kind = when (c.lyrics) {
        is Lyrics.Synced -> "Synced"
        is Lyrics.Plain -> "Plain"
        Lyrics.Instrumental -> "Instrumental"
    }
    // How far the result's length is from the song's: the quickest tell for the right version.
    val off = if (songDurationMs > 0 && c.durationMs > 0) (c.durationMs - songDurationMs) / 1000 else null
    val length = buildString {
        if (c.durationMs > 0) append(formatDuration(c.durationMs))
        if (off != null) append(if (off == 0L) " (same length)" else " (${if (off > 0) "+" else ""}${off}s)")
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(rounded(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(c.artist, c.album, length, kind).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PasteLyricsDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste lyrics") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Plain text, or LRC with [mm:ss.xx] times to keep them in sync.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { Button(shape = pill(), onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(shape = pill(), onClick = onDismiss) { Text("Cancel") } },
    )
}
