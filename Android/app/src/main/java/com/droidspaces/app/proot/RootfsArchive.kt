// SPDX-License-Identifier: GPL-3.0-or-later
package com.droidspaces.app.proot

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.GZIPInputStream

/**
 * Extracts a rootfs tarball in process.
 *
 * This cannot shell out to a helper: the busybox the app ships for the native
 * backend is killed by the app sandbox's seccomp filter (SIGSYS) before it runs,
 * and PRoot itself needs a rootfs to exist before it can help. A pure Java
 * reader is the only path that works without root.
 */
object RootfsArchive {
    /** Mode bits a directory needs while its children are still being written. */
    private const val EXECUTABLE_BITS = 0x49 // 0111

    fun extract(archive: File, destination: File) {
        val base = destination.canonicalFile
        base.mkdirs()

        open(archive).use { raw ->
            TarArchiveInputStream(raw).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    val path = resolve(base, entry.name)
                    when {
                        entry.isDirectory -> path.mkdirs()

                        entry.isSymbolicLink -> {
                            path.parentFile?.mkdirs()
                            path.delete()
                            Files.createSymbolicLink(path.toPath(), Paths.get(entry.linkName))
                        }

                        entry.isLink -> {
                            path.parentFile?.mkdirs()
                            path.delete()
                            val source = resolve(base, entry.linkName)
                            runCatching { Files.createLink(path.toPath(), source.toPath()) }
                                .onFailure { source.copyTo(path, overwrite = true) }
                            applyMode(path, entry.mode)
                        }

                        else -> {
                            path.parentFile?.mkdirs()
                            path.outputStream().use { output -> tar.copyTo(output) }
                            applyMode(path, entry.mode)
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        }
    }

    /**
     * Entry names come from an upstream tarball, so a name carrying `..` or an
     * absolute path must not be able to write outside the container directory.
     */
    private fun resolve(base: File, name: String): File {
        val file = File(base, name).canonicalFile
        val root = base.path + File.separator
        require(file.path == base.path || file.path.startsWith(root)) {
            "Refusing to extract outside the container: $name"
        }
        return file
    }

    private fun open(archive: File): InputStream {
        val input = archive.inputStream().buffered()
        return when {
            hasMagic(archive, byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)) ->
                XZInputStream(input)
            hasMagic(archive, byteArrayOf(0x1F, 0x8B)) -> GZIPInputStream(input)
            else -> input
        }
    }

    private fun hasMagic(file: File, magic: ByteArray): Boolean {
        val head = ByteArray(magic.size)
        val read = file.inputStream().use { it.read(head) }
        if (read != magic.size) return false
        return magic.indices.all { head[it] == magic[it] }
    }

    /**
     * Tar carries the executable bit, and a rootfs whose /bin is not executable
     * cannot boot. Android can set full modes on its own filesystem, with the
     * execute bit as the fallback if the platform refuses.
     */
    private fun applyMode(file: File, mode: Int) {
        val bits = mode and 0x1FF
        val symbolics = StringBuilder()
        for (shift in intArrayOf(6, 3, 0)) {
            val chunk = (bits shr shift) and 7
            symbolics.append(if (chunk and 4 != 0) 'r' else '-')
            symbolics.append(if (chunk and 2 != 0) 'w' else '-')
            symbolics.append(if (chunk and 1 != 0) 'x' else '-')
        }
        runCatching {
            Files.setPosixFilePermissions(
                file.toPath(),
                PosixFilePermissions.fromString(symbolics.toString())
            )
        }.onFailure {
            file.setExecutable(bits and EXECUTABLE_BITS != 0, false)
        }
    }
}
