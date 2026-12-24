package com.example.tournee

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONException
import org.json.JSONObject

/** Someone at work to call or text. Names and numbers come from the private repo, never from this public code. */
data class Contact(val name: String, val number: String)

/** Reads contacts.json; empty when there is none or it can't be read. */
fun parseContacts(text: String?): List<Contact> = try {
    val a = JSONObject(text.orEmpty()).getJSONArray("contacts")
    (0 until a.length()).map { a.getJSONObject(it) }.map { Contact(it.getString("name"), it.getString("number")) }
} catch (e: JSONException) {
    emptyList()
}

/** The people at work, each with a button to call and one to text. */
@Composable
fun ContactsDialog(contacts: List<Contact>, onCall: (Contact) -> Unit, onText: (Contact) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Contacts") },
        text = {
            if (contacts.isEmpty()) Text("Aucun contact pour le moment.")
            LazyColumn {
                items(contacts) { c ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, color = INK, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                            Text(c.number, color = MUTED, fontSize = 15.sp, lineHeight = 19.sp)
                        }
                        RoundButton(Icons.Default.Phone, "Appeler ${c.name}", GREEN) { onCall(c) }
                        RoundButton(Icons.AutoMirrored.Filled.Message, "Écrire à ${c.name}", INK) { onText(c) }
                    }
                    HorizontalDivider(color = RULE)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
    )
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    OutlinedIconButton(
        onClick = onClick, modifier = Modifier.padding(start = 10.dp).size(52.dp), shape = CircleShape, border = BorderStroke(1.5.dp, RULE),
        colors = IconButtonDefaults.outlinedIconButtonColors(containerColor = Color.White, contentColor = tint),
    ) { Icon(icon, label) }
}
