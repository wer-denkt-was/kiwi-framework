package de.kiwi.api.olap

/**
 * Data class representing an analytical report table with header column and body rows.
 * Instances of this class are created by handling an [AnalyticalReportQuery].
 */
data class AnalyticalReport(
    /** Names of the dimensions and metrics of the columns */
    val headers: List<String>,
    /** Rows of dimension and metric values */
    val body: List<List<*>>,
    /** `true` if the report has more rows than the maximum report size, which are left out of the [body] */
    val truncated: Boolean = false,
)

/**
 * Data class representing the available dimension- and metric-fields for an analytical report.
 */
data class AnalyticalReportSchema(
    val dimensions: List<AnalyticalReportField>,
    val metrics: List<AnalyticalReportField>,
) {
    data class AnalyticalReportField(
        val name: String,
        val valueType: String,
    )
}
