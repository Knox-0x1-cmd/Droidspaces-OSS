// SPDX-License-Identifier: GPL-3.0-or-later
package com.droidspaces.app.proot

import android.content.Context
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient

/**
 * Opens a shell in a PRoot container.
 *
 * Unlike DroidspacesTerminalSession there is no su and no sh -c wrapper: the
 * session execs the app's own proot binary directly, so it runs as the app user
 * and never asks the root manager for anything.
 */
object ProotTerminalSession {
    fun create(
        context: Context,
        sessionClient: TerminalSessionClient,
        name: String,
    ): TerminalSession {
        // prootArgs keeps the proot path at element 0, which is also argv[0].
        val args = ProotBackend.prootArgs(context, name) + listOf("/bin/sh", "-l")
        return TerminalSession(
            /* shellPath   = */ args[0],
            /* workingDir  = */ context.filesDir.absolutePath,
            /* args        = */ args.toTypedArray(),
            /* env         = */ ProotBackend.guestEnv(context).toTypedArray(),
            /* rows        = */ TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS,
            /* client      = */ sessionClient,
        )
    }
}
