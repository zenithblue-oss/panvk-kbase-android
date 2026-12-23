package dev.zenithblue.panvklauncher

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/** Why setup() does not touch the container ([ContainerCheck.Result.text]). */
object ContainerProblem {
    var text by mutableStateOf<String?>(null)
        private set
    var open by mutableStateOf(false)
    fun report(problem: String) { text = problem; open = true }
    fun solved() { text = null; open = false }
}

/** Stays until it is answered. Every start of the app and every attempt to run something shows it again. */
@Composable
fun ContainerProblemDialog() {
    if (ContainerProblem.open) AlertDialog(
        onDismissRequest = {},
        title = { Text("Windows files cannot be used") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(ContainerProblem.text.orEmpty()) } },
        confirmButton = { TextButton(onClick = { ContainerProblem.open = false }) { Text("OK") } }
    )
}
