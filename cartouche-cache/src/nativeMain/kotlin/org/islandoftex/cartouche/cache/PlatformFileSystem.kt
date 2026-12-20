// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import okio.FileSystem

internal actual val platformFileSystem: FileSystem = FileSystem.SYSTEM
