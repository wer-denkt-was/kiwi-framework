package de.kiwi.api.schema

/**
 * Query operations a client applies to a field of an [EntitySchema] via the generic entity endpoints:
 * Implicit column filters (`?field:operator=value`), and sorting (`?_sort=field`).
 *
 * Both operations reveal information about the field's value, even if the value itself is hidden from the client:
 * Repeated filters (e.g. an iterative binary search with `gt`/`lt`) disclose the value, sorting discloses the order
 * of values. Thus, clients may only filter or sort by a field restricted by [EntitySchema.fieldAccessControl],
 * if the schema explicitly allows it in [EntitySchema.restrictedFieldQueryOperations].
 */
enum class FieldQueryOperation {
    /** Implicit column filter on a column */
    Filter,

    /** Sorting by a column, or by a path through a to-one relation or subtype */
    Sort,
}
