// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.internal.EngineCapabilityQueries
import org.islandoftex.cartouche.engine.internal.EngineControlSequenceQueries
import org.islandoftex.cartouche.engine.internal.EngineEventProcessRunner
import org.islandoftex.cartouche.engine.internal.EngineFileSystem
import org.islandoftex.cartouche.engine.internal.EngineInspectionRunner
import org.islandoftex.cartouche.engine.internal.NoOpEngineEventSink
import org.islandoftex.cartouche.engine.internal.defaultEngineFileSystem
import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.time.Duration

/**
 * Cartouche's first-party backend backed by pdfTeX, LuaTeX, or XeTeX.
 *
 * The backend inventories every required asset before it starts an engine.
 * A missing asset is returned as a [QueryResult.Failure]. A command that
 * cannot be launched raises [ProcessUnavailableException], while other
 * process-boundary failures remain a [ProcessException].
 *
 * @property runner the process boundary used to invoke TeX and Kpathsea.
 * @property configuration the backend's host-side configuration.
 */
public class TeXEngineBackend internal constructor(
    private val runner: ProcessRunner,
    private val configuration: TeXEngineConfiguration,
    private val fileSystem: EngineFileSystem,
    private val eventSink: InspectionEventSink = NoOpEngineEventSink,
    private val probeCache: EngineProbeCache? = null,
) : InspectionBackend {
    /**
     * Creates a TeX-engine backend.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param executables the physical TeX engine executables.
     * @param workingDirectory the directory in which TeX writes its files.
     * @param timeout the maximum duration of each host-side process.
     */
    public constructor(
        runner: ProcessRunner,
        executables: TeXEngineExecutables,
        workingDirectory: String?,
        timeout: Duration?,
    ) : this(
        runner = runner,
        configuration =
            TeXEngineConfiguration(
                executables = executables,
                workingDirectory = workingDirectory,
                timeout = timeout,
            ),
        fileSystem = defaultEngineFileSystem(),
        eventSink = NoOpEngineEventSink,
    )

    /**
     * Creates a TeX-engine backend that reports structured lifecycle events.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param eventSink the sink that receives structured lifecycle events.
     * @param executables the physical TeX engine executables.
     * @param workingDirectory the directory in which TeX writes its files.
     * @param timeout the maximum duration of each host-side process.
     */
    public constructor(
        runner: ProcessRunner,
        eventSink: InspectionEventSink,
        executables: TeXEngineExecutables = TeXEngineExecutables(),
        workingDirectory: String? = null,
        timeout: Duration? = null,
    ) : this(
        runner = runner,
        configuration =
            TeXEngineConfiguration(
                executables = executables,
                workingDirectory = workingDirectory,
                timeout = timeout,
            ),
        fileSystem = defaultEngineFileSystem(),
        eventSink = eventSink,
    )

    /**
     * Creates a TeX-engine backend with the default executables and host settings.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     */
    public constructor(runner: ProcessRunner) : this(
        runner = runner,
        executables = TeXEngineExecutables(),
        workingDirectory = null,
        timeout = null,
    )

    /**
     * Creates a TeX-engine backend with the default host settings.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param executables the physical TeX engine executables.
     */
    public constructor(
        runner: ProcessRunner,
        executables: TeXEngineExecutables,
    ) : this(
        runner = runner,
        executables = executables,
        workingDirectory = null,
        timeout = null,
    )

    /**
     * Creates a TeX-engine backend from one configuration value.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param configuration the backend's host-side configuration.
     */
    public constructor(
        runner: ProcessRunner,
        configuration: TeXEngineConfiguration,
    ) : this(
        runner = runner,
        configuration = configuration,
        fileSystem = defaultEngineFileSystem(),
        eventSink = NoOpEngineEventSink,
    )

    /**
     * Creates a TeX-engine backend from one configuration and event sink.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param eventSink the sink that receives structured lifecycle events.
     * @param configuration the backend's host-side configuration.
     */
    public constructor(
        runner: ProcessRunner,
        eventSink: InspectionEventSink,
        configuration: TeXEngineConfiguration,
    ) : this(
        runner = runner,
        configuration = configuration,
        fileSystem = defaultEngineFileSystem(),
        eventSink = eventSink,
    )

    /**
     * Creates a TeX-engine backend from one configuration and a persistent
     * probe cache.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param configuration the backend's host-side configuration.
     * @param probeCache the optional cache for positive host probe facts.
     */
    public constructor(
        runner: ProcessRunner,
        configuration: TeXEngineConfiguration,
        probeCache: EngineProbeCache,
    ) : this(
        runner = runner,
        configuration = configuration,
        fileSystem = defaultEngineFileSystem(),
        eventSink = NoOpEngineEventSink,
        probeCache = probeCache,
    )

    /**
     * Creates a TeX-engine backend with default host settings and a probe cache.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param probeCache the optional cache for positive host probe facts.
     */
    public constructor(
        runner: ProcessRunner,
        probeCache: EngineProbeCache,
    ) : this(
        runner = runner,
        configuration = TeXEngineConfiguration(),
        fileSystem = defaultEngineFileSystem(),
        eventSink = NoOpEngineEventSink,
        probeCache = probeCache,
    )

    /**
     * Creates a TeX-engine backend that reports events and uses a probe cache.
     *
     * @param runner the process boundary used to invoke TeX and Kpathsea.
     * @param eventSink the sink that receives structured lifecycle events.
     * @param configuration the backend's host-side configuration.
     * @param probeCache the optional cache for positive host probe facts.
     */
    public constructor(
        runner: ProcessRunner,
        eventSink: InspectionEventSink,
        configuration: TeXEngineConfiguration,
        probeCache: EngineProbeCache,
    ) : this(
        runner = runner,
        configuration = configuration,
        fileSystem = defaultEngineFileSystem(),
        eventSink = eventSink,
        probeCache = probeCache,
    )

    private val eventRunner = EngineEventProcessRunner(runner, eventSink)
    private val inspectionRunner =
        EngineInspectionRunner(
            runner = eventRunner,
            configuration = configuration,
            fileSystem = fileSystem,
            eventSink = eventSink,
            probeCache = probeCache,
        )
    private val controlSequenceQueries =
        EngineControlSequenceQueries(
            runner = inspectionRunner,
            fileSystem = fileSystem,
            probeCache = probeCache,
        )
    private val capabilityQueries =
        EngineCapabilityQueries(
            runner = inspectionRunner,
            controlSequences = controlSequenceQueries,
            fileSystem = fileSystem,
            probeCache = probeCache,
        )

    /** The backend's stable name. */
    override val name: String = "tex-engine"

    /**
     * Executes one query by generating, running, and parsing a TeX document.
     *
     * @param session the complete inspection session.
     * @param query the query to execute.
     * @return the typed query answer.
     * @throws InvalidRequestException when the query is incompatible with
     *   the selected target.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        session.validate(query)
        return when (query) {
            is Query.Inspect,
            is Query.Meaning,
            is Query.Value,
            is Query.Origin,
            is Query.Source,
            -> controlSequenceQueries.execute(session, query)

            is Query.EnvironmentEndpoints,
            is Query.PGFKey,
            is Query.DefinitionCatalog,
            is Query.ComponentMetadata,
            -> capabilityQueries.execute(session, query)
        }
    }

    /**
     * Reports the first configured TeX engine version that can be reached.
     *
     * @return the engine version.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun version(): String = inspectionRunner.version()

    /**
     * Reports whether Kpathsea and at least one configured TeX engine are reachable.
     *
     * @return `true` when both kinds of executable can be probed successfully.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun isAvailable(): Boolean = inspectionRunner.isAvailable()

    /**
     * Supplies resolved dependency, format, and source paths already known to
     * this backend for cache invalidation without launching new work.
     *
     * @param session the complete inspection session.
     * @param query the query whose cached answer is being stored.
     * @return resolved host paths to stamp, or an empty list when unavailable.
     */
    override fun resolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> =
        when (query) {
            is Query.Inspect -> {
                inspectionRunner.cachedResolvedStampPaths(
                    session,
                    listOf(
                        QueryKind.MEANING,
                        QueryKind.VALUE,
                        QueryKind.ORIGIN,
                        QueryKind.SOURCE,
                    ),
                )
            }

            is Query.Meaning,
            is Query.Value,
            is Query.Origin,
            is Query.Source,
            -> {
                inspectionRunner.cachedResolvedStampPaths(session, query)
            }

            is Query.EnvironmentEndpoints,
            is Query.PGFKey,
            is Query.DefinitionCatalog,
            is Query.ComponentMetadata,
            -> {
                capabilityQueries.resolvedStampPaths(session, query)
            }
        }.distinct()

    /**
     * Reports this backend's machine-readable capabilities.
     *
     * @return the backend's capabilities.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun capabilities(): BackendCapabilities =
        BackendCapabilities(
            backendName = name,
            backendVersion = version(),
            available = isAvailable(),
            formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX, TeXFormat.CONTEXT),
            engines = TeXEngine.entries.toSet(),
            queries =
                setOf(
                    QueryKind.INSPECT,
                    QueryKind.MEANING,
                    QueryKind.VALUE,
                    QueryKind.ORIGIN,
                    QueryKind.SOURCE,
                    QueryKind.ENVIRONMENT_ENDPOINTS,
                    QueryKind.PGF_KEY,
                    QueryKind.DEFINITION_CATALOG,
                    QueryKind.COMPONENT_METADATA,
                ),
            features =
                setOf(
                    BackendFeature.SESSION_CATALOG,
                    BackendFeature.EXACT_TEX_OPTIONS,
                    BackendFeature.TEMPORARY_DIRECTORY,
                ),
        )
}
