// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import okio.Buffer
import okio.ByteString
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation

@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")
internal fun encodeResult(result: QueryResult): ByteString {
    val buffer = Buffer()
    when (result) {
        is QueryResult.Meaning -> {
            buffer.writeText("meaning")
            buffer.writeText(result.text)
        }

        is QueryResult.Value -> {
            buffer.writeText("value")
            buffer.writeText(result.text)
        }

        is QueryResult.Origin -> {
            buffer.writeText("origin")
            buffer.writeOrigin(result.origin)
        }

        is QueryResult.Source -> {
            buffer.writeText("source")
            buffer.writeExcerpt(result.excerpt)
        }

        is QueryResult.Inspect -> {
            buffer.writeText("inspect")
            buffer.writeStringFact(result.meaning)
            buffer.writeStringFact(result.value)
            buffer.writeOriginFact(result.origin)
            buffer.writeExcerptFact(result.source)
        }

        is QueryResult.EnvironmentEndpoints -> {
            buffer.writeText("environment-endpoints")
            buffer.writeEndpoint(result.begin)
            buffer.writeEndpoint(result.end)
        }

        is QueryResult.PGFKey -> {
            buffer.writeText("pgf-key")
            buffer.writeText(result.handler.name)
            buffer.writeStringFact(result.meaning)
            buffer.writeOriginFact(result.origin)
            buffer.writeExcerptFact(result.source)
        }

        is QueryResult.DefinitionCatalog -> {
            buffer.writeText("definition-catalog")
            buffer.writeInt(result.files.size)
            result.files.forEach { file ->
                buffer.writeOrigin(file.origin)
                buffer.writeInt(file.definitions.size)
                file.definitions.forEach { definition ->
                    buffer.writeText(definition.controlSequence.name)
                    buffer.writeNullableText(definition.meaning)
                    val source = definition.source
                    if (source == null) {
                        buffer.writeInt(0)
                    } else {
                        buffer.writeInt(1)
                        buffer.writeExcerpt(source)
                    }
                }
            }
        }

        is QueryResult.ComponentMetadata -> {
            buffer.writeText("component-metadata")
            buffer.writeNullableText(result.version)
            buffer.writeNullableText(result.date)
            buffer.writeNullableText(result.description)
            val file = result.file
            if (file == null) {
                buffer.writeInt(0)
            } else {
                buffer.writeInt(1)
                buffer.writeOrigin(file)
            }
        }

        is QueryResult.Failure -> {
            buffer.writeText("failure")
            buffer.writeDiagnostic(result.diagnostic)
        }
    }
    return buffer.readByteString()
}

@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")
internal fun decodeResult(
    query: Query<*>,
    bytes: ByteString,
): QueryResult? =
    try {
        val buffer = Buffer().write(bytes)
        val result =
            when (val kind = buffer.readText()) {
                "meaning" -> {
                    QueryResult.Meaning(query as Query.Meaning, buffer.readText())
                }

                "value" -> {
                    QueryResult.Value(query as Query.Value, buffer.readText())
                }

                "origin" -> {
                    QueryResult.Origin(query as Query.Origin, buffer.readOrigin())
                }

                "source" -> {
                    QueryResult.Source(query as Query.Source, buffer.readExcerpt())
                }

                "inspect" -> {
                    val inspect = query as Query.Inspect
                    val meaning = buffer.readStringFact()
                    val value = buffer.readStringFact()
                    val origin = buffer.readOriginFact()
                    val source = buffer.readExcerptFact()
                    QueryResult.Inspect(inspect, meaning, value, origin, source)
                }

                "environment-endpoints" -> {
                    val endpoints = query as Query.EnvironmentEndpoints
                    val begin = buffer.readEndpoint()
                    val end = buffer.readEndpoint()
                    QueryResult.EnvironmentEndpoints(endpoints, begin, end)
                }

                "pgf-key" -> {
                    val pgf = query as Query.PGFKey
                    val handler = ControlSequence(buffer.readText())
                    val meaning = buffer.readStringFact()
                    val origin = buffer.readOriginFact()
                    val source = buffer.readExcerptFact()
                    QueryResult.PGFKey(pgf, handler, meaning, origin, source)
                }

                "definition-catalog" -> {
                    val catalog = query as Query.DefinitionCatalog
                    val fileCount = buffer.readNonNegativeCount()
                    val files =
                        List(fileCount) {
                            val origin = buffer.readOrigin()
                            val definitionCount = buffer.readNonNegativeCount()
                            val definitions =
                                List(definitionCount) {
                                    val name = ControlSequence(buffer.readText())
                                    val meaning = buffer.readNullableText()
                                    val hasSource = buffer.readInt() == 1
                                    QueryResult.DefinitionEntry(
                                        controlSequence = name,
                                        meaning = meaning,
                                        source = if (hasSource) buffer.readExcerpt() else null,
                                    )
                                }
                            QueryResult.DefinitionFile(origin, definitions)
                        }
                    QueryResult.DefinitionCatalog(catalog, files)
                }

                "component-metadata" -> {
                    val metadata = query as Query.ComponentMetadata
                    val version = buffer.readNullableText()
                    val date = buffer.readNullableText()
                    val description = buffer.readNullableText()
                    val hasFile = buffer.readInt() == 1
                    QueryResult.ComponentMetadata(
                        query = metadata,
                        version = version,
                        date = date,
                        description = description,
                        file = if (hasFile) buffer.readOrigin() else null,
                    )
                }

                "failure" -> {
                    QueryResult.Failure(query, buffer.readDiagnostic())
                }

                else -> {
                    error("Unknown cached result kind: $kind")
                }
            }
        check(buffer.exhausted()) { "Cached result has trailing bytes." }
        result
    } catch (_: Exception) {
        null
    }

private fun Buffer.writeStringFact(fact: FactResult<String>) {
    when (fact) {
        is FactResult.Success -> {
            writeInt(0)
            writeText(fact.value)
        }

        is FactResult.Unsupported -> {
            writeInt(1)
            writeText(fact.message)
        }

        is FactResult.NotApplicable -> {
            writeInt(FACT_NOT_APPLICABLE)
            writeText(fact.message)
        }

        is FactResult.Failure -> {
            writeInt(2)
            writeDiagnostic(fact.diagnostic)
        }
    }
}

private fun Buffer.readStringFact(): FactResult<String> =
    when (readInt()) {
        0 -> FactResult.Success(readText())
        1 -> FactResult.Unsupported(readText())
        2 -> FactResult.Failure(readDiagnostic())
        FACT_NOT_APPLICABLE -> FactResult.NotApplicable(readText())
        else -> error("Unknown string fact kind.")
    }

private fun Buffer.writeOriginFact(fact: FactResult<DefinitionOrigin>) {
    when (fact) {
        is FactResult.Success -> {
            writeInt(0)
            writeOrigin(fact.value)
        }

        is FactResult.Unsupported -> {
            writeInt(1)
            writeText(fact.message)
        }

        is FactResult.NotApplicable -> {
            writeInt(FACT_NOT_APPLICABLE)
            writeText(fact.message)
        }

        is FactResult.Failure -> {
            writeInt(2)
            writeDiagnostic(fact.diagnostic)
        }
    }
}

private fun Buffer.readOriginFact(): FactResult<DefinitionOrigin> =
    when (readInt()) {
        0 -> FactResult.Success(readOrigin())
        1 -> FactResult.Unsupported(readText())
        2 -> FactResult.Failure(readDiagnostic())
        FACT_NOT_APPLICABLE -> FactResult.NotApplicable(readText())
        else -> error("Unknown origin fact kind.")
    }

private fun Buffer.writeExcerptFact(fact: FactResult<SourceExcerpt>) {
    when (fact) {
        is FactResult.Success -> {
            writeInt(0)
            writeExcerpt(fact.value)
        }

        is FactResult.Unsupported -> {
            writeInt(1)
            writeText(fact.message)
        }

        is FactResult.NotApplicable -> {
            writeInt(FACT_NOT_APPLICABLE)
            writeText(fact.message)
        }

        is FactResult.Failure -> {
            writeInt(2)
            writeDiagnostic(fact.diagnostic)
        }
    }
}

private fun Buffer.readExcerptFact(): FactResult<SourceExcerpt> =
    when (readInt()) {
        0 -> FactResult.Success(readExcerpt())
        1 -> FactResult.Unsupported(readText())
        2 -> FactResult.Failure(readDiagnostic())
        FACT_NOT_APPLICABLE -> FactResult.NotApplicable(readText())
        else -> error("Unknown excerpt fact kind.")
    }

private fun Buffer.writeOrigin(origin: DefinitionOrigin) {
    writeText(origin.fileName)
    writeText(origin.path)
}

private fun Buffer.readOrigin(): DefinitionOrigin {
    val fileName = readText()
    val path = readText()
    return DefinitionOrigin(fileName, path)
}

private fun Buffer.writeExcerpt(excerpt: SourceExcerpt) {
    writeText(excerpt.text)
    val location = excerpt.location
    if (location == null) {
        writeInt(0)
    } else {
        writeInt(1)
        writeText(location.file)
        writeInt(location.line)
    }
}

private fun Buffer.readExcerpt(): SourceExcerpt {
    val text = readText()
    val hasLocation = readInt() == 1
    return SourceExcerpt(
        text = text,
        location = if (hasLocation) SourceLocation(readText(), readInt()) else null,
    )
}

private fun Buffer.writeEndpoint(endpoint: QueryResult.EnvironmentEndpoint) {
    writeText(endpoint.controlSequence.name)
    writeStringFact(endpoint.meaning)
    writeOriginFact(endpoint.origin)
    writeExcerptFact(endpoint.source)
}

private fun Buffer.readEndpoint(): QueryResult.EnvironmentEndpoint {
    val controlSequence = ControlSequence(readText())
    val meaning = readStringFact()
    val origin = readOriginFact()
    val source = readExcerptFact()
    return QueryResult.EnvironmentEndpoint(controlSequence, meaning, origin, source)
}

private fun Buffer.writeDiagnostic(diagnostic: InspectionDiagnostic) {
    writeText(diagnostic.kind.name)
    writeText(diagnostic.message)
    val exitCode = diagnostic.exitCode
    if (exitCode == null) {
        writeInt(0)
    } else {
        writeInt(1)
        writeInt(exitCode)
    }
}

private fun Buffer.readDiagnostic(): InspectionDiagnostic {
    val kind = InspectionFailureKind.valueOf(readText())
    val message = readText()
    val hasExit = readInt() == 1
    return InspectionDiagnostic(kind, message, if (hasExit) readInt() else null)
}

private fun Buffer.readNonNegativeCount(): Int {
    val count = readInt()
    require(count >= 0) { "Negative count in cached result." }
    return count
}

internal fun Buffer.readText(): String {
    val length = readInt()
    require(length >= 0 && length <= MAX_TEXT_BYTES) { "Invalid cached text length." }
    return readByteArray(length.toLong()).decodeToString()
}

internal fun Buffer.readNullableText(): String? {
    val length = readInt()
    if (length == -1) return null
    require(length >= 0 && length <= MAX_TEXT_BYTES) { "Invalid cached nullable text length." }
    return readByteArray(length.toLong()).decodeToString()
}

internal const val MAX_TEXT_BYTES: Int = 64 * 1024 * 1024

private const val FACT_NOT_APPLICABLE: Int = 3
