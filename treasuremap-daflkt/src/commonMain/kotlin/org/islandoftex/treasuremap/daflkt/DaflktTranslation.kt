// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.daflkt

import org.islandoftex.daflkt.ANDNode
import org.islandoftex.daflkt.DaflNode
import org.islandoftex.daflkt.Leaf
import org.islandoftex.daflkt.NOTNode
import org.islandoftex.daflkt.ORNode
import org.islandoftex.daflkt.Operator
import org.islandoftex.treasuremap.Condition
import org.islandoftex.treasuremap.and
import org.islandoftex.treasuremap.eq
import org.islandoftex.treasuremap.gt
import org.islandoftex.treasuremap.gte
import org.islandoftex.treasuremap.isIn
import org.islandoftex.treasuremap.isNotNull
import org.islandoftex.treasuremap.isNull
import org.islandoftex.treasuremap.lt
import org.islandoftex.treasuremap.lte
import org.islandoftex.treasuremap.neq
import org.islandoftex.treasuremap.not
import org.islandoftex.treasuremap.or
import org.islandoftex.treasuremap.startsWith
import kotlin.reflect.KProperty1

/**
 * The translation refused a query (or a leaf): some daflkt operator has no index-served
 * Condition counterpart. The query still works through `TreasureMapCollection.filterByDafl`
 * (the scan-shaped predicate path) — this exception says which leaf was the problem.
 */
public class DaflktTranslationException(
    message: String,
) : RuntimeException(message)

/**
 * One typed column of [findByDafl], seen without its value type: the translation walks a map
 * of these and needs exact [Condition]s back.
 */
internal abstract class TypedColumnBase<T> {
    /** The leaf as a typed Condition (the query's value parsed, correctly typed). */
    abstract fun condition(leaf: Leaf): Condition<T>

    /** The record's value as DaFLKt's string form (the re-check predicate's lookup). */
    abstract fun stringOf(record: T): String?
}

/**
 * One typed column of [findByDafl]: the daflkt field [name], the TreasureMap property (its
 * name is the index name, its getter feeds the condition), and the [parse] that turns the
 * query's string value into the property's type. The [V : Comparable] bound is what makes
 * the translation cast-free: every comparison the query states compares correctly-typed
 * values. (A column of a non-comparable type is predicate-path material: use
 * `TreasureMapCollection.filterByDafl`.)
 */
internal class TypedColumn<T, V : Comparable<V>>(
    public val name: String,
    public val property: KProperty1<T, V?>,
    public val parse: (String) -> V,
) : TypedColumnBase<T>() {
    override fun stringOf(record: T): String? = property.get(record)?.toString()

    /**
     * The leaf as a typed Condition: the existence operators carry no value to parse
     * (`missing` is the null check; DaFLKt's `has` re-checks to non-blank through the
     * predicate); the rest parse once and compare typed.
     */
    override fun condition(leaf: Leaf): Condition<T> =
        when (leaf.operator) {
            is Operator.Missing -> property.isNull()
            is Operator.Has -> property.isNotNull()
            else -> valueCondition(leaf)
        }

    /**
     * The value-bearing operators: the query's value is parsed ONCE, correctly typed, and
     * handed to the infix DSL — no casts anywhere. `not_in` is the negation of `isIn` (a
     * null property stays "not in", matching DaFLKt's missing-property rule);
     * `startsWith` is the one runtime type check (the value's own type proves it).
     */
    private fun valueCondition(leaf: Leaf): Condition<T> {
        val v = parseValue(leaf)
        return when (leaf.operator) {
            is Operator.Equals -> {
                property eq v
            }

            is Operator.NotEquals -> {
                property neq v
            }

            is Operator.GreaterThan -> {
                property gt v
            }

            is Operator.GreaterThanEquals -> {
                property gte v
            }

            is Operator.LessThan -> {
                property lt v
            }

            is Operator.LessThanEquals -> {
                property lte v
            }

            is Operator.In -> {
                property isIn leaf.values.map(parse)
            }

            is Operator.NotIn -> {
                (property isIn leaf.values.map(parse)).not()
            }

            is Operator.StartsWith -> {
                val prefix =
                    v as? String ?: throw DaflktTranslationException(
                        "the daflkt field '${leaf.fieldName}' starts_with needs a String column",
                    )
                @Suppress("UNCHECKED_CAST", "UNCHECKED_CAST_TO_TYPE_PARAMETER")
                (property as KProperty1<T, String?>) startsWith prefix
            }

            // Missing/Has never reach here (the outer condition handles them); the rest of
            // the operator family has no index-served counterpart
            else -> {
                throw DaflktTranslationException(
                    "the daflkt operator ${leaf.operator::class.simpleName} on '${leaf.fieldName}' " +
                        "has no index-served condition; use filterByDafl for this query",
                )
            }
        }
    }

    /** The query's value parsed for THIS column; a failure is a translation failure (the boundary). */
    private fun parseValue(leaf: Leaf): V =
        try {
            parse(leaf.value)
        } catch (e: Exception) {
            throw DaflktTranslationException(
                "the daflkt value '${leaf.value}' does not parse for the field " +
                    "'${leaf.fieldName}' (${e.message})",
            )
        }
}

/**
 * The typed column builder of `TreasureMapCollection.findByDafl`: maps DaFLKt field names
 * to TreasureMap properties with a string parser.
 */
public class DaflktTypedColumns<T> internal constructor() {
    internal val columns = LinkedHashMap<String, TypedColumnBase<T>>()

    /**
     * Maps the daflkt field [name] to [property], parsing the query's string values with
     * [parse]. The property's name is the index TreasureMap may serve the condition from.
     * Redefining a name replaces the previous column.
     */
    public fun <V : Comparable<V>> column(
        name: String,
        property: KProperty1<T, V?>,
        parse: (String) -> V,
    ) {
        columns[name] = TypedColumn(name, property, parse)
    }

    /** Like [column], with the DaFLKt field name taken from the property's name. */
    public fun <V : Comparable<V>> column(
        property: KProperty1<T, V?>,
        parse: (String) -> V,
    ): Unit = column(property.name, property, parse)

    internal fun build(): Map<String, TypedColumnBase<T>> = columns
}

/**
 * Translates a parsed daflkt tree into a typed [Condition]. The result is a SUPERSET of the
 * query's matches (the re-check in `TreasureMapCollection.findByDafl` makes the final
 * semantics exactly daflkt's), and TreasureMap serves it from the indexes the columns'
 * properties have registered.
 */
internal fun <T> translate(
    tree: DaflNode,
    columns: Map<String, TypedColumnBase<T>>,
): Condition<T> =
    when (tree) {
        is ANDNode -> {
            translate(tree.left, columns) and translate(tree.right, columns)
        }

        is ORNode -> {
            translate(tree.left, columns) or translate(tree.right, columns)
        }

        is NOTNode -> {
            translate(tree.left, columns).not()
        }

        is Leaf -> {
            val column =
                columns[tree.fieldName] ?: throw DaflktTranslationException(
                    "no column is registered for the daflkt field '${tree.fieldName}'",
                )
            column.condition(tree)
        }
    }
