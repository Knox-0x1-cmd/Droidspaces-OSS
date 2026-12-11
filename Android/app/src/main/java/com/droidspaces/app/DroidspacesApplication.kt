package com.droidspaces.app

import android.app.Application
import android.system.Os

class DroidspacesApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        // PRoot keeps its trace bindings under TMPDIR. The app cache is the one
        // directory the sandbox always leaves writable for this process.
        Os.setenv("TMPDIR", cacheDir.absolutePath, true)
    }
}
