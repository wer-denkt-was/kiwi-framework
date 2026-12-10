package de.kiwi.framework.web

import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.exc.MismatchedInputException
import tools.jackson.module.kotlin.readValue
import de.kiwi.api.application.query.QueryBus
import de.kiwi.api.application.service.UserDescriptorProvider
import de.kiwi.api.domain.Auditable
import de.kiwi.api.domain.DomainException
import de.kiwi.api.domain.EntityMismatchedInput
import de.kiwi.api.olap.AnalyticalReportQuery
import de.kiwi.api.olap.Slice
import de.kiwi.api.util.splitMultiValueParameters
import de.kiwi.framework.application.olap.AnalyticalReportProvider
import org.springframework.util.LinkedMultiValueMap
import org.springframework.util.MultiValueMap
import org.springframework.web.servlet.function.ServerRequest
import org.springframework.web.servlet.function.ServerResponse

class AnalyticalReportMethodHandler(
    private val queryBus: QueryBus,
    private val objectMapper: ObjectMapper,
    private val paginationResolver: PaginationResolver,
    private val userDescriptorProvider: UserDescriptorProvider,
    private val analyticalReportProvider: AnalyticalReportProvider,
) {
    fun handleReport(request: ServerRequest, entityClass: Class<*>): ServerResponse {
        val userDescriptor = userDescriptorProvider.currentUser()

        val requestParams = request.params()
        val dimensions = requestParams.getOrDefault("_dimensions", emptyList()).toSet()
        val metrics = requestParams.getOrDefault("_metrics", emptyList()).toSet()
        val slices = LinkedMultiValueMap(requestParams)

        val sort = paginationResolver.resolvePagination(request).sort

        // Create query, set dimensions, metrics and slices
        val reportQuery = analyticalReportProvider.reportQuery(entityClass)
        reportQuery.dimensions.addAll(parseFieldNames(dimensions))
        reportQuery.metrics.addAll(parseFieldNames(metrics))
        reportQuery.slices.putAll(parseSlices(reportQuery, slices))
        reportQuery.sort = sort

        // Resolve query
        val report = queryBus.resolve(reportQuery, userDescriptor)
        return ServerResponse.ok().body(report)
    }

    fun handleReportSchema(request: ServerRequest, entityClass: Class<*>): ServerResponse {
        val schema = analyticalReportProvider.reportSchema(entityClass)
        return ServerResponse.ok().body(schema)
    }

    // --- Internal functions ---

    private fun parseFieldNames(fields: Set<String>?): Set<String> {
        return fields
            ?.splitMultiValueParameters()
            ?.toSet()
            ?: emptySet()
    }

    private fun parseSlices(
        query: AnalyticalReportQuery<*>,
        sliceParams: MultiValueMap<String, String>,
    ): Map<String, Slice> {
        try {
            return sliceParams.entries
                .filter { (name, _) -> query.fields.dimensionAvailable(name) }
                .associate { (name, sliceValues) ->
                    name to (sliceValues.singleOrNull()
                        ?.let { singleSliceValue -> parseSlice(name, singleSliceValue) }
                        ?: Slice(and = sliceValues.map { parseSlice(name, it) }))
                }
        } catch (ex: MismatchedInputException) {
            val mismatchedFields = ex.path.map { it.description }
            throw EntityMismatchedInput(ex.targetType, mismatchedFields)
        }
    }

    /** Parse a slice parameter, which must be a JSON `Slice` object */
    private fun parseSlice(dimension: String, sliceValue: String): Slice {
        try {
            return objectMapper.readValue<Slice>(sliceValue)
        } catch (ex: MismatchedInputException) {
            throw ex
        } catch (_: JacksonException) {
            // Malformed JSON, e.g. a plain value: The parser's message isn't disclosed to the client
            throw InvalidReportSlice(dimension)
        }
    }

    /** The slice parameter of a report dimension is not valid JSON */
    data class InvalidReportSlice(val dimension: String) : DomainException(
        status = Status.BadRequest,
        code = "invalid-report-slice",
        args = mapOf("dimension" to dimension),
    ) {
        override val severity = Auditable.Severity.Disabled
    }
}
