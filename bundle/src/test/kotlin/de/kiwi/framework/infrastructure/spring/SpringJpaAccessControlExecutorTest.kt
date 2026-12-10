package de.kiwi.framework.infrastructure.spring

import de.kiwi.api.application.repository.requireAuthorizedById
import de.kiwi.api.application.service.UserDescriptorProvider
import de.kiwi.api.domain.*
import de.kiwi.api.util.flushAndClear
import de.kiwi.api.util.predicate
import jakarta.persistence.EntityManager
import jakarta.persistence.criteria.JoinType
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.*
import org.hibernate.Hibernate
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.context.annotation.Bean
import org.springframework.dao.IncorrectResultSizeDataAccessException
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.PredicateSpecification
import org.springframework.data.jpa.domain.Specification
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import kotlin.jvm.optionals.getOrNull

/**
 * Tests [SpringJpaAccessControlExecutor] through a Spring Data JPA repository proxy,
 * which also verifies the registration as repository fragment via `spring.factories`.
 */
@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem://access-control-executor-test",
    ]
)
class SpringJpaAccessControlExecutorTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    class TestConfiguration {
        @Bean
        fun testUserDescriptorProvider() = TestUserDescriptorProvider()
    }

    class TestUserDescriptorProvider : UserDescriptorProvider {
        var user: UserDescriptor = UserDescriptor.ANONYMOUS
        override fun currentUser() = user
    }

    @Autowired
    lateinit var repository: ExecutorTestItemRepository

    @Autowired
    lateinit var userProvider: TestUserDescriptorProvider

    @Autowired
    lateinit var folderRepository: ExecutorTestFolderRepository

    @Autowired
    lateinit var documentRepository: ExecutorTestDocumentRepository

    @Autowired
    lateinit var entityManager: EntityManager

    private val owner1 = ExecutorTestUser(1)
    private val owner2 = ExecutorTestUser(2)
    private val stranger = ExecutorTestUser(3)
    private val admin = ExecutorTestUser(4, admin = true)

    lateinit var item1a: ExecutorTestItem
    lateinit var item1b: ExecutorTestItem
    lateinit var item1c: ExecutorTestItem
    lateinit var item1d: ExecutorTestItem
    lateinit var item2a: ExecutorTestItem
    lateinit var item2b: ExecutorTestItem

    private val allItems get() = listOf(item1a, item1b, item1c, item1d, item2a, item2b)

    @BeforeEach
    fun setUp() {
        userProvider.user = UserDescriptor.ANONYMOUS
        item1a = ExecutorTestItem(ownerId = owner1.userId, name = "1a", category = "x")
        item1b = ExecutorTestItem(ownerId = owner1.userId, name = "1b", category = "x")
        item1c = ExecutorTestItem(ownerId = owner1.userId, name = "1c", category = "y")
        item1d = ExecutorTestItem(ownerId = owner1.userId, name = "1d", category = "x")
        item2a = ExecutorTestItem(ownerId = owner2.userId, name = "2a", category = "x")
        item2b = ExecutorTestItem(ownerId = owner2.userId, name = "2b", category = "y")
        repository.saveAllAndFlush(allItems)
    }

    private fun category(category: String) = Specification<ExecutorTestItem> { root, _, builder ->
        builder.equal(root[ExecutorTestItem_.category], category)
    }

    private fun categoryPredicate(category: String) = PredicateSpecification<ExecutorTestItem> { from, builder ->
        builder.equal(from[ExecutorTestItem_.category], category)
    }

    private fun named(name: String) = Specification<ExecutorTestItem> { root, _, builder ->
        builder.equal(root[ExecutorTestItem_.name], name)
    }

    private val byNameDesc = Sort.by(Sort.Direction.DESC, ExecutorTestItem_.NAME)

    @Nested
    inner class FindAllAuthorized {
        @Test
        fun `returns only entities accessible to the user`() {
            assertThat(repository.findAllAuthorized(ownedItemAccess, owner1), containsInAnyOrder(item1a, item1b, item1c, item1d))
            assertThat(repository.findAllAuthorized(ownedItemAccess, owner2), containsInAnyOrder(item2a, item2b))
            assertThat(repository.findAllAuthorized(ownedItemAccess, stranger), empty())
        }

        @Test
        fun `admin bypasses access control unless disallowed`() {
            assertThat(repository.findAllAuthorized(ownedItemAccess, admin), containsInAnyOrder(*allItems.toTypedArray()))
            assertThat(repository.findAllAuthorized(ownedItemAccess, admin, allowAdmin = false), empty())
        }

        @Test
        fun `falls back to the provided current user`() {
            assertThat(repository.findAllAuthorized(ownedItemAccess), empty())

            userProvider.user = owner2
            assertThat(repository.findAllAuthorized(ownedItemAccess), containsInAnyOrder(item2a, item2b))
        }

        @Test
        fun `applies sort`() {
            assertThat(repository.findAllAuthorized(byNameDesc, ownedItemAccess, owner1), contains(item1d, item1c, item1b, item1a))
        }

        @Test
        fun `applies pagination and counts only accessible entities`() {
            val page = repository.findAllAuthorized(PageRequest.of(0, 3, byNameDesc), ownedItemAccess, owner1)
            assertThat(page.content, contains(item1d, item1c, item1b))
            assertThat(page.totalElements, equalTo(4L))
            assertThat(page.totalPages, equalTo(2))
        }

        @Test
        fun `unpaged returns all accessible entities`() {
            val page = repository.findAllAuthorized(Pageable.unpaged(), ownedItemAccess, owner2)
            assertThat(page.content, containsInAnyOrder(item2a, item2b))
            assertThat(page.totalElements, equalTo(2L))
        }
    }

    @Nested
    inner class FindAuthorizedById {
        @Test
        fun `findAuthorizedById returns entity only if accessible`() {
            assertThat(repository.findAuthorizedById(item1a.id!!, ownedItemAccess, owner1).getOrNull(), equalTo(item1a))
            assertThat(repository.findAuthorizedById(item1a.id!!, ownedItemAccess, owner2).getOrNull(), nullValue())
            assertThat(repository.findAuthorizedById(-1, ownedItemAccess, owner1).getOrNull(), nullValue())
        }

        @Test
        fun `findAllAuthorizedById filters inaccessible and unknown ids`() {
            val ids = listOf(item1a.id!!, item1c.id!!, item2a.id!!, -1L)
            assertThat(repository.findAllAuthorizedById(ids, ownedItemAccess, owner1), containsInAnyOrder(item1a, item1c))
            assertThat(repository.findAllAuthorizedById(ids, ownedItemAccess, admin), containsInAnyOrder(item1a, item1c, item2a))
            assertThat(repository.findAllAuthorizedById(emptyList(), ownedItemAccess, owner1), empty())
        }

        @Test
        fun `existsAuthorizedById checks existence and access`() {
            assertThat(repository.existsAuthorizedById(item2b.id!!, ownedItemAccess, owner2), equalTo(true))
            assertThat(repository.existsAuthorizedById(item2b.id!!, ownedItemAccess, owner1), equalTo(false))
            assertThat(repository.existsAuthorizedById(-1, ownedItemAccess, admin), equalTo(false))
        }

        @Test
        fun `requireAuthorizedById throws AccessDenied if not accessible`() {
            assertThat(repository.requireAuthorizedById(item1b.id!!, ownedItemAccess, owner1), equalTo(item1b))
            assertThrows<AccessDenied> { repository.requireAuthorizedById(item1b.id!!, ownedItemAccess, owner2) }
        }
    }

    @Test
    fun `countAuthorized counts only accessible entities`() {
        assertThat(repository.countAuthorized(ownedItemAccess, owner1), equalTo(4L))
        assertThat(repository.countAuthorized(ownedItemAccess, stranger), equalTo(0L))
        assertThat(repository.countAuthorized(ownedItemAccess, admin), equalTo(6L))
        assertThat(repository.countAuthorized(ownedItemAccess, admin, allowAdmin = false), equalTo(0L))
    }

    @Nested
    inner class FindAllAuthorizedBySpecification {
        @Test
        fun `combines specification with access control`() {
            assertThat(repository.findAllAuthorized(category("x"), ownedItemAccess, owner1), containsInAnyOrder(item1a, item1b, item1d))
            assertThat(repository.findAllAuthorized(category("y"), ownedItemAccess, owner2), containsInAnyOrder(item2b))
            assertThat(repository.findAllAuthorized(category("x"), ownedItemAccess, stranger), empty())
        }

        @Test
        fun `accepts predicate specification`() {
            assertThat(repository.findAllAuthorized(categoryPredicate("y"), ownedItemAccess, owner1), containsInAnyOrder(item1c))
        }

        @Test
        fun `admin bypasses access control unless disallowed`() {
            assertThat(repository.findAllAuthorized(category("x"), ownedItemAccess, admin), containsInAnyOrder(item1a, item1b, item1d, item2a))
            assertThat(repository.findAllAuthorized(category("x"), ownedItemAccess, admin, allowAdmin = false), empty())
        }

        @Test
        fun `falls back to the provided current user`() {
            userProvider.user = owner1
            assertThat(repository.findAllAuthorized(category("y"), ownedItemAccess), containsInAnyOrder(item1c))
        }

        @Test
        fun `applies sort`() {
            assertThat(repository.findAllAuthorized(category("x"), byNameDesc, ownedItemAccess, owner1), contains(item1d, item1b, item1a))
        }

        @Test
        fun `applies pagination and counts only matching accessible entities`() {
            val firstPage = repository.findAllAuthorized(category("x"), PageRequest.of(0, 2, byNameDesc), ownedItemAccess, owner1)
            assertThat(firstPage.content, contains(item1d, item1b))
            assertThat(firstPage.totalElements, equalTo(3L))

            val secondPage = repository.findAllAuthorized(category("x"), PageRequest.of(1, 2, byNameDesc), ownedItemAccess, owner1)
            assertThat(secondPage.content, contains(item1a))
            assertThat(secondPage.totalElements, equalTo(3L))
        }

        @Test
        fun `unpaged returns all matching accessible entities`() {
            val page = repository.findAllAuthorized(category("x"), Pageable.unpaged(), ownedItemAccess, owner1)
            assertThat(page.content, containsInAnyOrder(item1a, item1b, item1d))
            assertThat(page.totalElements, equalTo(3L))
        }

        @Test
        fun `uses separate count specification combined with access control`() {
            // The count specification is unrestricted, but the count still has to respect the access control
            val page = repository.findAllAuthorized(
                specification = category("x"),
                countSpecification = Specification.unrestricted(),
                pageable = PageRequest.of(0, 1, byNameDesc),
                accessControl = ownedItemAccess,
                user = owner1,
            )
            assertThat(page.content, contains(item1d))
            assertThat(page.totalElements, equalTo(4L))
        }
    }

    @Nested
    inner class FindOneAuthorizedBySpecification {
        @Test
        fun `returns entity only if matching and accessible`() {
            assertThat(repository.findOneAuthorized(named("1c"), ownedItemAccess, owner1).getOrNull(), equalTo(item1c))
            assertThat(repository.findOneAuthorized(named("1c"), ownedItemAccess, owner2).getOrNull(), nullValue())
            assertThat(repository.findOneAuthorized(named("unknown"), ownedItemAccess, admin).getOrNull(), nullValue())
        }

        @Test
        fun `accepts predicate specification`() {
            assertThat(repository.findOneAuthorized(categoryPredicate("y"), ownedItemAccess, owner2).getOrNull(), equalTo(item2b))
        }

        @Test
        fun `admin bypasses access control unless disallowed`() {
            assertThat(repository.findOneAuthorized(named("2a"), ownedItemAccess, admin).getOrNull(), equalTo(item2a))
            assertThat(repository.findOneAuthorized(named("2a"), ownedItemAccess, admin, allowAdmin = false).getOrNull(), nullValue())
        }

        @Test
        fun `throws if multiple accessible entities match`() {
            // Only one accessible "y" item for owner1, but multiple for an admin
            assertThat(repository.findOneAuthorized(category("y"), ownedItemAccess, owner1).getOrNull(), equalTo(item1c))
            assertThrows<IncorrectResultSizeDataAccessException> {
                repository.findOneAuthorized(category("y"), ownedItemAccess, admin)
            }
        }
    }

    @Nested
    inner class CountAndExistsBySpecification {
        @Test
        fun `countAuthorized counts matching accessible entities`() {
            assertThat(repository.countAuthorized(category("x"), ownedItemAccess, owner1), equalTo(3L))
            assertThat(repository.countAuthorized(categoryPredicate("y"), ownedItemAccess, owner2), equalTo(1L))
            assertThat(repository.countAuthorized(category("x"), ownedItemAccess, admin), equalTo(4L))
            assertThat(repository.countAuthorized(category("x"), ownedItemAccess, admin, allowAdmin = false), equalTo(0L))
        }

        @Test
        fun `existsAuthorized checks matching accessible entities`() {
            assertThat(repository.existsAuthorized(named("1a"), ownedItemAccess, owner1), equalTo(true))
            assertThat(repository.existsAuthorized(named("1a"), ownedItemAccess, owner2), equalTo(false))
            assertThat(repository.existsAuthorized(categoryPredicate("y"), ownedItemAccess, stranger), equalTo(false))
            assertThat(repository.existsAuthorized(categoryPredicate("y"), ownedItemAccess, admin), equalTo(true))
        }
    }

    @Nested
    inner class FindAuthorizedBy {
        @Test
        fun `applies the fluent query to matching accessible entities`() {
            val names = repository.findAuthorizedBy(category("x"), ownedItemAccess, owner1) { query ->
                query.sortBy(byNameDesc).limit(2).all().map { it.name }
            }
            assertThat(names, contains("1d", "1b"))
        }

        @Test
        fun `pages and counts only matching accessible entities`() {
            val page = repository.findAuthorizedBy(categoryPredicate("x"), ownedItemAccess, owner1) { query ->
                query.page(PageRequest.of(0, 2, byNameDesc))
            }
            assertThat(page.content, contains(item1d, item1b))
            assertThat(page.totalElements, equalTo(3L))
        }

        @Test
        fun `counts and checks existence`() {
            assertThat(repository.findAuthorizedBy(category("y"), ownedItemAccess, owner2) { it.count() }, equalTo(1L))
            assertThat(repository.findAuthorizedBy(named("2a"), ownedItemAccess, owner1) { it.exists() }, equalTo(false))
        }
    }

    @Test
    fun `accepts a predicate created by the predicate helper`() {
        val inCategoryY = predicate<ExecutorTestItem> { from -> equal(from[ExecutorTestItem_.category], "y") }
        assertThat(repository.findAllAuthorized(inCategoryY, ownedItemAccess, admin), containsInAnyOrder(item1c, item2b))
    }

    @Test
    @Suppress("DEPRECATION")
    fun `deprecated methods delegate to the renamed methods`() {
        assertThat(repository.findAuthorized(ownedItemAccess, owner2), containsInAnyOrder(item2a, item2b))
        assertThat(repository.findAuthorized(byNameDesc, ownedItemAccess, owner2), contains(item2b, item2a))
        assertThat(repository.findAuthorized(PageRequest.of(0, 1), ownedItemAccess, owner2).totalElements, equalTo(2L))
        assertThat(repository.findAuthorizedByIds(listOf(item1a.id!!, item2a.id!!), ownedItemAccess, owner2), contains(item2a))
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `runs in a read-only transaction without a caller transaction`() {
        try {
            var transactionActive: Boolean? = null
            var transactionReadOnly: Boolean? = null
            val probeAccess = AccessControl<ExecutorTestItem> {
                AccessControlSpecification { _, _, _ ->
                    transactionActive = TransactionSynchronizationManager.isActualTransactionActive()
                    transactionReadOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    null
                }
            }
            repository.countAuthorized(probeAccess, owner1, allowAdmin = false)
            assertThat(transactionActive, equalTo(true))
            assertThat(transactionReadOnly, equalTo(true))
        } finally {
            // Not rolled back by the test transaction
            repository.deleteAllInBatch()
        }
    }

    @Nested
    inner class EntityIdAndChildAccess {
        lateinit var folder1: ExecutorTestFolder
        lateinit var folder2: ExecutorTestFolder
        lateinit var document1a: ExecutorTestDocument
        lateinit var document1b: ExecutorTestDocument
        lateinit var document1c: ExecutorTestDocument
        lateinit var document2a: ExecutorTestDocument

        private val unknownFolderId = EntityId.generate<ExecutorTestFolderId>()
        private val byName = Sort.by(ExecutorTestDocument_.NAME)

        /** Folder access checked using a subquery, which must also work within the derived child-access subquery */
        private val subqueryFolderAccess = AccessControl.where<ExecutorTestFolder> { root, user ->
            val userId = user.userId ?: return@where disjunction()
            val subquery = abstractQuery.subquery(Int::class.javaObjectType)
            val owned = subquery.from(ExecutorTestFolder::class.java)
            subquery.select(literal(1)).where(equal(owned, root), equal(owned[ExecutorTestFolder_.ownerId], userId))
            exists(subquery)
        }

        /** Document access fetching the folder association as a side effect */
        private val fetchingDocumentAccess = folderDocumentAccess.withSideEffect { root ->
            root.fetch(ExecutorTestDocument_.folder)
        }

        @BeforeEach
        fun setUpDocuments() {
            folder1 = ExecutorTestFolder(EntityId.generate(), ownerId = owner1.userId, name = "f1")
            folder2 = ExecutorTestFolder(EntityId.generate(), ownerId = owner2.userId, name = "f2")
            folderRepository.saveAll(listOf(folder1, folder2))
            document1a = ExecutorTestDocument(EntityId.generate(), folder = folder1, name = "1a")
            document1b = ExecutorTestDocument(EntityId.generate(), folder = folder1, name = "1b")
            document1c = ExecutorTestDocument(EntityId.generate(), folder = folder1, name = "1c")
            document2a = ExecutorTestDocument(EntityId.generate(), folder = folder2, name = "2a")
            documentRepository.saveAll(listOf(document1a, document1b, document1c, document2a))
            entityManager.flushAndClear()
        }

        @Test
        fun `doesn't reuse a caller join with an on condition in a cross-correlated join`() {
            entityManager.persist(ExecutorTestAccount(owner1.userId))
            entityManager.persist(ExecutorTestAccount(owner2.userId))
            entityManager.flushAndClear()

            // The caller joins the folder with an `on` condition: documents of other folders join to a null folder
            val joiningFolderF1 = Specification<ExecutorTestDocument> { root, _, builder ->
                val folder = root.join(ExecutorTestDocument_.folder, JoinType.LEFT)
                folder.on(builder.equal(folder[ExecutorTestFolder_.name], "f1"))
                null
            }
            val inFolderF2 = Specification<ExecutorTestDocument> { root, _, builder ->
                val folder = root.join(ExecutorTestDocument_.folder, JoinType.LEFT)
                folder.on(builder.equal(folder[ExecutorTestFolder_.name], "f2"))
                null
            }

            assertThat(
                documentRepository.findAllAuthorized(ownedOrUnfiledDocumentAccess, owner1),
                containsInAnyOrder(document1a, document1b, document1c),
            )
            assertThat(
                documentRepository.findAllAuthorized(joiningFolderF1, ownedOrUnfiledDocumentAccess, owner1),
                containsInAnyOrder(document1a, document1b, document1c),
            )
            assertThat(
                documentRepository.findAllAuthorized(inFolderF2, ownedOrUnfiledDocumentAccess, owner1),
                containsInAnyOrder(document1a, document1b, document1c),
            )
            assertThat(documentRepository.countAuthorized(joiningFolderF1, ownedOrUnfiledDocumentAccess, owner2), equalTo(1L))
        }

        @Test
        fun `reuses a caller join without on condition in a cross-correlated join`() {
            entityManager.persist(ExecutorTestAccount(owner1.userId))
            entityManager.flushAndClear()

            val folderNamedF1 = Specification<ExecutorTestDocument> { root, _, builder ->
                builder.equal(root.join(ExecutorTestDocument_.folder, JoinType.LEFT)[ExecutorTestFolder_.name], "f1")
            }
            assertThat(
                documentRepository.findAllAuthorized(folderNamedF1, ownedOrUnfiledDocumentAccess, owner1),
                containsInAnyOrder(document1a, document1b, document1c),
            )
        }

        @Test
        fun `finds by EntityId`() {
            val ids = listOf(folder1.id, folder2.id, unknownFolderId)
            assertThat(folderRepository.findAllAuthorizedById(ids, ownedFolderAccess, owner1), contains(folder1))
            assertThat(folderRepository.findAllAuthorizedById(ids, ownedFolderAccess, admin), containsInAnyOrder(folder1, folder2))
            assertThat(folderRepository.findAuthorizedById(folder2.id, ownedFolderAccess, owner2).getOrNull(), equalTo(folder2))
            assertThat(folderRepository.findAuthorizedById(folder2.id, ownedFolderAccess, owner1).getOrNull(), nullValue())
            assertThat(folderRepository.existsAuthorizedById(folder1.id, ownedFolderAccess, owner1), equalTo(true))
            assertThat(folderRepository.existsAuthorizedById(unknownFolderId, ownedFolderAccess, admin), equalTo(false))
        }

        @Test
        fun `applies child access within a subquery`() {
            assertThat(documentRepository.findAllAuthorized(folderDocumentAccess, owner1), containsInAnyOrder(document1a, document1b, document1c))
            assertThat(documentRepository.findAllAuthorized(folderDocumentAccess, stranger), empty())
            assertThat(documentRepository.countAuthorized(folderDocumentAccess, owner2), equalTo(1L))
            assertThat(documentRepository.existsAuthorizedById(document2a.id, folderDocumentAccess, owner1), equalTo(false))

            val page = documentRepository.findAllAuthorized(PageRequest.of(0, 2, byName), folderDocumentAccess, owner1)
            assertThat(page.content, contains(document1a, document1b))
            assertThat(page.totalElements, equalTo(3L))
        }

        @Test
        fun `applies a parent rule using a subquery within the child access subquery`() {
            val documentAccess = subqueryFolderAccess.childAccess<ExecutorTestFolder, ExecutorTestDocument> { document ->
                document[ExecutorTestDocument_.folder]
            }
            assertThat(folderRepository.findAllAuthorized(subqueryFolderAccess, owner2), contains(folder2))
            assertThat(documentRepository.findAllAuthorized(documentAccess, owner1), containsInAnyOrder(document1a, document1b, document1c))
        }

        @Test
        fun `applies side effects to entity queries`() {
            val documents = documentRepository.findAllAuthorized(fetchingDocumentAccess, owner1)
            assertThat(documents, containsInAnyOrder(document1a, document1b, document1c))
            assertThat(documents.map { Hibernate.isInitialized(it.folder) }, everyItem(equalTo(true)))

            val document = documentRepository.findAuthorizedById(document2a.id, fetchingDocumentAccess, owner2, true)
            assertThat(document.map { Hibernate.isInitialized(it.folder) }.getOrNull(), equalTo(true))
        }

        @Test
        fun `skips side effects in count and exists queries`() {
            val page = documentRepository.findAllAuthorized(PageRequest.of(0, 2, byName), fetchingDocumentAccess, owner1)
            assertThat(page.content, contains(document1a, document1b))
            assertThat(page.totalElements, equalTo(3L))
            assertThat(page.content.map { Hibernate.isInitialized(it.folder) }, everyItem(equalTo(true)))

            assertThat(documentRepository.countAuthorized(fetchingDocumentAccess, owner1), equalTo(3L))
            assertThat(documentRepository.existsAuthorizedById(document1a.id, fetchingDocumentAccess, owner1), equalTo(true))
        }

        @Test
        fun `exposes whether the query selects entities`() {
            val entityQueries = mutableListOf<Boolean>()
            val probeAccess = folderDocumentAccess.withSideEffect { entityQueries += isEntityQuery }
            val recordingAccess = AccessControl.where<ExecutorTestDocument> { _, _ -> entityQueries += isEntityQuery; null }

            documentRepository.findAllAuthorized(recordingAccess, owner1)
            documentRepository.countAuthorized(recordingAccess, owner1)
            documentRepository.existsAuthorizedById(document1a.id, recordingAccess, owner1)
            assertThat(entityQueries, contains(true, false, false))

            entityQueries.clear()
            documentRepository.findAllAuthorized(PageRequest.of(0, 2), probeAccess, owner1)
            assertThat(entityQueries, contains(true)) // Side effect skipped for the count query
        }

        @Test
        fun `applies repository method metadata of a redeclared method`() {
            // ExecutorTestDocumentRepository.findAuthorizedById is redeclared with an @EntityGraph fetching the folder
            val document = documentRepository.findAuthorizedById(document1b.id, folderDocumentAccess, owner1, true).getOrNull()
            assertThat(document, equalTo(document1b))
            assertThat(Hibernate.isInitialized(document!!.folder), equalTo(true))
        }
    }
}
