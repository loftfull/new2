package com.inspira.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.os.BundleCompat
import com.inspira.app.recovery.HubLoadingState
import com.inspira.app.recovery.RecoveryApp
import com.inspira.app.recovery.RecoveryTheme
import com.inspira.app.recovery.LibraryProjectSettings
import com.inspira.app.recovery.LibraryStore
import com.inspira.app.recovery.backfillSourceIcons
import com.inspira.app.recovery.deviceBackupAvailable
import com.inspira.app.recovery.restoreDeviceLibrarySnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var pendingShares by mutableStateOf(listOf<Intent>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingShares = if (savedInstanceState == null) {
            listOfNotNull(incomingShare(intent))
        } else {
            BundleCompat.getParcelableArrayList(savedInstanceState, "pendingShares", Intent::class.java).orEmpty()
        }
        setContent {
            var restored by remember { mutableStateOf(!deviceBackupAvailable(applicationContext)) }
            var restoreError by remember { mutableStateOf(false) }
            var restoreCompleted by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                try {
                    restoreCompleted = withContext(Dispatchers.IO) { restoreDeviceLibrarySnapshot(applicationContext) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { restoreError = true }
                finally { restored = true }
            }
            if (!restored) {
                RecoveryTheme {
                    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        HubLoadingState("Восстанавливаем локальную библиотеку")
                    }
                }
                return@setContent
            }
            LaunchedEffect(Unit) {
                val library = LibraryStore.get(applicationContext, LibraryProjectSettings(applicationContext).active().id)
                val entries = library.entries.first { it.isNotEmpty() }
                backfillSourceIcons(applicationContext, entries)
            }
            val share = pendingShares.firstOrNull()
            RecoveryApp(share) {
                if (share != null && pendingShares.firstOrNull() === share) pendingShares = pendingShares.drop(1)
            }
            if (restoreError || restoreCompleted) {
                fun closeRestoreMessage() { restoreError = false; restoreCompleted = false }
                RecoveryTheme {
                    AlertDialog(
                        onDismissRequest = ::closeRestoreMessage,
                        title = { Text(if (restoreError) "Копия не восстановилась" else "Библиотека восстановлена") },
                        text = {
                            Text(if (restoreError) "Откройте «Резервная копия и перенос», чтобы выбрать ZIP вручную."
                                else "Чтобы обновлять копию после переноса, включите резервирование в настройках Knowledge Hub.")
                        },
                        confirmButton = { TextButton(onClick = ::closeRestoreMessage) { Text("Готово") } },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelableArrayList("pendingShares", ArrayList(pendingShares))
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incomingShare(intent)?.let { pendingShares = pendingShares + it }
    }

    private fun incomingShare(intent: Intent): Intent? =
        intent.takeIf { it.action == Intent.ACTION_SEND || it.action == Intent.ACTION_SEND_MULTIPLE }
}
