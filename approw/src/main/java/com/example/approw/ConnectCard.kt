package com.example.approw

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.approw.calendar.CalendarJob
import com.example.approw.pills.FetchJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens GitHub's page for a new key, filled in: it can only read. Eddy still picks the repository there. */
private const val NEW_KEY = "https://github.com/settings/personal-access-tokens/new" +
    "?name=Widget&description=Calendar+and+pills+on+the+phone&target_name=eddybaker016-del&expires_in=none&contents=read"

/** Shown only until the app has its own key. */
@Composable
fun ConnectCard(onConnected: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Connect to Claude", style = MaterialTheme.typography.titleMedium)
            Text(
                "Only once, so your calendar and pills come in by themselves.\n" +
                    "1. Tap Make a key. Under Repository access, choose Only select repositories, then Claude-apps.\n" +
                    "2. Generate the key, copy it, and paste it here.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton({
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NEW_KEY)))
                } catch (e: Exception) {
                    problem = "This phone has no browser to open GitHub"
                }
            }, Modifier.fillMaxWidth()) { Text("Make a key") }
            OutlinedTextField(
                key, { key = it }, label = { Text("Key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({
                busy = true
                problem = null
                scope.launch {
                    problem = withContext(Dispatchers.IO) {
                        try {
                            Cloud.connect(ctx, key.filterNot(Char::isWhitespace))
                            null
                        } catch (e: CloudProblem) {
                            e.message
                        } catch (e: Exception) {
                            "Couldn't reach GitHub. Check the internet and try again"
                        }
                    }
                    busy = false
                    if (problem == null) {
                        CalendarJob.now(ctx)
                        withContext(Dispatchers.IO) { FetchJob.fetch(ctx.applicationContext) }
                        onConnected()
                    }
                }
            }, Modifier.fillMaxWidth(), enabled = !busy && key.isNotBlank()) { Text(if (busy) "Connecting" else "Connect") }
        }
    }
}
