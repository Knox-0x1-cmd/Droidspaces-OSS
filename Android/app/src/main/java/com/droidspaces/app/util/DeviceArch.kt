package com.droidspaces.app.util

import android.content.Context
import android.os.Build

/**
 * Mapping from the device's primary ABI to the arch string rootfs.json uses.
 * PRoot mode is aarch64 only, which [com.droidspaces.app.proot.ProotBackend]
 * enforces, but the catalog is filtered with the same value either way.
 */
object DeviceArch {
    private fun nativeSuffix(): String {
        val abi = Build.SUPPORTED_ABIS[0]
        return when {
            abi.contains("arm64") || abi.contains("aarch64") -> "aarch64"
            abi.contains("armeabi") || abi.contains("arm") -> "armhf"
            abi.contains("x86_64") -> "x86_64"
            abi.contains("x86") -> "x86"
            else -> "aarch64"
        }
    }

    fun suffix(context: Context): String {
        val native = nativeSuffix()
        if (!PreferencesManager.getInstance(context).treatAs64Bit) return native
        return when (native) {
            "armhf" -> "aarch64"
            "x86" -> "x86_64"
            else -> native
        }
    }
}
