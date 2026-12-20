// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import okio.FileSystem

/** The platform file system used by the file inspection cache. */
internal expect val platformFileSystem: FileSystem
