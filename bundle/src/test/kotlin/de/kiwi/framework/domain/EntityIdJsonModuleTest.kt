package de.kiwi.framework.domain

import tools.jackson.databind.DatabindException
import tools.jackson.module.kotlin.jacksonMapperBuilder
import tools.jackson.module.kotlin.readValue
import de.kiwi.api.domain.EntityId
import de.kiwi.api.domain.EntityIdJsonModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode

class EntityIdJsonModuleTest {
    private val json = jacksonMapperBuilder()
        .addModule(EntityIdJsonModule())
        .build()

    class FirstId(value: Long) : EntityId(value)
    class SecondId(value: Long) : EntityId(value)
    data class TestObject(val first: FirstId, val second: SecondId)

    @Test
    fun testSerialize() {
        val firstId = EntityId.generate<FirstId>()
        val secondId = EntityId.generate<SecondId>()
        val data = TestObject(first = firstId, second = secondId)
        val actualJson = json.writeValueAsString(data)

        // language=json
        val expectedJson = """{ "first": "$firstId", "second": "$secondId" }"""
        JSONAssert.assertEquals(expectedJson, actualJson, JSONCompareMode.NON_EXTENSIBLE)
    }

    @Test
    fun testDeserialize() {
        val firstId = EntityId.generate<FirstId>()
        val secondId = EntityId.generate<SecondId>()
        val expectedData = TestObject(first = firstId, second = secondId)

        // language=json
        val serialized = """{ "first": "$firstId", "second": ${secondId.value} }"""
        val actualData = json.readValue<TestObject>(serialized)
        assertEquals(expectedData, actualData)
    }

    @Test
    fun testDeserializeInvalid() {
        // language=json
        val invalid = """{ "first": "Not a valid EntityId!", "second": "" }"""

        val exception = assertThrows<DatabindException> { json.readValue<TestObject>(invalid) }
        println(exception.message)

        // An empty ID is invalid, it was decoded as ID 0 before
        val empty = """{ "first": "", "second": "" }"""
        assertThrows<DatabindException> { json.readValue<TestObject>(empty) }
    }
}
