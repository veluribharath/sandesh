package app.sandesh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.sandesh.R

/** Open-source software inside Sandesh. Every part shipped in the app is under the Apache License 2.0. */
data class OpenSourcePart(val name: String, val detail: String, val copyright: String)

val openSourceParts = listOf(
    OpenSourcePart(
        "Android Jetpack (AndroidX)",
        "Core, Activity, Fragment, Lifecycle, Biometric, ExifInterface, ProfileInstaller and the libraries they use",
        "Copyright The Android Open Source Project",
    ),
    OpenSourcePart(
        "Jetpack Compose",
        "UI, Foundation, Animation, Runtime and Material 3",
        "Copyright The Android Open Source Project",
    ),
    OpenSourcePart(
        "Kotlin",
        "Standard library, kotlinx.coroutines and JetBrains annotations",
        "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors",
    ),
    OpenSourcePart(
        "Guava ListenableFuture",
        "Used inside AndroidX",
        "Copyright The Guava Authors",
    ),
    OpenSourcePart(
        "Material Symbols",
        "The icons in Sandesh's screens",
        "Copyright Google LLC",
    ),
)

/**
 * Splits the license into paragraphs, so the long text scrolls smoothly. The file's hard line breaks
 * and indents are for an 80-column terminal, so a paragraph's lines are joined and wrap to the phone's
 * width. A block of short lines (the title at the top) keeps its line breaks.
 */
internal fun licenseParagraphs(text: String): List<String> =
    text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).map { p ->
        val lines = p.lines().map { it.trim() }.filter { it.isNotEmpty() }
        lines.joinToString(if (lines.size > 1 && lines.all { it.length <= 45 }) "\n" else " ")
    }.filter { it.isNotBlank() }

/** Lists the open-source parts and shows the license text, read from the app itself (no internet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenSourceLicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val license = remember {
        runCatching {
            context.resources.openRawResource(R.raw.apache_license_2_0).bufferedReader().use { it.readText() }
        }.getOrDefault("").let(::licenseParagraphs)
    }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Open-source licenses") },
                navigationIcon = { IconButton(onClick = onBack) { Sym(R.drawable.sym_arrow_back, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Sandesh is built with these open-source parts. Each is used under the Apache License 2.0, shown in full below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(openSourceParts, key = { it.name }) { part ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(part.name, style = MaterialTheme.typography.titleMedium)
                        Text(part.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${part.copyright} · Apache License 2.0",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            item {
                Text(
                    "Apache License 2.0",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(license) { paragraph ->
                Text(paragraph, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
