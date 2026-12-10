package de.kiwi.api.schema

import de.kiwi.api.domain.UserDescriptor

/**
 * Extracts the values of an [EntityFieldset] from an entity in memory. Fields denied by field access control are
 * included like the query engine returns them: `null` for columns, to-one relations and subtypes, an empty list for
 * to-many relations. So the JSON shapes of extracted details (e.g. audit-log details) and query results are the same.
 */
internal class EntityFieldsetExtractor<E : Any, N>(
    private val fieldset: EntityFieldset<E>,
    private val serializer: FieldsetSerializer<N>,
) {
    private val fieldsetCapacity = fieldset.columns.size +
            fieldset.toOne.size +
            fieldset.subtypes.size +
            fieldset.toMany.size +
            fieldset.toManyMap.size

    fun extract(entity: E, user: UserDescriptor? = null): N {
        val context = EntityFieldAccessControlContext(entity)

        return serializer.serializeObject(fieldsetCapacity) {
            extractColumns(entity, context, user)
            extractSubtypes(entity, context, user)
            extractToOne(entity, context, user)
            extractToMany(entity, context, user)
            extractToManyMap(entity, context, user)
        }
    }

    private fun FieldsetSerializer.ObjectContext.extractColumns(
        entity: E,
        context: FieldAccessControl.Context<E>,
        user: UserDescriptor?,
    ) {
        fieldset.columns.forEach { column ->
            val fieldValue = if (column.checkFieldAccess(context, user)) {
                column.readFromEntity(entity)
            } else null

            set(column.fieldName, fieldValue)
        }
    }

    private fun FieldsetSerializer.ObjectContext.extractSubtypes(
        entity: E,
        context: EntityFieldAccessControlContext<E>,
        user: UserDescriptor?,
    ) {
        @Suppress("UNCHECKED_CAST")
        fieldset.subtypes.forEach { (subtype, subFieldset) ->
            subFieldset as Fieldset<Any>

            val fieldValue = if (subtype.checkFieldAccess(context, user)) {
                val subtypeEntity = subtype.tryCast(entity)
                subtypeEntity?.let { subFieldset.extract(it, user) }
            } else null

            set(subtype.fieldName, fieldValue)
        }
    }

    private fun FieldsetSerializer.ObjectContext.extractToOne(
        entity: E,
        context: FieldAccessControl.Context<E>,
        user: UserDescriptor?,
    ) {
        @Suppress("UNCHECKED_CAST")
        fieldset.toOne.forEach { (toOne, refFieldset) ->
            refFieldset as Fieldset<Any>

            val fieldValue = if (toOne.checkFieldAccess(context, user)) {
                val target = toOne.attribute.get(entity)
                target?.let { refFieldset.extract(it, user) }
            } else null

            set(toOne.fieldName, fieldValue)
        }
    }

    private fun FieldsetSerializer.ObjectContext.extractToMany(
        entity: E,
        context: FieldAccessControl.Context<E>,
        user: UserDescriptor?,
    ) {
        @Suppress("UNCHECKED_CAST")
        fieldset.toMany.forEach { (toMany, refFieldset) ->
            refFieldset as Fieldset<Any>

            val fieldValueList = if (toMany.checkFieldAccess(context, user)) {
                val targets = toMany.attribute.get(entity)
                serializer.serializeList(capacity = targets.size) {
                    targets.forEach { item: Any? ->
                        add(item?.let { refFieldset.extract(it, user) })
                    }
                }
            } else {
                serializer.serializeList(capacity = 0) { }
            }

            set(toMany.fieldName, fieldValueList)
        }
    }

    private fun FieldsetSerializer.ObjectContext.extractToManyMap(
        entity: E,
        context: FieldAccessControl.Context<E>,
        user: UserDescriptor?,
    ) {
        @Suppress("UNCHECKED_CAST")
        fieldset.toManyMap.forEach { (toManyMap, refFieldsets) ->
            val (keyFieldset, valueFieldset) = refFieldsets
            keyFieldset as Fieldset<Any>
            valueFieldset as Fieldset<Any>

            val fieldValuePairs = if (toManyMap.checkFieldAccess(context, user)) {
                val targets = toManyMap.attribute.get(entity)
                serializer.serializeList(capacity = targets.size) {
                    targets.forEach { (keyItem, valueItem) ->
                        val key = keyItem?.let { keyFieldset.extract(it, user) }
                        val value = valueItem?.let { valueFieldset.extract(it, user) }
                        add(serializer.serializePair(key, value))
                    }
                }
            } else {
                serializer.serializeList(capacity = 0) { }
            }

            set(toManyMap.fieldName, fieldValuePairs)
        }
    }

    private fun EntitySchemaField<E>.checkFieldAccess(
        context: FieldAccessControl.Context<E>,
        user: UserDescriptor?,
    ): Boolean {
        // Context to field is allowed if either no access-control check has been provided,
        // or if the provided access-control check allows access for the given context
        val fieldAccessControl = fieldset.schema.fieldAccessControl(this)
        return fieldAccessControl == null || user
            ?.let { fieldAccessControl.checkAccess(context, it) }
                ?: fieldAccessControl.checkAccess(context)
    }
}

internal class EntityFieldAccessControlContext<E : Any>(
    private val entity: E,
) : FieldAccessControl.Context<E> {

    override fun <T> get(column: ColumnField<E, T, *>): T? {
        return column.selector.readValue(entity)
    }

    override fun <R> getOrNull(toOne: ToOneField<E, R>): FieldAccessControl.Context<R & Any>? {
        val relation = toOne.attribute.get(entity)
        return relation?.let { EntityFieldAccessControlContext(it) }
    }

    override fun <C : E> downcast(subtype: SubtypeField<E, C, C>): FieldAccessControl.Context<C> {
        return subtype.tryCast(entity)
            ?.let { EntityFieldAccessControlContext(it) }
            ?: NullContext()
    }
}
