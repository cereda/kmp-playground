// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

/**
 * kpsewhich's lookup modifiers, grouped: named arguments give the
 * ergonomics, and the object extends without breaking the calls.
 * Every field rides the option the comment names; the unset ones
 * stay out of the command line.
 *
 * @property format the file type to restrict the search to (the
 *   `--format` option; kpsewhich's own vocabulary, e.g.
 *   `TeX System Documentation`).
 * @property path an explicit search path (the `--path` option),
 *   riding the kpathsea expansions.
 * @property subdir only answers whose directory ends with this
 *   suffix (the `--subdir` option).
 * @property mustExist search the disk as well as the ls-R database
 *   (the `--must-exist` option).
 * @property casefold fall back to a case-insensitive search when
 *   no exact match answers (the `--casefold-search` option).
 * @property dpi the base resolution for the font lookups (the
 *   `--dpi` option; the PK/GF world's concern).
 * @property mode the device name for `$MAKETEX_MODE` (the `--mode`
 *   option).
 * @property engine the engine name (the `--engine` option — the
 *   format files' usual companion).
 * @property progname the program name the search should wear (the
 *   `--progname` option — program-specific paths respond to it).
 * @property noMktex the generation kinds to refuse (the
 *   `--no-mktex` option, one per kind: pk, mf, tex, tfm — the
 *   tags sort into the command line, whatever the set's order).
 */
public data class LookupOptions(
    public val format: String? = null,
    public val path: String? = null,
    public val subdir: String? = null,
    public val mustExist: Boolean = false,
    public val casefold: Boolean = false,
    public val dpi: Int? = null,
    public val mode: String? = null,
    public val engine: String? = null,
    public val progname: String? = null,
    public val noMktex: Set<String> = emptySet(),
)
