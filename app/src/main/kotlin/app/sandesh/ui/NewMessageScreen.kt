package app.sandesh.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pick a recipient (type a number or choose a contact) and write the first message. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewMessageScreen(
    initialText: String,
    onBack: () -> Unit,
    onSend: (address: String, text: String, subId: Int?, image: Uri?) -> Unit,
    initialImage: Uri? = null,
) {
    val context = LocalContext.current
    val sims = remember { activeSims(context) }
    var sim by remember { mutableStateOf(sims.firstOrNull { it.subId == app.sandesh.settings.Prefs.get(context).defaultSim } ?: sims.firstOrNull()) }
    var to by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable(initialText) { mutableStateOf(initialText) }
    var image by remember(initialImage) { mutableStateOf(initialImage) }
    var sending by remember { mutableStateOf(false) }

    // Opens the phone's picker on phone numbers, so the user chooses the exact number (for a
    // contact with several) and Android lets us read just that one, even without Contacts access.
    val scope = rememberCoroutineScope()
    val pickNumber = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch {
            val number = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull()
            }
            // Add to the list, so several contacts make a group message.
            if (!number.isNullOrBlank()) to = listOf(to.trim().trimEnd(','), number).filter { it.isNotBlank() }.joinToString(", ")
            else android.widget.Toast.makeText(context, "Couldn't read that contact's number", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New message") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Sym(app.sandesh.R.drawable.sym_arrow_back, "Back") }
                },
            )
        },
        bottomBar = {
            Composer(
                text = text,
                onTextChange = { text = it },
                sims = sims,
                sim = sim,
                onSimChange = { sim = it },
                image = image,
                onImageChange = { image = it },
                sendEnabled = to.isNotBlank() && !sending,
                onSend = {
                    if (to.isNotBlank() && !sending) {
                        sending = true
                        onSend(to.trim(), text.trim(), sim?.subId, image)
                        sending = false
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            OutlinedTextField(
                value = to,
                onValueChange = { to = it },
                label = { Text("To") },
                supportingText = { Text("Add several numbers or contacts for a group message") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                leadingIcon = { Sym(app.sandesh.R.drawable.sym_person, null) },
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(
                onClick = {
                    runCatching { pickNumber.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
                        .onFailure { android.widget.Toast.makeText(context, "No contacts app on this phone", android.widget.Toast.LENGTH_SHORT).show() }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Sym(app.sandesh.R.drawable.sym_group, null)
                Spacer(Modifier.width(12.dp))
                Text("Choose from contacts", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
