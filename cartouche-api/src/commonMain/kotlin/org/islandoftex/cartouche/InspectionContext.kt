// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * A place in the generated TeX document where an inspection happens.
 *
 * The target requirement `T` constrains which inspection scopes accept the
 * context. Common contexts require [TeXTarget]; LaTeX-only contexts require
 * [TeXTarget.LaTeX].
 */
public sealed interface InspectionContext<in T : TeXTarget> {
    /**
     * An environment surrounding the inspected sequence.
     *
     * @property name the environment's name.
     */
    public data class Environment(
        public val name: String,
    ) : InspectionContext<TeXTarget> {
        init {
            DomainValidation.requireName(name, "inspection environment's name")
        }
    }

    /**
     * TeX code placed immediately before the inspected sequence.
     *
     * @property code the TeX source.
     */
    public data class Before(
        public val code: String,
    ) : InspectionContext<TeXTarget> {
        init {
            DomainValidation.requireCode(code, "inspection context's code")
        }
    }

    /**
     * TeX code placed immediately after the inspected sequence.
     *
     * @property code the TeX source.
     */
    public data class After(
        public val code: String,
    ) : InspectionContext<TeXTarget> {
        init {
            DomainValidation.requireCode(code, "inspection context's code")
        }
    }

    /**
     * Additional TeX code placed in the preamble before the inspection.
     *
     * @property code the TeX source.
     */
    public data class OtherCode(
        public val code: String,
    ) : InspectionContext<TeXTarget> {
        init {
            DomainValidation.requireCode(code, "inspection context's code")
        }
    }

    /** The inspection happens inside the document's preamble. */
    public data object Preamble : InspectionContext<TeXTarget.LaTeX>

    /** The inspection happens before the document class is loaded. */
    public data object BeforeClass : InspectionContext<TeXTarget.LaTeX>
}
