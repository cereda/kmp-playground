// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

/**
 * The kpathsea variables the wayfinder curates: the distribution's
 * trees and the user/system configuration and var trees — the names
 * a path finder plausibly gets asked for. The escape hatch (the
 * string overload of [Wayfinder.variable]) speaks any other.
 */
public enum class Variable {
    /** The distribution's main tree. */
    TEXMFDIST,

    /** The system-wide local tree (famously optional). */
    TEXMFLOCAL,

    /** The user's own tree. */
    TEXMFHOME,

    /** The system-wide configuration tree. */
    TEXMFSYSCONFIG,

    /** The user's configuration tree. */
    TEXMFCONFIG,

    /** The system-wide writable ("var") tree. */
    TEXMFSYSVAR,

    /** The user's writable ("var") tree. */
    TEXMFVAR,

    /** The installation's root. */
    TEXMFROOT,
}
