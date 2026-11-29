// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlin.reflect.KProperty1

/**
 * A condition on records of type [T], written with property references and the infix operators in this file:
 *
 * ```
 * people.find { (Person::age gte 18) and (Person::tags contains "math") }
 * people.find(Person::name startsWith "Al" or (Person::age between 30..40))
 * ```
 *
 * Unlike a lambda, a condition can be *inspected*: [TreasureMapCollection.find] looks at which properties it mentions
 * and, when an index registered with `index(Person::age)` / `indexMany(Person::tags)` covers them, reads only the
 * matching index range instead of scanning the whole collection. The condition is still evaluated on every
 * candidate, so an index can only make a query faster, never change its result.
 *
 * Comparisons with `null` property values are false (except [neq], [isNull] and [isNotNull]).
 */
public sealed class Condition<T> {
    /** Whether [record] satisfies this condition. */
    public abstract fun matches(record: T): Boolean
}

internal enum class Op { EQ, NEQ, GT, GTE, LT, LTE, BETWEEN, IN, STARTS_WITH, CONTAINS, IS_NULL, IS_NOT_NULL }

/** One comparison of one property. [property] is the property name, which is also the name of its index, if any. */
internal class Cmp<T>(
    val property: String,
    internal val getter: (T) -> Any?,
    val op: Op,
    val a: Any? = null,
    val b: Any? = null,
) : Condition<T>() {
    override fun matches(record: T): Boolean {
        val v = norm(getter(record))
        val a2 = norm(a)
        return when (op) {
            Op.IS_NULL -> v == null
            Op.IS_NOT_NULL -> v != null
            Op.NEQ -> v == null || !valuesEqual(v, a2)
            else -> v != null && matchesNonNull(v, a2)
        }
    }

    /**
     * The comparison values must agree with the index encoding (see [encodeIndexValue]): for doubles and
     * floats, -0.0 is the same key as 0.0 (equal in Kotlin), and every NaN bit pattern is one canonical
     * value. Without this, an index-served `eq(0.0)` would hand over a -0.0 record and the re-check here
     * would drop it (boxed equals distinguishes them; the index does not).
     */
    private fun norm(x: Any?): Any? =
        when (x) {
            is Double -> {
                if (x == 0.0) {
                    0.0
                } else if (x != x) {
                    Double.NaN
                } else {
                    x
                }
            }

            is Float -> {
                if (x == 0f) {
                    0f
                } else if (x != x) {
                    Float.NaN
                } else {
                    x
                }
            }

            else -> {
                x
            }
        }

    /** Equality by encoding: -0.0 equals 0.0, NaN equals NaN (the index cannot tell the bit patterns apart). */
    private fun valuesEqual(
        v: Any?,
        a: Any?,
    ): Boolean = v == a || (v is Double && a is Double && norm(v) == norm(a)) || (v is Float && a is Float && norm(v) == norm(a))

    /** The operators that are false for a null property; [v] is the property's (non-null, normalized) value. */
    private fun matchesNonNull(
        v: Any,
        a2: Any?,
    ): Boolean =
        when (op) {
            Op.EQ -> valuesEqual(v, a2)
            Op.IN -> (a as Collection<*>).any { x -> valuesEqual(v, norm(x)) }
            Op.GT -> compareWith(v, a2!!) > 0
            Op.GTE -> compareWith(v, a2!!) >= 0
            Op.LT -> compareWith(v, a2!!) < 0
            Op.LTE -> compareWith(v, a2!!) <= 0
            Op.BETWEEN -> compareWith(v, a2!!) >= 0 && compareWith(v, norm(b)!!) <= 0
            Op.STARTS_WITH -> (v as String).startsWith(a as String)
            Op.CONTAINS -> (v as Collection<*>).any { valuesEqual(it, a2) }
            Op.IS_NULL, Op.IS_NOT_NULL, Op.NEQ -> error("unhandled operator $op")
        }

    @Suppress("UNCHECKED_CAST")
    private fun compareWith(
        v: Any,
        other: Any,
    ): Int = (v as Comparable<Any>).compareTo(other)
}

internal class And<T>(
    val left: Condition<T>,
    val right: Condition<T>,
) : Condition<T>() {
    override fun matches(record: T): Boolean = left.matches(record) && right.matches(record)
}

internal class Or<T>(
    val left: Condition<T>,
    val right: Condition<T>,
) : Condition<T>() {
    override fun matches(record: T): Boolean = left.matches(record) || right.matches(record)
}

internal class Not<T>(
    val inner: Condition<T>,
) : Condition<T>() {
    override fun matches(record: T): Boolean = !inner.matches(record)
}

internal class Always<T> : Condition<T>() {
    override fun matches(record: T): Boolean = true
}

// ---------------------------------------------------------------------------------------------------
// comparisons

/** The property equals [value]. Uses an index on the property when there is one. */
public infix fun <T, V : Any> KProperty1<T, V?>.eq(value: V): Condition<T> = Cmp(name, { get(it) }, Op.EQ, value)

/** The property is not equal to [value] (a null property counts as not equal). Never uses an index. */
public infix fun <T, V : Any> KProperty1<T, V?>.neq(value: V): Condition<T> = Cmp(name, { get(it) }, Op.NEQ, value)

/** The property is greater than [value]. Uses an index on the property when there is one. */
public infix fun <T, V : Comparable<V>> KProperty1<T, V?>.gt(value: V): Condition<T> = Cmp(name, { get(it) }, Op.GT, value)

/** The property is greater than or equal to [value]. Uses an index on the property when there is one. */
public infix fun <T, V : Comparable<V>> KProperty1<T, V?>.gte(value: V): Condition<T> = Cmp(name, { get(it) }, Op.GTE, value)

/** The property is less than [value]. Uses an index on the property when there is one. */
public infix fun <T, V : Comparable<V>> KProperty1<T, V?>.lt(value: V): Condition<T> = Cmp(name, { get(it) }, Op.LT, value)

/** The property is less than or equal to [value]. Uses an index on the property when there is one. */
public infix fun <T, V : Comparable<V>> KProperty1<T, V?>.lte(value: V): Condition<T> = Cmp(name, { get(it) }, Op.LTE, value)

/** The property lies within [range], both ends included: `Person::age between 30..40`. Uses an index when there is one. */
public infix fun <T, V : Comparable<V>> KProperty1<T, V?>.between(range: ClosedRange<V>): Condition<T> =
    Cmp(name, { get(it) }, Op.BETWEEN, range.start, range.endInclusive)

/** The property equals one of [values]. Uses an index on the property when there is one. */
public infix fun <T, V : Any> KProperty1<T, V?>.isIn(values: Collection<V>): Condition<T> = Cmp(name, { get(it) }, Op.IN, values)

/** The string property starts with [prefix]. Uses an index on the property when there is one. */
public infix fun <T> KProperty1<T, String?>.startsWith(prefix: String): Condition<T> = Cmp(name, { get(it) }, Op.STARTS_WITH, prefix)

/**
 * The collection property contains [element]: `Person::tags contains "math"`.
 * Uses an index registered with `indexMany(Person::tags)` when there is one.
 */
public infix fun <T, E : Any> KProperty1<T, Collection<E>?>.contains(element: E): Condition<T> =
    Cmp(name, { get(it) }, Op.CONTAINS, element)

/** The property is null. Never uses an index. */
public fun <T> KProperty1<T, *>.isNull(): Condition<T> = Cmp(name, { get(it) }, Op.IS_NULL)

/** The property is not null. Never uses an index. */
public fun <T> KProperty1<T, *>.isNotNull(): Condition<T> = Cmp(name, { get(it) }, Op.IS_NOT_NULL)

// ---------------------------------------------------------------------------------------------------
// combinators

/** Both conditions hold. */
public infix fun <T> Condition<T>.and(other: Condition<T>): Condition<T> = And(this, other)

/** At least one of the conditions holds. */
public infix fun <T> Condition<T>.or(other: Condition<T>): Condition<T> = Or(this, other)

/** The condition does not hold: `!(Person::age lt 18)`. A negated condition never uses an index. */
public operator fun <T> Condition<T>.not(): Condition<T> = Not(this)

/** All of [conditions] hold (always true when there are none). Handy for conditions built dynamically. */
public fun <T> allOf(vararg conditions: Condition<T>): Condition<T> {
    var all: Condition<T>? = null
    for (c in conditions) all = all?.and(c) ?: c
    return all ?: Always()
}

/** At least one of [conditions] holds (never true when there are none). */
public fun <T> anyOf(vararg conditions: Condition<T>): Condition<T> = conditions.reduceOrNull { acc, c -> acc or c } ?: Not(Always())
