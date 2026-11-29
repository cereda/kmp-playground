// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.daflkt

import org.islandoftex.daflkt.DaflQuery
import org.islandoftex.treasuremap.Query
import org.islandoftex.treasuremap.TreasureMapCollection

/**
 * A DaFLKt query bound to a TreasureMap collection: the DaFLKt field names are mapped to
 * [columns] — per-record projections from a record to the field's string value (null: the
 * record has no such field, which DaFLKt's `missing`/`has`/`not_in` operators treat as an
 * absent property).
 *
 * Build one through `TreasureMapCollection.filterByDafl`, which evaluates the query as a
 * predicate on the collection's records:
 *
 * ```
 * books.filterByDafl("title:contains:Dragons and year:>2000") {
 *     field("title") { it.title }
 *     field("year") { it.year?.toString() }
 * }
 * ```
 *
 * The query is parsed once (lazily, cached by [daflktQuery]) and evaluated per record
 * through [DaflQuery.evaluate]'s zero-allocation lookup path. DaFLKt evaluates with its
 * own semantics: numeric comparisons are Double-based, and an unparsable query evaluates
 * to `false` everywhere — an invalid filter selects nothing, it never throws.
 */
public class DaflktFilter<T> internal constructor(
    /** The parsed query. */
    public val daflktQuery: DaflQuery,
    /** The DaFLKt field name -> per-record value projection. */
    public val columns: Map<String, (T) -> String?>,
) {
    /**
     * The predicate form of this filter, suitable for [Query.where]: `true` when the
     * record satisfies the query. Fields the query does not mention are never extracted.
     */
    public fun predicate(): (T) -> Boolean {
        val extractors = columns
        return { record -> daflktQuery.evaluate { field -> extractors[field]?.invoke(record) } }
    }
}

/**
 * Filters [this] collection with a DaFLKt query — the natural-language filtering language
 * (`field:value`, `and`/`or`/`not`, `in:[...]`, `contains:`/`starts_with:`/`matches:`,
 * numeric comparisons). The [columns] builder maps every DaFLKt field name the query uses
 * to a projection of the record: a string value, or null when the record has no such field.
 *
Filtering is a scan-shaped operation: every candidate record is decoded and tested (no
 * index is consulted), and the result is an ordinary [Query] — order, paging and further
 * `where` stages compose as usual. The cost is measured and recorded with the benchmark results
 * ("The DaFLKt adapter, measured"): filtering runs at scan speed — the record decode dominates and the
 * query language's tree walk is not measurable beyond run-to-run variance at the million-
 * document scale; a memoized `matches:` pattern costs the same as a `contains:`.
 *
 * ```
 * val books = library.collection<Book>("books")
 * val hits =
 *     books.filterByDafl("tag:in:[fantasy,classic] and (year:<1990 or pages:missing)") {
 *         field("tag") { it.tags.firstOrNull() }   // null: DaFLKt sees a MISSING field
 *         field("year") { it.year.toString() }
 *         field("pages") { it.pages?.toString() }
 *     }
 * ```
 *
 * Every clause is `field:expression`: `field:value` is exact equality, `field:contains:`,
 * `starts_with:`, `ends_with:`, `matches:` the string family, `field:>18` (`>=`, `<`, `<=`)
 * the numeric family, `field:in:[a,b]`/`not_in:` the list family — joined with `and`, `or`,
 * `not`, and parentheses.
 *
 * @param query The DaFLKt query text; parsed lazily and cached by the returned filter.
 * @param columns Maps DaFLKt field names to per-record projections
 *   ([DaflktColumns.field]).
 * @return A [Query] of the records the query matches.
 */
public fun <T> TreasureMapCollection<T>.filterByDafl(
    query: String,
    columns: DaflktColumns<T>.() -> Unit,
): Query<T> {
    val filter =
        DaflktFilter(
            DaflQuery(query),
            DaflktColumns<T>().apply(columns).build(),
        )
    return where(filter.predicate())
}

/**
 * The column builder of `TreasureMapCollection.filterByDafl`: maps DaFLKt field names to
 * per-record projections.
 *
 * ```
 * filterByDafl("year:>2000") {
 *     field("year") { it.year?.toString() }
 * }
 * ```
 */
public class DaflktColumns<T> internal constructor() {
    private val columns = LinkedHashMap<String, (T) -> String?>()

    /**
     * Maps the daflkt field [name] to a projection of the record: the field's string
     * value, or null when this record has no such field (daflkt then applies its missing
     * property semantics). Redefining a name replaces the previous projection.
     */
    public fun field(
        name: String,
        value: (T) -> String?,
    ) {
        columns[name] = value
    }

    internal fun build(): Map<String, (T) -> String?> = columns
}

/**
 * Filters [this] collection with a DaFLKt query, INDEX-SERVED: the query's tree is
 * translated into a typed `Condition` (which TreasureMap serves from the indexes the
 * columns' properties have registered), the found candidates are then re-checked with the
 * full DaFLKt predicate — so the semantics are exactly daflkt's, at index-served cost.
 * Use this over [filterByDafl] when the query is selective (few matches in a large
 * collection) and the fields carry indexes.
 *
 * ```
 * books.findByDafl("year:>=2000 and tag:in:[fantasy]") {
 *     column(Book::year) { it.toInt() }
 *     column("tag", Book::tag) { it.toString() }
 * }
 * ```
 *
 * The columns' types must be [Comparable] (the translation compares typed values); every
 * operator must be translatable — `contains:`, `ends_with:`, `matches:` and the unknown
 * operators have no index-served counterpart and throw [DaflktTranslationException]; use
 * `filterByDafl` for those. A query value that fails the column's `parse` also throws at
 * translation time (the query is malformed for the column's type). The string form of the
 * record's values (what the re-check's daflkt evaluation sees) is the getter's value
 * stringified.
 *
 * @param query The DaFLKt query text.
 * @param columns The typed columns ([DaflktTypedColumns.column]).
 * @return A [Query] of the records the query matches (index-served, re-checked).
 */
public fun <T> TreasureMapCollection<T>.findByDafl(
    query: String,
    columns: DaflktTypedColumns<T>.() -> Unit,
): Query<T> {
    val daflktQuery = DaflQuery(query)
    val typed = DaflktTypedColumns<T>().apply(columns).build()
    val condition = translate(daflktQuery.parsedTree(), typed)
    // the re-check runs the REAL daflkt semantics on the index-served candidates: the
    // translated condition is a superset, the predicate makes it exact
    val projections = typed.mapValues { (_, column) -> column::stringOf }
    return find(condition).where(DaflktFilter(daflktQuery, projections).predicate())
}
