package com.stash.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.stash.core.data.privatesync.PrivateLibrarySync
import com.stash.core.data.privatesync.PrivateSyncError
import com.stash.core.data.privatesync.PrivateSyncException
import com.stash.core.data.privatesync.PrivateSyncResult
import com.stash.core.data.privatesync.PrivateSyncStatus
import com.stash.feature.settings.components.SettingsSectionLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class PrivateSyncUiState(
    val status: PrivateSyncStatus? = null,
    val busy: Boolean = true,
    val error: PrivateSyncError? = null,
    val result: PrivateSyncResult? = null,
    val code: String? = null,
) {
    override fun toString() = "PrivateSyncUiState(redacted)"
}

@HiltViewModel
class PrivateSyncViewModel @Inject constructor(private val sync: PrivateLibrarySync) : ViewModel() {
    private val mutable = MutableStateFlow(PrivateSyncUiState())
    internal val state = mutable.asStateFlow()

    init {
        launchOperation(initial = true) {
            val status = sync.status()
            mutable.update { it.copy(status = status) }
        }
    }

    private fun launchOperation(initial: Boolean = false, block: suspend () -> Unit) {
        if (!initial && mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null, result = null, code = null) }
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: PrivateSyncException) { mutable.update { it.copy(error = e.reason) } }
            catch (_: Exception) { mutable.update { it.copy(error = PrivateSyncError.UNKNOWN) } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun configure(owner: String, token: String) = launchOperation {
        val status = sync.configure(owner, token)
        mutable.update { it.copy(status = status) }
    }

    fun join(code: String) = launchOperation {
        val status = sync.join(code)
        mutable.update { it.copy(status = status) }
        val result = sync.receive()
        mutable.update { it.copy(result = result) }
    }

    fun publish() = launchOperation {
        val result = sync.publish()
        mutable.update { it.copy(result = result) }
    }

    fun receive() = launchOperation {
        val result = sync.receive()
        mutable.update { it.copy(result = result) }
    }

    fun reveal() = launchOperation {
        val code = sync.code()
        mutable.update { it.copy(code = code) }
    }

    fun hideCode() { mutable.update { it.copy(code = null) } }

    fun disconnect() = launchOperation {
        sync.disconnect()
        mutable.update { it.copy(status = null) }
    }
}

@Composable
internal fun PrivateLibrarySyncSection(viewModel: PrivateSyncViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status = state.status
    var setup by remember { mutableStateOf<Int?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    val context = LocalContext.current
    DisposableEffect(viewModel) { onDispose { viewModel.hideCode() } }

    SettingsSectionLabel(stringResource(R.string.sonora_private_sync_title))
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.sonora_private_sync_intro), style = MaterialTheme.typography.bodyMedium)
        if (status == null) {
            Button(onClick = { setup = 1 }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sonora_private_sync_setup))
            }
            OutlinedButton(onClick = { setup = 2 }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sonora_private_sync_join))
            }
            if (state.error == PrivateSyncError.STORAGE) {
                TextButton(onClick = { confirmDisconnect = true }, enabled = !state.busy) {
                    Text(stringResource(R.string.sonora_private_sync_disconnect))
                }
            }
        } else {
            Text(
                stringResource(if (status.publisher) R.string.sonora_private_sync_publisher else R.string.sonora_private_sync_receiver, status.owner),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(if (status.publisher) R.string.sonora_private_sync_publish_hint else R.string.sonora_private_sync_receive_hint),
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { if (status.publisher) viewModel.publish() else viewModel.receive() },
                enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (status.publisher) R.string.sonora_private_sync_publish else R.string.sonora_private_sync_receive))
            }
            if (status.publisher) {
                OutlinedButton(onClick = viewModel::reveal, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.sonora_private_sync_show_code))
                }
            }
            TextButton(onClick = { confirmDisconnect = true }, enabled = !state.busy) {
                Text(stringResource(R.string.sonora_private_sync_disconnect))
            }
        }
        if (state.busy) CircularProgressIndicator()
        state.error?.let {
            val message = when (it) {
                PrivateSyncError.INVALID_CODE -> R.string.sonora_private_sync_error_code
                PrivateSyncError.INVALID_REPOSITORY -> R.string.sonora_private_sync_error_repo
                PrivateSyncError.AUTH -> R.string.sonora_private_sync_error_auth
                PrivateSyncError.NETWORK -> R.string.sonora_private_sync_error_network
                PrivateSyncError.CONFLICT -> R.string.sonora_private_sync_error_conflict
                PrivateSyncError.NO_SNAPSHOT -> R.string.sonora_private_sync_error_empty
                PrivateSyncError.TOO_LARGE -> R.string.sonora_private_sync_error_size
                PrivateSyncError.INVALID_SNAPSHOT -> R.string.sonora_private_sync_error_snapshot
                PrivateSyncError.STORAGE -> R.string.sonora_private_sync_error_storage
                PrivateSyncError.WRONG_ROLE, PrivateSyncError.UNKNOWN -> R.string.sonora_private_sync_error_other
            }
            Text(stringResource(message), color = MaterialTheme.colorScheme.error)
        }
        state.result?.let { result ->
            val c = result.counts
            Text(stringResource(if (status?.publisher == true) R.string.sonora_private_sync_published else R.string.sonora_private_sync_received,
                c.tracks, c.playlists, c.likes, c.skipped), style = MaterialTheme.typography.bodyMedium)
            if (result.unchanged) Text(stringResource(R.string.sonora_private_sync_unchanged))
        }
    }
    setup?.let { mode ->
        var owner by remember(mode) { mutableStateOf("") }
        var secret by remember(mode) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { setup = null },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(stringResource(if (mode == 1) R.string.sonora_private_sync_setup else R.string.sonora_private_sync_join)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode == 1) {
                        Text(stringResource(R.string.sonora_private_sync_setup_hint))
                        OutlinedTextField(value = owner, onValueChange = { owner = it.take(39) },
                            label = { Text(stringResource(R.string.sonora_private_sync_owner)) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(value = secret, onValueChange = { secret = it.take(4096) },
                        label = { Text(stringResource(if (mode == 1) R.string.sonora_private_sync_token else R.string.sonora_private_sync_code)) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                }
            },
            confirmButton = {
                TextButton(enabled = secret.isNotBlank() && (mode != 1 || owner.isNotBlank()), onClick = {
                    if (mode == 1) viewModel.configure(owner, secret) else viewModel.join(secret)
                    secret = ""
                    setup = null
                }) { Text(stringResource(R.string.sonora_private_sync_confirm)) }
            },
            dismissButton = { TextButton(onClick = { setup = null }) { Text(stringResource(R.string.sonora_private_sync_cancel)) } },
        )
    }
    state.code?.let { code ->
        AlertDialog(
            onDismissRequest = viewModel::hideCode,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(stringResource(R.string.sonora_private_sync_code)) },
            text = {
                Text(stringResource(R.string.sonora_private_sync_code_warning))
            },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("Sonora", code)
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                    clipboard.setPrimaryClip(clip)
                    viewModel.hideCode()
                }) { Text(stringResource(R.string.sonora_private_sync_copy)) }
            },
            dismissButton = { TextButton(onClick = viewModel::hideCode) { Text(stringResource(R.string.sonora_private_sync_cancel)) } },
        )
    }
    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text(stringResource(R.string.sonora_private_sync_disconnect)) },
            text = { Text(stringResource(R.string.sonora_private_sync_disconnect_hint)) },
            confirmButton = { TextButton(onClick = { confirmDisconnect = false; viewModel.disconnect() }) {
                Text(stringResource(R.string.sonora_private_sync_disconnect))
            } },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text(stringResource(R.string.sonora_private_sync_cancel)) } },
        )
    }
}
