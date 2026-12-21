package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

class ManagedActivityResultLauncher<I, O>(private val contract: ActivityResultContract<I, O>, private val cb: () -> ((O) -> Unit)) {
    fun launch(input: I) { cb()(contract.run(input)) }
}

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): ManagedActivityResultLauncher<I, O> {
    val latest = rememberUpdatedState(onResult)
    return remember(contract) { ManagedActivityResultLauncher(contract) { latest.value } }
}
