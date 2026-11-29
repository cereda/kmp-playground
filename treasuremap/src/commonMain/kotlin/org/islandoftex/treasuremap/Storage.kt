// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Where a database lives. Pass one to [TreasureMapDb.open] / [treasureMap]:
 *
 * ```
 * treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/db"))      // a directory of files
 * treasureMap(Storage.file(FileSystem.SYSTEM, "/data/app.tmap"))   // ONE portable file
 * ```
 *
 * A storage knows what it owns: the single-file variant opens a [TreasureMapFileSystem] container and the
 * database closes it again; the directory variant never closes the [FileSystem] you hand it.
 * New backends (in-memory, browser storage, ...) are new factories here, not new entry points.
 */
public sealed class Storage {
    /** True for the single portable-file kind: a read-only open (cross-process follower) is directory-mode only. */
    internal abstract val isSingleFile: Boolean

    internal class Opened(
        val fs: FileSystem,
        val dir: Path,
        val close: (() -> Unit)?,
        val lockPath: Path,
        /** The file system the LOCK lives on: the container wraps [fs] for single-file mode, and the lock must
         * never be written THROUGH it (it would land inside the container's bytes). */
        val lockFs: FileSystem,
    )

    internal abstract fun open(): Opened

    private class Directory(
        val fs: FileSystem,
        val path: Path,
    ) : Storage() {
        override val isSingleFile = false

        override fun open() = Opened(fs, path, null, path / "LOCK", fs)
    }

    private class SingleFile(
        val host: FileSystem,
        val path: Path,
    ) : Storage() {
        override val isSingleFile = true

        override fun open(): Opened {
            val container = TreasureMapFileSystem.open(host, path)
            // the lock is a SIBLING of the container file on the HOST, not an entry inside it: the container's
            // internal layout stays exactly what the format documents
            return Opened(container, "/".toPath(), container::shutdown, path.parent!! / "${path.name}.lock", host)
        }
    }

    /** Factories for the supported kinds of storage. */
    public companion object {
        /** A directory of files on [fs]. Created if missing. Any Okio `FileSystem` works. */
        public fun directory(
            fs: FileSystem,
            path: Path,
        ): Storage = Directory(fs, path)

        /** Same as the [Path] overload, with the path given as a string. */
        public fun directory(
            fs: FileSystem,
            path: String,
        ): Storage = Directory(fs, path.toPath())

        /** One portable file on [host], managed by a [TreasureMapFileSystem]. Created if missing. */
        public fun file(
            host: FileSystem,
            path: Path,
        ): Storage = SingleFile(host, path)

        /** Same as the [Path] overload, with the path given as a string. */
        public fun file(
            host: FileSystem,
            path: String,
        ): Storage = SingleFile(host, path.toPath())
    }
}
