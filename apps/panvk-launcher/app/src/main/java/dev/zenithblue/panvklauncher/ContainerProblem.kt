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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/** What the user has chosen for a damaged container. */
enum class Fix { NONE, REPAIR, RENEW }

/** Why setup() does not touch the container ([ContainerCheck.Result]), or did not finish. */
object ContainerProblem {
    var text by mutableStateOf<String?>(null)
        private set
    var open by mutableStateOf(false)
    /** With [ContainerCheck.State.DAMAGED] there is something to choose. */
    var found by mutableStateOf<ContainerCheck.Result?>(null)
        private set

    /** The Proton of the container is missing: what can go on with PanPlay's instead. */
    var instead by mutableStateOf<Fix?>(null)
        private set

    /** The first setup can be tried again at once. */
    var again by mutableStateOf(false)
        private set

    fun report(problem: String, found: ContainerCheck.Result? = null, instead: Fix? = null, again: Boolean = false) {
        text = problem
        this.found = found
        this.instead = instead
        this.again = again
        open = true
    }

    fun solved() { text = null; open = false }
}

/** Stays until it is answered. Every start of the app and every attempt to run something shows it again. */
@Composable
fun ContainerProblemDialog(onFix: (fix: Fix, ours: Boolean) -> Unit) {
    if (!ContainerProblem.open) return
    val damaged = ContainerProblem.found?.takeIf { it.state == ContainerCheck.State.DAMAGED }
    val instead = ContainerProblem.instead
    var renew by remember { mutableStateOf(false) }
    fun answer(fix: Fix) { ContainerProblem.open = false; if (fix != Fix.NONE) onFix(fix, false) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (renew) "Make new Windows files?" else "Windows files cannot be used") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (renew) RENEW_TEXT else ContainerProblem.text.orEmpty())
            }
        },
        confirmButton = {
            Column {
                when {
                    renew -> TextButton(onClick = { answer(Fix.RENEW) }) { Text("Make new Windows files") }
                    damaged != null -> {
                        TextButton(onClick = { answer(Fix.REPAIR) }) { Text(if (damaged.tried) "Try again" else if (damaged.unfinished) "Set up again" else "Repair") }
                        if (damaged.tried) TextButton(onClick = { renew = true }) { Text("Make new Windows files") }
                    }
                    instead != null -> TextButton(onClick = { ContainerProblem.open = false; onFix(instead, true) }) { Text("Use PanPlay's Proton") }
                    ContainerProblem.again -> TextButton(onClick = { ContainerProblem.open = false; onFix(Fix.NONE, false) }) { Text("Try again") }
                    else -> TextButton(onClick = { answer(Fix.NONE) }) { Text("OK") }
                }
            }
        },
        dismissButton = {
            if (renew) TextButton(onClick = { renew = false }) { Text("Back") }
            else if (damaged != null || instead != null || ContainerProblem.again) TextButton(onClick = { answer(Fix.NONE) }) { Text("Not now") }
        }
    )
}

private const val RENEW_TEXT = "Your saves and settings in Documents and AppData come along.\n\n" +
    "These do not come along: games and programs on C: with the saves in their own folders, saves in ProgramData, and registry settings. " +
    "They stay in a folder \"old\" with a number in the Wine container. Games that were installed on C: have to be installed again.\n\n" +
    "Nothing is deleted. PanPlay needs 1.2 GB of free storage."
