package de.kiwi.framework.web

import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.jacksonObjectMapper
import de.kiwi.api.schema.*
import de.kiwi.api.application.service.QuerySchemaProvider
import de.kiwi.framework.SpringBootApplicationWithoutKiwi
import de.kiwi.framework.infrastructure.generic.Publisher
import de.kiwi.framework.infrastructure.generic.PublisherSchema
import de.kiwi.framework.infrastructure.generic.AuthorSchema
import de.kiwi.framework.infrastructure.generic.PublicationFieldsets
import de.kiwi.framework.infrastructure.generic.PublicationSchema
import de.kiwi.framework.infrastructure.generic.PublisherFieldsets
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.*
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.boot.jdbc.EmbeddedDatabaseConnection
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan

@DataJpaTest(properties = ["spring.jpa.hibernate.ddl-auto=none"])
@AutoConfigureTestDatabase(connection = EmbeddedDatabaseConnection.H2)
class DynamicFieldsetParserTest {

    @SpringBootApplicationWithoutKiwi
    @ComponentScan("de.kiwi.framework.infrastructure.generic")
    @EntityScan("de.kiwi.api", "de.kiwi.framework.infrastructure.generic")
    class TestApplicationConfig {
        @Bean
        @ConditionalOnMissingBean(ObjectMapper::class)
        fun objectMapper() = jacksonObjectMapper()
    }

    private lateinit var parser: DynamicFieldsetParser

    @BeforeEach
    fun setUp() {
        parser = DynamicFieldsetParser(TestSchemaProvider())
    }

    @Test
    fun parseFieldset() {
        val result = parser.parseFieldset(PublicationFieldsets, "id,title,publisher:short,authors:(fullName)")
        println(result)

        val entityFieldset = assertInstanceOf(EntityFieldset::class.java, result)
        assertThat(
            entityFieldset.columns,
            containsInAnyOrder(
                hasProperty("fieldName", equalTo("id")),
                hasProperty("fieldName", equalTo("title")),
            )
        )
        assertThat(
            entityFieldset.toOne,
            allOf(
                aMapWithSize(1),
                hasEntry(
                    hasProperty("fieldName", equalTo("publisher")),
                    sameInstance(PublisherFieldsets.short)
                )
            )
        )
        assertThat(
            entityFieldset.toMany,
            allOf(
                aMapWithSize(1),
                hasEntry(
                    hasProperty("fieldName", equalTo("authors")),
                    allOf(
                        hasProperty(
                            "columns",
                            containsInAnyOrder<ColumnField<*, *, *>>(
                                hasProperty("fieldName", equalTo("fullName"))
                            )
                        )
                    )
                )
            )
        )
    }

    @Test
    fun parseSingleColumnFieldset() {
        val result = parser.parseFieldset(PublicationFieldsets, "!title")
        println(result)

        val singleColumnFieldset = assertInstanceOf(SingleColumnFieldset::class.java, result)
        assertThat(
            singleColumnFieldset.singleColumn,
            sameInstance(PublicationSchema.title),
        )
    }

    @Test
    fun parseFieldsetWithSingleColumnRef() {
        val result = parser.parseFieldset(PublicationFieldsets, "id,title,authors:!fullName")
        println(result)

        val entityFieldset = assertInstanceOf(EntityFieldset::class.java, result)
        assertThat(
            entityFieldset.columns,
            contains(
                sameInstance(PublicationSchema.id),
                sameInstance(PublicationSchema.title),
            )
        )
        assertThat(
            entityFieldset.toMany,
            allOf(
                aMapWithSize<ToManyField<*, *, *, *>, Fieldset<*>>(1),
                hasEntry(
                    sameInstance(PublicationSchema.authors),
                    allOf(
                        instanceOf(SingleColumnFieldset::class.java),
                        hasProperty("singleColumn", sameInstance(AuthorSchema.fullName))
                    )
                )
            )
        )
    }

    @Test
    fun parseFieldsetInvalidChar() {
        val ex = assertThrows(DynamicFieldsetParser.FieldsetParseException::class.java) {
            parser.parseFieldset(PublicationFieldsets, "hêllö,wörld")
        }
        println(ex.message)
        assertThat(ex.message, containsStringIgnoringCase("ê"))
    }

    @Test
    fun parseFieldsetInvalidSyntax() {
        val ex = assertThrows(DynamicFieldsetParser.FieldsetParseException::class.java) {
            parser.parseFieldset(PublicationFieldsets, "foo and bar, please")
        }
        println(ex.message)
        assertThat(ex.message, containsStringIgnoringCase("and"))
    }

    /** Publisher only declares its `id` and `name` in fieldsets */
    private val restrictedPublisherProvider = object : QuerySchemaProvider by TestSchemaProvider() {
        @Suppress("UNCHECKED_CAST")
        override fun <E : Any> findAvailableFieldsets(entityType: Class<E>): FieldsetsAvailable<E>? = when (entityType) {
            Publisher::class.java -> object : FieldsetsAvailable<Publisher>(PublisherSchema) {
                override val default = PublisherSchema.buildFieldset("default") {
                    include(PublisherSchema.id, PublisherSchema.name)
                }
            } as FieldsetsAvailable<E>

            else -> TestSchemaProvider().findAvailableFieldsets(entityType)
        }
    }

    @Test
    fun declaredOnlyAllowsDeclaredFields() {
        val declaredOnly = DynamicFieldsetParser(restrictedPublisherProvider, DynamicFieldsetsMode.DeclaredOnly)
        val result = declaredOnly.parseFieldset(PublicationFieldsets, "id,title,publisher:(id,name)")
        val entityFieldset = assertInstanceOf(EntityFieldset::class.java, result)
        assertThat(entityFieldset.toOne, aMapWithSize(1))
    }

    @Test
    fun declaredOnlyRejectsUndeclaredFields() {
        val declaredOnly = DynamicFieldsetParser(restrictedPublisherProvider, DynamicFieldsetsMode.DeclaredOnly)

        // Nested in a relation's dynamic fieldset, as single-column reference, and at the root
        listOf(
            PublicationFieldsets to "id,publisher:(id,contact)",
            PublicationFieldsets to "id,publisher:!contact",
        ).forEach { (fieldsets, fields) ->
            val ex = assertThrows(DynamicFieldsetParser.DynamicFieldNotDeclared::class.java) {
                declaredOnly.parseFieldset(fieldsets, fields)
            }
            assertThat(ex.args, hasEntry("fieldName", "contact"))
            assertThat(ex.args, hasEntry("entityType", "Publisher"))
        }

        val restrictedPublisherFieldsets = restrictedPublisherProvider.findAvailableFieldsets(Publisher::class.java)!!
        val ex = assertThrows(DynamicFieldsetParser.DynamicFieldNotDeclared::class.java) {
            declaredOnly.parseFieldset(restrictedPublisherFieldsets, "id,publications:(id)")
        }
        assertThat(ex.args, hasEntry("fieldName", "publications"))
    }

    @Test
    fun enabledAllowsAllSchemaFields() {
        val enabled = DynamicFieldsetParser(restrictedPublisherProvider, DynamicFieldsetsMode.Enabled)
        val result = enabled.parseFieldset(PublicationFieldsets, "id,publisher:(id,contact)")
        assertInstanceOf(EntityFieldset::class.java, result)
    }

    @Test
    fun disabledRejectsDynamicFieldsets() {
        val disabled = DynamicFieldsetParser(TestSchemaProvider(), DynamicFieldsetsMode.Disabled)
        assertThrows(DynamicFieldsetParser.DynamicFieldsetsDisabled::class.java) {
            disabled.parseFieldset(PublicationFieldsets, "id")
        }
    }
}
