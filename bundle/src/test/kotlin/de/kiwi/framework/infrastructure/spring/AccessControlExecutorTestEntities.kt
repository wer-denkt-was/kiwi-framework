package de.kiwi.framework.infrastructure.spring

import de.kiwi.api.application.repository.JpaAccessControlExecutor
import de.kiwi.api.domain.AccessControl
import de.kiwi.api.domain.AccessControlBuilder
import de.kiwi.api.domain.BaseEntity
import de.kiwi.api.domain.EntityId
import de.kiwi.api.domain.Roles
import de.kiwi.api.domain.UserDescriptor
import de.kiwi.api.domain.childAccess
import jakarta.persistence.*
import jakarta.persistence.criteria.JoinType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import java.util.*

@Entity
class ExecutorTestItem(
    @Id
    @Column(nullable = false)
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(nullable = false)
    val ownerId: Long,

    @Column(nullable = false)
    val name: String,

    @Column(nullable = false)
    val category: String,
) {
    override fun toString() = "item:$id($name, owner:$ownerId, category:$category)"
    override fun equals(other: Any?) = (this === other) || (other is ExecutorTestItem && id == other.id)
    override fun hashCode() = id.hashCode()
}

interface ExecutorTestItemRepository :
    JpaRepository<ExecutorTestItem, Long>,
    JpaAccessControlExecutor<ExecutorTestItem, Long>

/** Grants access to all items owned by the user */
val ownedItemAccess = AccessControl.where<ExecutorTestItem> { root, user ->
    val userId = user.userId ?: return@where disjunction()
    equal(root[ExecutorTestItem_.ownerId], userId)
}

data class ExecutorTestUser(
    override val userId: Long,
    val admin: Boolean = false,
) : UserDescriptor {
    override val identity = userId
    override val username = "user:$userId"
    override val authenticated = true
    override val roles = if (admin) setOf(Roles.ADMIN) else emptySet()
    override val principal = userId
}

@Embeddable
class ExecutorTestFolderId(value: Long) : EntityId(value)

@Entity
@Table(name = "executor_test_folder")
class ExecutorTestFolder(
    id: ExecutorTestFolderId,

    @Column(name = "owner_id", nullable = false)
    val ownerId: Long,

    @Column(name = "name", nullable = false)
    val name: String,
) : BaseEntity<ExecutorTestFolderId>(id) {
    override fun toString() = "folder:$id($name, owner:$ownerId)"
}

@Embeddable
class ExecutorTestDocumentId(value: Long) : EntityId(value)

@Entity
@Table(name = "executor_test_document")
class ExecutorTestDocument(
    id: ExecutorTestDocumentId,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "folder_id", nullable = false)
    val folder: ExecutorTestFolder,

    @Column(name = "name", nullable = false)
    val name: String,
) : BaseEntity<ExecutorTestDocumentId>(id) {
    override fun toString() = "document:$id($name)"
}

interface ExecutorTestFolderRepository :
    JpaRepository<ExecutorTestFolder, ExecutorTestFolderId>,
    JpaAccessControlExecutor<ExecutorTestFolder, ExecutorTestFolderId>

interface ExecutorTestDocumentRepository :
    JpaRepository<ExecutorTestDocument, ExecutorTestDocumentId>,
    JpaAccessControlExecutor<ExecutorTestDocument, ExecutorTestDocumentId> {

    /** Redeclared to verify that repository method metadata (here: an entity graph) is applied */
    @EntityGraph(attributePaths = ["folder"])
    override fun findAuthorizedById(
        id: ExecutorTestDocumentId,
        accessControl: AccessControl<ExecutorTestDocument>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Optional<ExecutorTestDocument>
}

/** Grants access to all folders owned by the user */
val ownedFolderAccess = AccessControl.where<ExecutorTestFolder> { root, user ->
    val userId = user.userId ?: return@where disjunction()
    equal(root[ExecutorTestFolder_.ownerId], userId)
}

/** Grants access to documents in folders accessible to the user, checked within an `EXISTS` subquery */
val folderDocumentAccess = ownedFolderAccess.childAccess<ExecutorTestFolder, ExecutorTestDocument> { document ->
    document[ExecutorTestDocument_.folder]
}

/** User entity for access rules defined by a user relation ([AccessControlBuilder.byUserRelation]) */
@Entity
@Table(name = "executor_test_account")
class ExecutorTestAccount(
    @Id
    @Column(name = "user_id", nullable = false)
    val userId: Long,
)

val executorTestAccountAccess = AccessControlBuilder.byUserRelation<ExecutorTestAccount> { account, user ->
    equal(account[ExecutorTestAccount_.userId], user.userId)
}

/**
 * Grants access to documents of folders owned by the user, and to documents without folder, joining the folder with
 * [crossCorrelatedJoin][de.kiwi.api.domain.AccessControlContext.crossCorrelatedJoin]: a `LEFT` join of the caller's
 * query with an `on` condition must not be reused, as it yields `null` folders for documents of other folders.
 */
val ownedOrUnfiledDocumentAccess = executorTestAccountAccess<ExecutorTestDocument> { document, account ->
    val folder = document.crossCorrelatedJoin(ExecutorTestDocument_.folder, JoinType.LEFT)
    or(isNull(folder), equal(folder[ExecutorTestFolder_.ownerId], account[ExecutorTestAccount_.userId]))
}
