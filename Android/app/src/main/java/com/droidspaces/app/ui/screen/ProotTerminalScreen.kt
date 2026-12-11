// SPDX-License-Identifier: GPL-3.0-or-later
package com.droidspaces.app.ui.screen

import android.app.Activity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import com.droidspaces.app.proot.ProotTerminalSession
import com.droidspaces.app.ui.terminal.TerminalBackEnd
import com.droidspaces.app.util.PreferencesManager
import com.termux.view.TerminalView

/**
 * A terminal attached to a PRoot container. The session is created in the
 * TerminalView factory, so it survives recomposition but is rebuilt if the
 * view itself is recreated.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProotTerminalScreen(
    containerName: String,
    onNavigateBack: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? Activity
    val fontSizePx = remember { PreferencesManager.getInstance(context).terminalFontSizePx }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(containerName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (activity == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text("This screen needs an activity", color = MaterialTheme.colorScheme.error)
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    TerminalView(ctx, null).apply {
                        setTextSize(fontSizePx)
                        keepScreenOn = true
                        isFocusableInTouchMode = true

                        val client = TerminalBackEnd(
                            terminal = this,
                            activity = activity,
                            initialFontSizePx = fontSizePx,
                            onSessionFinished = onNavigateBack,
                        )
                        val session = ProotTerminalSession.create(ctx, client, containerName)
                        session.updateTerminalSessionClient(client)
                        attachSession(session)
                        setTerminalViewClient(client)

                        post { requestFocus() }
                    }
                },
                modifier = Modifier.fillMaxSize().padding(padding)
            )
        }
    }
}
