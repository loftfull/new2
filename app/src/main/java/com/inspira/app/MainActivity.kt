package com.inspira.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.BundleCompat
import com.inspira.app.recovery.RecoveryApp
import com.inspira.app.recovery.LibraryProjectSettings
import com.inspira.app.recovery.LibraryStore
import com.inspira.app.recovery.backfillSourceIcons
import kotlinx.coroutines.flow.first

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
            LaunchedEffect(Unit) {
                val library = LibraryStore.get(applicationContext, LibraryProjectSettings(applicationContext).active().id)
                val entries = library.entries.first { it.isNotEmpty() }
                backfillSourceIcons(applicationContext, entries)
            }
            val share = pendingShares.firstOrNull()
            RecoveryApp(share) {
                if (share != null && pendingShares.firstOrNull() === share) pendingShares = pendingShares.drop(1)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelableArrayList("pendingShares", ArrayList(pendingShares))
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingShare(intent)?.let { pendingShares = pendingShares + it }
    }

    private fun incomingShare(intent: Intent): Intent? =
        intent.takeIf { it.action == Intent.ACTION_SEND || it.action == Intent.ACTION_SEND_MULTIPLE }
}
