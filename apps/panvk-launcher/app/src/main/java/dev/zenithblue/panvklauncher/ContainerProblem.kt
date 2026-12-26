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
    private var problem by mutableStateOf<UserMessage?>(null)
    /** In the language of the app at the time of reading. */
    val text get() = problem?.text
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

    fun report(problem: UserMessage, found: ContainerCheck.Result? = null, instead: Fix? = null, again: Boolean = false) {
        this.problem = problem
        this.found = found
        this.instead = instead
        this.again = again
        open = true
    }

    fun solved() { problem = null; open = false }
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
        title = { Text(Lang.s(if (renew) R.string.windows_renew_title else R.string.windows_problem_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (renew) Lang.s(R.string.windows_renew_text) else ContainerProblem.text.orEmpty())
            }
        },
        confirmButton = {
            Column {
                when {
                    renew -> TextButton(onClick = { answer(Fix.RENEW) }) { Text(Lang.s(R.string.windows_renew)) }
                    damaged != null -> {
                        TextButton(onClick = { answer(Fix.REPAIR) }) {
                            Text(Lang.s(if (damaged.tried) R.string.common_try_again else if (damaged.unfinished) R.string.windows_set_up_again else R.string.windows_repair))
                        }
                        if (damaged.tried) TextButton(onClick = { renew = true }) { Text(Lang.s(R.string.windows_renew)) }
                    }
                    instead != null -> TextButton(onClick = { ContainerProblem.open = false; onFix(instead, true) }) { Text(Lang.s(R.string.windows_use_ours)) }
                    ContainerProblem.again -> TextButton(onClick = { ContainerProblem.open = false; onFix(Fix.NONE, false) }) { Text(Lang.s(R.string.common_try_again)) }
                    else -> TextButton(onClick = { answer(Fix.NONE) }) { Text(Lang.s(R.string.common_ok)) }
                }
            }
        },
        dismissButton = {
            if (renew) TextButton(onClick = { renew = false }) { Text(Lang.s(R.string.common_back)) }
            else if (damaged != null || instead != null || ContainerProblem.again) TextButton(onClick = { answer(Fix.NONE) }) { Text(Lang.s(R.string.common_not_now)) }
        }
    )
}
