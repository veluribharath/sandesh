package app.sandesh.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.sandesh.R
import kotlinx.coroutines.delay

/** Copies an OTP; the button itself says "Copied" for a moment, so no toast is needed. */
@Composable
fun CopyButton(code: String, modifier: Modifier = Modifier, label: String = "OTP") {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2000); copied = false } }
    FilledTonalButton(
        onClick = {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText(label, code))
            copied = true
        },
        modifier = modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        AnimatedContent(copied, label = "copy") { done ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sym(if (done) R.drawable.sym_check else R.drawable.sym_content_copy, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (done) "Copied" else "Copy")
            }
        }
    }
}
