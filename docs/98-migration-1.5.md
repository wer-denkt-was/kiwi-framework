# Migrating to Kiwi 1.5

Kiwi 1.5 moves the framework to Spring Boot 4 and Jackson 3, and contains breaking changes of its own. This chapter
lists the changes an application upgrading from Kiwi 1.4 has to make, ordered from the build setup to runtime behavior.
Patch release 1.5.2 contains further breaking changes, mostly security fixes, see
[Upgrading to Kiwi 1.5.2](#upgrading-to-kiwi-152). Applications upgrading from 1.4 apply both.

## Baseline

| Component        | Kiwi 1.4 | Kiwi 1.5 |
|------------------|----------|----------|
| Spring Boot      | 3.5      | 4.1      |
| Spring Framework | 6.2      | 7        |
| Spring Data JPA  | 3        | 4        |
| Hibernate ORM    | 6        | 7        |
| Jackson          | 2        | 3        |
| Kotlin           | 2.2      | 2.3      |
| Java             | 21       | 21       |

Follow the
[Spring Boot 4.0 Migration Guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)
for your application code as well. The sections below cover what Kiwi applications typically run into.

## Upgrading to Kiwi 1.5.0

### Dependencies

- The framework module is published as `de.kiwi-framework:kiwi-framework` instead of `kiwi-bundle`.
- `kiwi-api` and the libraries in its public API (Spring Security core, Spring Data JPA, Jakarta Persistence, Jackson)
  are transitive dependencies of all modules now; the Spring Boot BOM is published as platform dependency.
- Spring Boot starters were renamed or split: `spring-boot-starter-web` → `spring-boot-starter-webmvc`,
  `spring-boot-starter-json` → `spring-boot-starter-jackson`. Test slices need their own test starters, e.g.
  `spring-boot-starter-data-jpa-test` and `spring-boot-starter-webmvc-test`.
- **Liquibase**: replace `org.liquibase:liquibase-core` by `spring-boot-starter-liquibase`. With the bare library,
  migrations silently stop running, as the Liquibase auto-configuration moved into the starter's module.
- `hibernate-jpamodelgen` → `org.hibernate.orm:hibernate-processor` (`kapt`).
- Testcontainers 2: `org.testcontainers:{mariadb,mysql,minio,junit-jupiter}` → `testcontainers-{mariadb,…}`.

### Application setup

- Kiwi uses Spring Boot autoconfiguration. Remove `@Import(KiwiFrameworkConfiguration::class, …)` of Kiwi
  configurations, and `@EntityScan`/`@EnableJpaRepositories` that only list Kiwi packages, see
  [Chapter 5: "Auto-configuration"](./05-infrastructure-integration.md). The configuration classes are named
  `*AutoConfiguration` now.
- Renamed packages: `de.kiwi.auditLog` → `de.kiwi.auditlog`, `de.kiwi.framework.mjml` → `de.kiwi.mjml`.
- Spring Boot classes moved into technology modules, e.g.
    - `EntityScan` into `org.springframework.boot.persistence.autoconfigure`
    - `DataJpaTest` into `org.springframework.boot.data.jpa.test.autoconfigure`
    - `WebMvcTest` into `org.springframework.boot.webmvc.test.autoconfigure`

### Jackson 3

Kiwi's public API uses Jackson 3 types (`JsonNode`, `ObjectMapper`), e.g. in generic commands and
`Fieldset.extractJson`.

- Packages `com.fasterxml.jackson.{core,databind,module}` → `tools.jackson.*`; annotations stay in
  `com.fasterxml.jackson.annotation`.
- Mappers are immutable: `jacksonMapperBuilder().addModule(…).build()` instead of `registerModule`.
- Renames: `TextNode` → `StringNode`, `asText()` → `asString()`, `fieldNames()` → `propertyNames()`,
  `JsonMappingException` → `DatabindException`.
- **Pitfall**: `JsonNode.map(…)` is a member function in Jackson 3 that transforms the node itself, and takes priority
  over Kotlin's `Iterable.map`. Replace `node.map { … }` over array elements by `node.values().map { … }`.

### API changes

- **Generic commands** declare their JSON body explicitly, using body properties instead of `CreateBody`/`UpdateBody`
  (see [Chapter 3: "Generic Commands and Queries"](./03-application-command-query.md#generic-commands-and-queries)):

  ```kotlin
  class CreateTodoItem : GenericCreate<TodoItem>() {
      override val detailsProvider = TodoItemFieldsets.default // was: entityFieldset
      val list by reference(TodoItemSchema.list) // JSON key "list", a TodoListId
      val title by schema(TodoItemSchema.title)
      val content by schema(TodoItemSchema.content)
      override fun preAuthorize(user: UserDescriptor) = Unit
  }
  ```

  Handlers receive the typed command: `createEntity(create: GC, user)`, `updateEntity(update: GU, entity, user)` and
  `afterEntityCreated(created, create, user)`. Update commands are patches, use `patchFields`, `ifPatched` or
  `isPatched` to apply present properties. `entityDetails(…)` and the `Fieldset.jsonDetails` extension were removed.
  The JSON keys of `schema(…)` and `reference(…)` properties are the schema field names.
- JSpecify nullness of Spring 7 and Spring Data 4 changed signatures: `QueryBuilder.Executor<R : Any>`,
  `PageResult.fromPage<T : Any>`, `QuerySchemaService.findPage<E, N : Any>`, and non-null `CriteriaQuery` parameters
  of `AccessControlSpecification` and `GenericEntityFilter.toPredicate`.
- Plain Spring Data `Specification`s can't be applied within access-control subqueries anymore, and fail with an
  `IllegalStateException`. Use `where { … }`, `AccessControl.where`, or `PredicateSpecification`s instead.
- JWT support was removed (`AuthenticationTokenService`, `JwtTokenService`, `BearerTokenAuthenticationFilter`,
  `kiwi.jwt.*`, the `_accessToken` parameter). Configure Spring Security's resource server instead, see
  [Chapter 5](./05-infrastructure-integration.md).
- `MailTemplateRenderer` is an ordered SPI; the renderer pipeline consists of all renderer beans.
- `TransactionService` has a new method `writeNew` with a default implementation.
- `DetailsProvider.toDetails(value)` takes the user as second parameter: `toDetails(value, user: UserDescriptor?)`;
  if it is `null`, the current user of the global `UserDescriptorProvider` is used. Custom implementations and
  lambdas (`DetailsProvider { … }`) need the additional parameter. `SubjectDomainEvent` has an optional `user`
  constructor parameter, passed to its details provider.

### HTTP endpoints

- Generic updates use `PATCH /<entity>/{id}` instead of `PUT`.
- Request bodies of generic commands reject unknown keys. All body errors are reported together as
  `400 Bad Request` with the code `entity-body-invalid`, listing each field error in `errors`.
- Trailing slashes don't match anymore: `/path/` is not `/path`.
- Column-filter parameter names are matched ignoring case, like sort and fieldset names.
- With `kiwi.web.management-security.enabled=true`, a missing or blank `management-password` fails the startup.

### Configuration properties

| Kiwi 1.4                       | Kiwi 1.5                                                                    |
|--------------------------------|-----------------------------------------------------------------------------|
| `kiwi.enable-audit-logging`    | `kiwi.audit-log.enabled`                                                    |
| `kiwi.audit-log-console`       | `kiwi.audit-log.console`                                                    |
| `kiwi.mail.template-renderers` | Removed; disable MJML using `kiwi.mail.mjml.enabled=false`                  |
| `kiwi.jwt.*`                   | Removed                                                                     |
| `kiwi.storage.provider`        | No default (was `s3`), required without own `FileStorageService` bean       |
| -                              | `kiwi.storage.local.token.secret-key`, required for the `local` provider    |
| -                              | `kiwi.security.role-prefix`, default `ROLE_`                                |
| -                              | `kiwi.transactions.read-isolation`, `write-isolation`, default `DEFAULT`    |
| -                              | `kiwi.web.enabled`, `kiwi.web.open-api.enabled`, `kiwi.mail.mjml.pool-size` |
| `kiwi.clock.zone`              | Also accepts region IDs like `Europe/Berlin`                                |

### Behavior changes

- **Roles**: the roles of a `UserDescriptor` are the granted authorities without the prefix `ROLE_`, so
  `User.roles("ADMIN")` makes a user an admin. Set `kiwi.security.role-prefix` to an empty string to keep the
  authorities as-is.
- **Audit log**: errors of failed commands are persisted in a separate transaction after the rollback (they were
  rolled back with the command before). Event details are stored as JSON (`AuditLogEntry.detailsJson`, column
  `event_details`); the Liquibase changelog of the audit-log module migrates existing entries.
- **Local file storage**: file URIs are signed with an HMAC token (`_signedToken`) instead of a JWT, so signed URIs
  issued by 1.4 are invalid.
- **S3**: with `object-uri-type: Subdomain`, object URIs of non-AWS providers are `{bucket}.{hostname}` (the host the
  S3 client sends requests to); URIs in the 1.4 format are still accepted.
- **Startup checks**: several schema, fieldsets, filter or generic command classes for the same entity type fail the
  startup. Non-public classes (e.g., private nested test classes) are not discovered.
- **Paging**: `totalLimit` caps paged queries as well: pages are windows within the first `totalLimit` items.

## Upgrading to Kiwi 1.5.2

Kiwi 1.5.2 fixes security issues, some of which change behavior applications or clients may rely on.
Applications on 1.5.0 or 1.5.1 check the following changes; the [changelog](../CHANGELOG.md) lists all changes.

### Dependencies

- Spring Boot 4.1.3.
- **E-mail**: JavaMail is an optional dependency of `kiwi-framework`. Applications sending e-mails add
  `org.springframework.boot:spring-boot-starter-mail`; without it, e-mails aren't sent (logged as a warning at startup
  unless `kiwi.mail.enabled=false`), see
  [Chapter 5: "Rendering and Sending E-Mails"](./05-infrastructure-integration.md#rendering-and-sending-e-mails).
- **Storage**: Spring Web MVC is an optional dependency of `kiwi-storage`. The `local` storage provider requires
  `spring-boot-starter-webmvc`, and fails the startup without it.
- `kiwi-storage`, `kiwi-audit-log` and `kiwi-background-tasks` depend on `kiwi-framework` at runtime.
- **Database**: the audit-log and background-task modules add indexes (`db.audit-log-1.5.2.xml`,
  `db.background-tasks-1.5.2.yaml`), included by their master changelogs. Applications including the master
  changelogs need no change; applications including the versioned changelogs individually add the new ones.

### Security and access control

- **Disjunctions**: an operand of `or` / `AccessControl.anyOf` without restriction (e.g. a precondition
  `Specification` returning `null`) is ignored, instead of granting access to all entities, and `anyOf()` without
  controls denies access. Rules relying on `null` meaning "everything" within a disjunction return
  `builder.conjunction()` instead, see
  [Chapter 4: "Unrestricted operands in compositions"](./04-querying-access-control.md#unrestricted-operands-in-compositions).
- **Roles**: only granted authorities with the role prefix (`kiwi.security.role-prefix`, `ROLE_` by default) are roles
  of a `UserDescriptor`. Bare authorities like `ADMIN`, and Spring Security's `FACTOR_*` and `SCOPE_*` authorities,
  aren't roles anymore: grant `ROLE_ADMIN` (e.g. `User.roles("ADMIN")`), or set an empty prefix to keep all
  authorities as roles.
- **Restricted fields**: implicit column filters and `_sort` on fields restricted by field access control are rejected
  with `400 Bad Request` (`field-query-restricted`). Schemas allow them explicitly by overriding
  `restrictedFieldQueryOperations(field)`, see
  [Chapter 4: "Filtering and Sorting Restricted Fields"](./04-querying-access-control.md#filtering-and-sorting-restricted-fields).

### File storage

- **Local file storage**: signed tokens are bound to the filename, so signed URIs issued by earlier versions are
  rejected with `403 Forbidden` and must be signed again. Files are served as `attachment`, unless their stored content
  type is listed in `kiwi.storage.local.inline-media-types` (images except SVG, and PDF by default), and always with
  `Content-Security-Policy: sandbox`. Clients displaying other file types inline add them to the property, but never
  HTML or SVG.
- Code using the local storage directly: `LocalFileStorageService.accessFileResource` returns a `FileResourceHandle`
  (resource and stored content type), `LocalFileTokenService.generateToken`/`verifyToken` take the filename, and
  instances constructed outside of Spring call `afterPropertiesSet()` to create the storage directory.
- **S3**: `kiwi.storage.s3.public-object-mode` defaults to `Bucket`, storing public files in a separate bucket named
  `<bucket><public-object-bucket-suffix>` (`-public` by default), which is validated or created at startup. Create the
  public bucket with a bucket policy granting public read access, or set `public-object-mode: Acl` (deprecated) to
  keep the previous behavior, see
  [Chapter 5: "S3 File Storage Service"](./05-infrastructure-integration.md#s3-file-storage-service).

### API and behavior changes

- `CriteriaDsl` takes the `AbstractQuery` (query or subquery) instead of a nullable `CriteriaQuery`. `CriteriaDsl.query`
  is deprecated, use `abstractQuery` or `queryOrNull`.
- `JpaAccessControlExecutor.findAuthorized(…)` and `findAuthorizedByIds(…)` are deprecated, renamed to
  `findAllAuthorized(…)` and `findAllAuthorizedById(…)`.
- `QuerySchemaService.findOne` throws `IncorrectResultSizeDataAccessException` if more than one entity matches.
- Commands and queries matched by several handlers fail with an `IllegalStateException`, instead of being handled by
  the first registered one. Several analytical report query classes for the same entity type fail the startup.
- `BackgroundTaskService.cancel` returns `false` for a closed task, instead of throwing `InvalidBackgroundTaskStatus`.
- Analytical reports have at most `kiwi.analytical-report.max-report-size` rows (`10000` by default), and are marked
  `truncated` if rows were left out.
- Clients may receive new `400 Bad Request` error codes for input that caused internal errors before:
  `entity-field-invalid`, `column-filter-conversion-failed`, `page-out-of-range` and `invalid-report-slice`.
- A Snowflake machine ID derived from the hostname is logged as a warning; set a machine ID per instance, see the
  [Appendix: "Snowflake IDs"](./99-appendix.md#snowflake-ids).

---

Next up, the [Appendix](./99-appendix.md) contains a glossary, details on Snowflake IDs, architecture- and class
diagrams, and an overview of the example application project.
