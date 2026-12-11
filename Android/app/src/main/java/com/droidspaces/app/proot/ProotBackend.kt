// SPDX-License-Identifier: GPL-3.0-or-later
package com.droidspaces.app.proot

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Runs a Linux rootfs under PRoot as the app user.
 *
 * The native backend needs CAP_SYS_ADMIN for mount, setns and pivot_root, which
 * an unrooted app never has. PRoot needs none of that: it traces the guest and
 * rewrites the path and uid syscalls, so the guest sees a chroot and uid 0
 * without the kernel granting either. What it cannot give back is real
 * namespaces, so this mode shares the host network and does not isolate the
 * guest from the app sandbox.
 *
 * Everything here is owned by the app, so no su call is involved.
 */
object ProotBackend {
    private const val PROOT_ASSET = "binaries/proot-aarch64"

    /** The host PATH points at the app's own usr/bin, which is not in the rootfs. */
    private const val GUEST_PATH =
        "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    private val SAFE_NAME = Regex("^[A-Za-z0-9._ -]+$")

    fun binDir(context: Context): File = File(context.filesDir, "bin")
    fun proot(context: Context): File = File(binDir(context), "proot")
    fun tmpDir(context: Context): File = File(context.filesDir, "proot-tmp")
    fun containersDir(context: Context): File = File(context.filesDir, "proot-containers")

    fun containerDir(context: Context, name: String): File =
        File(containersDir(context), sanitize(name))

    fun rootfs(context: Context, name: String): File =
        File(containerDir(context, name), "rootfs")

    /** The bundled PRoot is aarch64 only, so a 32-bit device has no PRoot mode. */
    val supported: Boolean
        get() = Build.SUPPORTED_ABIS.firstOrNull()
            ?.let { it.contains("arm64") || it.contains("aarch64") } ?: false

    fun installed(context: Context): Boolean = proot(context).canExecute()

    /**
     * Copies the binary out of assets once. It has to sit on a filesystem the
     * app can execute from, which is the files directory; the asset itself can
     * only be read.
     */
    fun install(context: Context): Result<Unit> = runCatching {
        check(supported) { "PRoot mode needs a 64-bit ARM device" }
        binDir(context).mkdirs()
        tmpDir(context).mkdirs()
        containersDir(context).mkdirs()
        copyAsset(context, PROOT_ASSET, proot(context))
        check(proot(context).canExecute()) { "proot is not executable" }
    }

    private fun copyAsset(context: Context, asset: String, target: File) {
        if (target.isFile && target.length() > 0L) return
        val temp = File(target.parentFile, target.name + ".tmp")
        context.assets.open(asset).use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        }
        // A stale target from a previous install would keep the rename from landing.
        target.delete()
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IllegalStateException("Cannot install $asset")
        }
        check(target.setExecutable(true, false)) { "Cannot make ${target.name} executable" }
    }

    fun list(context: Context): List<String> =
        containersDir(context).listFiles()
            ?.filter { it.isDirectory && File(it, "rootfs").isDirectory }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()

    /** Directory-safe name: spaces become dashes, everything else unsafe is dropped. */
    fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._ -]"), "")
            .replace(" ", "-")
            .trim()
            .takeIf { it.isNotEmpty() && it != "." && it != ".." }
            ?: "rootfs"

    private fun isSafe(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && SAFE_NAME.matches(name)

    /** A name that is safe for a path and does not shadow an existing container. */
    fun uniqueName(context: Context, base: String): String {
        val safe = sanitize(base)
        if (!containerDir(context, safe).exists()) return safe
        var index = 2
        while (containerDir(context, "$safe-$index").exists()) index++
        return "$safe-$index"
    }

    /** Installs from a rootfs catalog entry, the same catalog the installer reads. */
    suspend fun importFromUrl(
        context: Context,
        name: String,
        url: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            install(context).getOrThrow()
            require(isSafe(name)) { "Invalid container name" }
            val rootfs = rootfs(context, name)
            require(!rootfs.exists()) { "A container named '$name' already exists" }

            val archive = File(context.cacheDir, "rootfs-download${extensionOf(url)}")
            try {
                download(url, archive)
                RootfsArchive.extract(archive, rootfs)
            } finally {
                archive.delete()
            }

            writeResolver(context, name)
        }
    }

    /** Installs from a tarball the user picked with the system file picker. */
    suspend fun importTarball(
        context: Context,
        uri: Uri,
        name: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            install(context).getOrThrow()
            require(isSafe(name)) { "Invalid container name" }
            val rootfs = rootfs(context, name)
            require(!rootfs.exists()) { "A container named '$name' already exists" }

            val archive = File(context.cacheDir, "rootfs-import.bin")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(archive).use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("Cannot open the selected file")
                RootfsArchive.extract(archive, rootfs)
            } finally {
                archive.delete()
            }

            writeResolver(context, name)
        }
    }

    /**
     * GitHub serves release assets through a redirect to a signed URL, and
     * HttpURLConnection follows it only when the host matches, so redirects are
     * handled here instead of trusting the default.
     */
    private fun download(url: String, target: File) {
        var current = url
        repeat(5) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Droidspaces")
            }
            try {
                when (connection.responseCode) {
                    in 300..399 -> {
                        current = connection.getHeaderField("Location")
                            ?: throw IOException("Redirect without a target")
                    }
                    200 -> {
                        connection.inputStream.use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        }
                        return
                    }
                    else -> throw IOException("Download failed: HTTP ${connection.responseCode}")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    private fun extensionOf(url: String): String = when {
        url.endsWith(".tar.xz", ignoreCase = true) -> ".tar.xz"
        url.endsWith(".tar.gz", ignoreCase = true) -> ".tar.gz"
        else -> ".tar.xz"
    }

    /** musl reads /etc/resolv.conf and Android has none to bind, so the guest gets a file. */
    private fun writeResolver(context: Context, name: String) {
        val etc = File(rootfs(context, name), "etc").apply { mkdirs() }
        val resolver = File(etc, "resolv.conf")
        // The images ship this as a symlink into systemd's runtime directory, which
        // does not exist under PRoot. Writing through it would fail, so unlink first.
        resolver.delete()
        resolver.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
    }

    fun delete(context: Context, name: String): Result<Unit> = runCatching {
        val dir = containerDir(context, name)
        val base = containersDir(context).canonicalPath
        // A name that resolves outside the base would delete arbitrary app data.
        require(dir.canonicalPath.startsWith(base + File.separator)) { "Refusing to delete $name" }
        dir.deleteRecursively()
    }

    /**
     * The proot invocation shared by the terminal. Element 0 is the proot path
     * itself: TerminalSession hands the array to execvp unchanged, so it doubles
     * as argv[0].
     */
    fun prootArgs(context: Context, name: String): List<String> {
        val rootfs = rootfs(context, name)
        return listOf(
            proot(context).absolutePath,
            "-0",
            "--kill-on-exit",
            "-r", rootfs.absolutePath,
            "-w", "/",
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${context.filesDir.absolutePath}:/host",
        )
    }

    /** Environment for the proot process itself; the guest inherits it. */
    fun guestEnv(context: Context): List<String> = listOf(
        "PROOT_TMP_DIR=${tmpDir(context).absolutePath}",
        "PATH=$GUEST_PATH",
        "HOME=/root",
        "TERM=xterm-256color",
        "LANG=C.UTF-8",
        "TMPDIR=/tmp",
    )
}
