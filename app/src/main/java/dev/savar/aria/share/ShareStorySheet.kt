package dev.savar.aria.share

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.savar.aria.ui.theme.pill
import dev.savar.aria.ui.theme.rounded

/**
 * Preview of the story card, then "Instagram story" (opens Instagram's share with the card and copies
 * the song name for its music sticker) or "Other apps".
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ShareStorySheet(content: StoryContent, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var card by remember(content) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(content) { card = StoryCard.render(context, content) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.height(420.dp).aspectRatio(9f / 16f).clip(rounded(20.dp)),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = card
                if (bmp == null) LoadingIndicator()
                else Image(bmp.asImageBitmap(), contentDescription = "Story preview")
            }
            Text(
                "Add the song from Instagram's music sticker: its name is copied when you share.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 16.dp),
            )
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
}
