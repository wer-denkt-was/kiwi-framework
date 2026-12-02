package de.kiwi.framework.web

import de.kiwi.api.domain.Auditable
import de.kiwi.api.domain.DomainException
import de.kiwi.api.schema.*
import org.springframework.data.domain.Sort

private const val SORT_PROPERTY_SEPARATOR = '.'

/**
 * A client requested a query operation (filter or sort) on a field restricted by field access control, which the
 * schema doesn't allow
 * @see EntitySchema.restrictedFieldQueryOperations
 */
data class FieldQueryRestricted(val fieldName: String, val operation: FieldQueryOperation) : DomainException(
    status = Status.BadRequest,
    code = "field-query-restricted",
    args = mapOf("fieldName" to fieldName, "operation" to operation.name),
) {
    override val severity = Auditable.Severity.Disabled
}

/**
 * Column of a schema or its subtypes that may be filtered implicitly, and whether a client may filter it
 * (i.e. the column, and the subtype it belongs to, are not restricted by field access control without opt-in)
 */
internal data class FilterableColumn(
    val column: ColumnField<*, *, *>,
    val filterAllowed: Boolean,
)

/** All columns of the schema including its subtypes, with the client's permission to filter them */
internal fun EntitySchema<*>.filterableColumns(subtypeAllowed: Boolean = true): List<FilterableColumn> {
    @Suppress("UNCHECKED_CAST") val schema = this as EntitySchema<Any>
    return buildList {
        schema.columns.forEach { column ->
            val filterAllowed = subtypeAllowed && schema.isFieldQueryAllowed(column, FieldQueryOperation.Filter)
            add(FilterableColumn(column, filterAllowed))
        }
        schema.subtypeReferences.forEach { subtype ->
            val subtypeSchema = subtype.subtypeSchema
            if (subtypeSchema is EntitySchema<*>) {
                val allowed = subtypeAllowed && schema.isFieldQueryAllowed(subtype, FieldQueryOperation.Filter)
                addAll(subtypeSchema.filterableColumns(allowed))
            }
        }
    }
}

/**
 * Assert that a client may sort by all properties of the [sort]: No field along a property path (column, to-one
 * relation, subtype) may be restricted by field access control without opt-in.
 * Unknown properties are left to the query's sort builder, which rejects them.
 * @throws FieldQueryRestricted If a property path contains a restricted field
 */
internal fun EntitySchema<*>.assertSortAllowed(sort: Sort) {
    sort.forEach { order ->
        val properties = order.property
            .split(SORT_PROPERTY_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        assertSortPathAllowed(properties)
    }
}

private fun EntitySchema<*>.assertSortPathAllowed(properties: List<String>) {
    val property = properties.firstOrNull() ?: return

    @Suppress("UNCHECKED_CAST")
    val schema = this as EntitySchema<Any>
    val field: EntitySchemaField<Any> = schema.columns.find { it.fieldName.equals(property, ignoreCase = true) }
        ?: schema.subtypeReferences.find { it.fieldName.equals(property, ignoreCase = true) }
        ?: schema.toOneReferences.find { it.fieldName.equals(property, ignoreCase = true) }
        ?: return // Unknown property, rejected by the sort builder

    if (!schema.isFieldQueryAllowed(field, FieldQueryOperation.Sort)) {
        throw FieldQueryRestricted(field.fieldName, FieldQueryOperation.Sort)
    }

    // Continue along to-one relations and subtypes
    val nextSchema = when (field) {
        is SubtypeField<Any, *, *> -> field.subtypeSchema
        is ToOneField<Any, *> -> field.toOne
        else -> null
    }
    if (nextSchema is EntitySchema<*>) {
        val remaining = properties.drop(1)
        nextSchema.assertSortPathAllowed(remaining)
    }
}
