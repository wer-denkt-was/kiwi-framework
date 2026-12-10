# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Releases are tagged
`release/<version>` on `main`, starting with the first open-source release 1.4.0. Versions are numbered
`<major>.<minor>.<patch>`, but don't strictly adhere to [Semantic Versioning](https://semver.org/spec/v2.0.0.html):
minor releases may contain breaking changes (marked **Breaking** below, see the migration guides in `docs/`), and
patch releases may add features.

## [1.5.2] - 2026-12-10

Release includes security fixes, bugfixes, and smaller features and improvements.
Some breaking changes are present for applications on 1.5.1, see the documentation, chapter "Migrating to Kiwi 1.5",
section "Upgrading to Kiwi 1.5.2".

### Added

- `JpaAccessControlExecutor` methods corresponding to `JpaSpecificationExecutor`: `findAllAuthorized`,
  `findOneAuthorized`, `countAuthorized`, `existsAuthorized` and `findAuthorizedBy` (fluent query) accept a Spring
  Data `Specification` or `PredicateSpecification`, combined with the access control rule by conjunction (also in
  the count query of a page, optionally with a separate `countSpecification`). The queries run in a read-only
  transaction, and repository method annotations (`@Lock`, `@QueryHints`, `@EntityGraph`, `@Meta`) apply to
  redeclared methods.
- `BackgroundTaskRepository`, `AuditLogRepository` and `FileEntityRepository` implement `JpaAccessControlExecutor`.
- `predicate { … }` for query-independent `PredicateSpecification`s with a `CriteriaBuilder` receiver, usable in
  queries, subqueries and on joins.
- `CriteriaDsl.abstractQuery` (the query or subquery a predicate is created for) and `CriteriaDsl.isEntityQuery`.
- `EntitySchema.restrictedFieldQueryOperations(field)` and `FieldQueryOperation` (`Filter`, `Sort`), to allow
  clients to filter or sort by fields restricted by field access control.
- Property `kiwi.web.dynamic-fieldsets` (`enabled` by default, `declared-only`, `disabled`), restricting the fields
  clients may request with the `_fields` parameter. New error codes `dynamic-fieldset-field-not-declared` and
  `dynamic-fieldsets-disabled`.
- `FieldsetsAvailable.declaresField(fieldName)`.
- Property `kiwi.storage.local.inline-media-types`: media types the local file storage serves `inline` (default:
  PNG, JPEG, GIF, WebP, AVIF, BMP and PDF).
- Startup failures name the required setup steps if the storage, background-task queue or messaging provider of an
  included module isn't configured, and a failure analyzer explains a missing Kiwi table with the Liquibase
  changelog to include.
- `TransactionUtils.beforeCommit`, `afterCommit` and `afterRollback` (`kiwi-api`), running an action in the respective
  phase of the current transaction.
- Property `kiwi.analytical-report.max-report-size` (default `10000` rows) and the `truncated` flag of
  `AnalyticalReport`.
- Property `kiwi.mail.mjml.compile-timeout` (default `10s`): longer MJML compilations are interrupted and fail.
- Background tasks: category property `kiwi.background-task.categories.<name>.consumer-timeout`, declared as the
  RabbitMQ queue argument `x-consumer-timeout`, for tasks running longer than the broker's delivery acknowledgement
  timeout (30 minutes by default).
- Background tasks: `BackgroundTaskQueue.redeliversUnfinishedTasks`, `BackgroundTaskWorker.shutdown(timeout,
  drainNotStarted)` and `ExecutionOutcome.Drained`, see "Changed".
- Liquibase changelogs `db.background-tasks-1.5.2.yaml` (index on `(status, pending_since)`) and
  `db.audit-log-1.5.2.xml` (indexes on `(occurred_on)` and `(user_id, occurred_on)`), included by the modules'
  master changelogs.
- Error codes `page-out-of-range` (a page starting beyond `Int.MAX_VALUE` items) and `invalid-report-slice` (a report
  slice parameter that isn't JSON), both `400 Bad Request`.

### Changed

- The `JpaAccessControlExecutor` implementation is contributed to each repository by the auto-configuration
  `KiwiJpaAccessControlAutoConfiguration` (also in `@DataJpaTest` slices) instead of `spring.factories`.
- Side effects attached with `withSideEffect` (e.g. fetch joins) are only applied to queries selecting the entities,
  and skipped for count, exists, projection and tuple queries and within subqueries, so paged queries with fetch
  joins no longer fail in their count query.
- **Breaking**: the `CriteriaDsl` constructor takes the `AbstractQuery` (query or subquery) instead of a nullable
  `CriteriaQuery`.
- **Breaking**: `LocalFileStorageService.accessFileResource` returns a `FileResourceHandle` (resource and stored
  content type). `LocalFileStorageService` creates its storage directory in `afterPropertiesSet()`, so instances
  constructed outside of Spring must call it.
- **Breaking**: `LocalFileTokenService.generateToken` and `verifyToken` take the filename. Signed URIs issued by
  earlier versions are rejected (`403 Forbidden`) and must be signed again.
- Documentation, chapter 1: the project setup starts without the optional `kiwi-background-tasks` module, which is
  set up as described in chapter 10.
- **Breaking**: `kiwi.storage.s3.public-object-mode` defaults to `Bucket`, storing public files in a separate bucket
  (`<bucket><public-object-bucket-suffix>`, validated or created at startup), as AWS S3 buckets created since April
  2023 reject public-read object ACLs. Set `Acl` to keep the previous behavior.
- **Breaking**: JavaMail is an optional dependency of `kiwi-framework`: applications sending e-mails must declare
  `spring-boot-starter-mail`. Without it, e-mails aren't sent, which is logged as a warning at startup unless
  `kiwi.mail.enabled=false`. The MJML JavaScript engine isn't started with `kiwi.mail.enabled=false` either.
- **Breaking**: only granted authorities with the role prefix (`kiwi.security.role-prefix`, `ROLE_` by default) are
  roles of a `UserDescriptor`; bare authorities (e.g. `ADMIN`) and Spring Security's `FACTOR_*` and `SCOPE_*`
  authorities aren't. With an empty prefix, all authorities still are roles.
- **Breaking**: `QuerySchemaService.findOne` throws `IncorrectResultSizeDataAccessException` if more than one entity
  matches the specification, instead of returning an arbitrary one.
- **Breaking**: commands and queries matched by several handlers fail with an `IllegalStateException`, instead of
  being handled by the first registered one. Several analytical report query classes for the same entity type fail the
  startup, like schemas, fieldsets, filters and generic commands.
- **Breaking** for the background-task module API: `BackgroundTaskService.cancel` returns `false` for a closed task
  (e.g. completed concurrently), instead of throwing `InvalidBackgroundTaskStatus` (500).
- Background tasks: when a worker shuts down with the RabbitMQ queue, tasks it hasn't started yet are left to other
  workers (the broker redelivers them), instead of being started or failed as rejected.
- Storage: Spring Web MVC is an optional dependency of `kiwi-storage`; the local storage provider requires it, and
  fails the startup without it. `kiwi-audit-log` doesn't depend on Spring Web MVC anymore, and `kiwi-mjml` not on
  `js-scriptengine` (which registered a JSR-223 script engine).
- `kiwi-storage`, `kiwi-audit-log` and `kiwi-background-tasks` declare their runtime dependency on `kiwi-framework`,
  which implements the `JpaAccessControlExecutor` of their repositories.
- Command handlers, query handlers and event subscribers are registered with the buses after all singletons have been
  instantiated, so they can depend on the buses (e.g. a subscriber submitting a command).
- Analytical reports have at most `kiwi.analytical-report.max-report-size` rows; further rows are left out, and the
  report is marked `truncated`.
- The in-memory fieldset extraction (e.g. of audit-log details) includes fields denied by field access control as
  `null` (to-many relations as empty lists), like the query engine.
- `validateColumn` (also applied to generic command bodies) has no length limit for `@Lob` strings, and reads the
  length from column definitions like `varchar(1000)` or `TEXT NOT NULL`, instead of assuming 255.
- The details of `FileCreated` and `FileDeleted` events don't contain the file URI, which contains the whole file
  content with the `DataUri` provider.
- A Snowflake machine ID derived from the hostname is logged as a warning: several instances may get the same machine
  ID, and generate duplicate IDs. Set a machine ID per instance, see the appendix.
- Dependencies: Spring Boot 4.1.3 (from 4.1.1), SpringDoc OpenAPI 3.2.0 (from 3.1.1) and GraalVM JavaScript 25.6.5.1
  (from 25.0.1, `kiwi-mjml` uses the GraalVM Polyglot API directly). Build: Gradle 9.9.3, Dokka 2.3.0.
- Build: commits after a release (candidate) tag are versioned as snapshots (e.g. `1.5.1-44-SNAPSHOT`); publishing
  fails for unresolved versions, Maven Central bundles require a release version and signing keys.

### Deprecated

- `JpaAccessControlExecutor.findAuthorized(…)` and `findAuthorizedByIds(…)`, renamed to `findAllAuthorized(…)` and
  `findAllAuthorizedById(…)`.
- `CriteriaDsl.query`, which fails within subqueries; use `abstractQuery` (e.g. to create subqueries) or
  `queryOrNull`.
- `kiwi.storage.s3.public-object-mode: Acl`, logging a warning at startup; use a separate public `Bucket`.

### Fixed

- `GenericEntityFilter.existsSubquery` filters and `AnalyticalReportQuery.subquery` failed when applied within a
  subquery, e.g. within an access control rule derived with `childAccess`.
- Composed access rules lost their decorators: a negated field access control (`not()`) was inverted when combined
  with other rules, `withSideEffect` dropped its side effect, and associated validations reported failures without
  the associated property.
- Background tasks: a redelivered launch of a task already running on another worker (e.g. requeued by RabbitMQ
  during a graceful shutdown) ran the handler a second time, concurrently. It is skipped with a warning now.
- Background tasks, local queue: duplicate deliveries of a task replaced its worker assignment, so canceling the
  task only took effect at the next supervisor sync.
- Background tasks: a cancellation or worker shutdown while `onFailure`/`onCancel` ran interrupted closing the task:
  it stayed `Running` without lease renewal, and a requested retry was lost.
- Storage: the data of a deleted file was removed before the transaction committed (lost if it was rolled back), and
  uploaded data was orphaned if the transaction creating the file entity was rolled back.
- Storage: the SHA-256 checksum of S3 downloads was always empty.
- Storage: data URIs failed for content types with parameters (500), a `,` corrupted decoding.
- OLAP: `averageWhere` counted rows not matching the filter as 0, `minWhere`/`maxWhere` failed building the query;
  `min`, `max`, `minWhere` and `maxWhere` are generic over the number type.
- Client input causing internal errors (500) is rejected with `400 Bad Request`: unparseable values in bodies
  (`entity-field-invalid`) and column filters (`column-filter-conversion-failed`), e.g. an invalid date, pages
  beyond the largest supported offset (`page-out-of-range`), and report slices that aren't JSON
  (`invalid-report-slice`, instead of disclosing the parser message).
- Snowflake IDs could repeat when the system clock stepped back (e.g. an NTP correction): timestamps never decrease
  now.
- Empty strings and strings with non-ASCII characters were accepted as Base32 entity IDs (aliasing other IDs).
- Background tasks: the stalled-task and pending-task queries couldn't use an index.

### Security

- Access control disjunctions (`or`, `AccessControl.anyOf`) were unrestricted if one operand had no restriction,
  e.g. a precondition `Specification` returning `null` for "no condition", granting access to all entities. An
  operand without restriction is ignored now (`x or null` is `x`, like Spring Data), and `anyOf()` without controls
  denies access. **Breaking** for rules relying on the previous behavior: return `CriteriaBuilder.conjunction()` to
  grant access to all entities within a disjunction.
- An empty `kiwi.web.management-security.permit-all-endpoints` made every actuator endpoint accessible without
  credentials.
- Stored XSS via the local file storage: uploaded HTML or SVG files were rendered inline on the application origin.
  Files are served with their stored content type, as `attachment` unless listed in
  `kiwi.storage.local.inline-media-types`, and always with `X-Content-Type-Options: nosniff` and
  `Content-Security-Policy: sandbox`. **Breaking** for clients displaying other file types inline.
- Implicit column filters and `_sort` on fields restricted by field access control disclosed their values. They are
  rejected with `400 Bad Request` (`field-query-restricted`) unless the schema allows them via
  `restrictedFieldQueryOperations`. **Breaking** for clients filtering or sorting by such fields.
- Signed tokens of the local file storage are bound to the filename, not only the file UUID.
- Access rules joining with `crossCorrelatedJoin` reused a join of the caller's query with an `on` condition, which
  could grant access the rule doesn't grant on its own (e.g. a `LEFT` join yielding `null` relations). Such joins are
  not reused anymore.
- Local file storage: filenames that aren't a single path segment, or start with the reserved metafile prefix `.__`,
  are denied, and uploaded names with the prefix are escaped (an upload named `.__public__.report.pdf` made the
  sibling `report.pdf` public).
- A management password that isn't a BCrypt hash was included in plaintext in the startup failure message.
- The console audit logger (`kiwi.audit-log.console=true`) logged events with the severity `Disabled`, including client
  input such as the rejected value of a failed validation (e.g. a password).

## [1.5.1] - 2026-11-13

Release includes the new `background-tasks` feature module.
No changes are required for applications on 1.5.0.

### Added

- New module `kiwi-background-tasks` (`de.kiwi-framework:kiwi-background-tasks`), running long work as background
  tasks on workers in the same or other application instances. Opt-in, see the documentation, chapter 10
  "Background Tasks":
    - `BackgroundTaskService` (`kiwi-api`): launch tasks in the caller's transaction (enqueued after commit), look up
      their status and result by a secret task handle, cancel and resume them. Tasks run on behalf of the launching
      user.
    - `BackgroundTaskHandler` with `onFailure` and `onCancel` callbacks; `BackgroundTaskContext` for progress,
      notifications, custom messages, cooperative cancellation and a persistent scratchpad.
    - Stages DSL with progress from stages and work items, skippable stages and item checkpoints, so retried or resumed
      tasks don't repeat completed work.
    - Retries after a delay, decided by `onFailure` (`retry`, `context.retryWithBackoff`, `context.limitRetries`); new
      status `RetryScheduled`; delays capped by `kiwi.background-task.worker.max-retry-delay`.
    - Resume failed, pending, retry-scheduled and stalled (orphaned) tasks as a new attempt, or restart them from a
      clean slate.
    - Task queues `local` (in-process) and `rabbit-mq` (per-category quorum queues, publisher confirms,
      dead-lettering, delayed retries); RabbitMQ 4.4 or later is required and checked on startup.
    - Opt-in workers with single-thread, thread-pool or virtual-thread executors, `max-concurrent-tasks`, category
      patterns, leases and graceful shutdown.
    - Status, progress and notification messages via STOMP over WebSockets (`simp` messaging provider).
    - Actuator endpoints `backgroundTasks` (list, stalled tasks, details, resume, restart) and `backgroundTaskStats`
      (statistics for monitoring and alerting).
    - Domain events of the task lifecycle, published on behalf of the launching user.
    - Client-facing `BackgroundTaskError`, not disclosing messages of unknown exceptions; user descriptors are stored
      without well-known credential properties.
    - `InMemoryBackgroundTaskContext` and `InMemoryBackgroundTaskScratchpad` for handler unit tests,
      `TestBackgroundTaskMessaging` for integration tests.
    - Liquibase changelog `db.background-tasks-master.xml`, validated with MySQL 8, MariaDB 11 and PostgreSQL 17.
- `TransactionService.write(requireNew, action)`.
- `RawJsonStringType` column type in `kiwi-api` (moved from the audit-log module).
- `AbstractProviderCondition` for conditional annotations selecting a provider; `ConditionalOnStorageProvider` is
  based on it.
- Property `kiwi.storage.enabled`.

### Changed

- `kiwi-api` exposes `spring-boot-autoconfigure` as an API dependency.

### Fixed

- Analytical reports fall back to the shared `ApplicationConversionService` if no `ConversionService` bean exists
  (non-web applications).

## [1.5.0] - 2026-11-02

Upgrading from 1.4 requires changes, see the documentation, chapter "Migrating to Kiwi 1.5"
([`docs/98-migration-1.5.md`](docs/98-migration-1.5.md)).

### Added

- Spring Boot autoconfiguration for all modules, with replaceable beans and opt-out properties (`kiwi.web.enabled`,
  `kiwi.web.open-api.enabled`, `kiwi.audit-log.enabled`, `kiwi.mail.mjml.enabled`).
- Property `kiwi.security.role-prefix` (default `ROLE_`; empty keeps the authorities as-is).
- Properties `kiwi.transactions.read-isolation` and `write-isolation` for the transaction isolation levels.
- Property `kiwi.mail.mjml.pool-size`.
- `TransactionService.writeNew`.
- `PersistableBaseEntity`, inserting entities created with a new ID without a preceding select.
- `LocalFileTokenService` SPI for the signed URIs of the local file storage, with the default
  `HmacLocalFileTokenService` and the required property `kiwi.storage.local.token.secret-key`.
- `kiwi.clock.zone` accepts region IDs like `Europe/Berlin` besides offsets.
- The Spring Boot BOM is published as a platform dependency.
- Complete user guide in `docs/`, including the migration guide for 1.5.

### Changed

- **Breaking**: Spring Boot 4.1, Spring Framework 7, Spring Data JPA 4, Hibernate ORM 7, Jackson 3, SpringDoc
  OpenAPI 3 and Kotlin 2.3.
- **Breaking**: the framework module is published as `kiwi-framework` instead of `kiwi-bundle`. Packages renamed:
  `de.kiwi.auditLog` to `de.kiwi.auditlog`, `de.kiwi.framework.mjml` to `de.kiwi.mjml`. Kiwi configurations are
  applied by autoconfiguration instead of `@Import`, `@EntityScan` and `@EnableJpaRepositories`.
- **Breaking**: generic updates use `PATCH /<entity>/{id}` instead of `PUT`. Generic create and update commands
  declare their body properties instead of using `CreateBody`/`UpdateBody`, and handlers receive the typed command.
  Request bodies reject unknown keys; all body errors are reported together as `400 Bad Request`
  (`entity-body-invalid`).
- **Breaking**: `DetailsProvider.toDetails` takes the user as second parameter; generic commands use the
  `JsonDetailsProvider`.
- **Breaking**: `MailTemplateRenderer` is an ordered SPI; the renderer pipeline consists of all renderer beans.
- **Breaking**: renamed properties `kiwi.enable-audit-logging` to `kiwi.audit-log.enabled` and
  `kiwi.audit-log-console` to `kiwi.audit-log.console`.
- **Breaking**: `kiwi.storage.provider` has no default (was `s3`), and is required unless the application declares
  a `FileStorageService` bean.
- **Breaking**: the roles of a `UserDescriptor` are the granted authorities without the prefix `ROLE_`.
- **Breaking**: audit-log event details are stored as JSON (`AuditLogEntry.detailsJson`); the Liquibase changelog
  `db.audit-log-1.5.xml` migrates existing entries (MySQL/MariaDB `json`, PostgreSQL `jsonb`).
- **Breaking**: several schema, fieldsets, filter or generic command classes for the same entity type fail the
  startup. Non-public classes (e.g. private nested classes) are not discovered anymore.
- **Breaking**: trailing slashes don't match anymore (`/path/` is not `/path`).
- **Breaking**: plain Spring Data `Specification`s can't be applied within access-control subqueries anymore; use
  `PredicateSpecification`s, which are lifted into the subqueries.
- Errors of failed commands are audit-logged in a separate transaction after the rollback.
- `totalLimit` is a hard cap in `QuerySchemaService`, also for paged queries.
- Column-filter parameter names are matched ignoring case.
- Access control: `x or <unrestricted>` is unrestricted, `anyOf` reduces the given rules.
- With management security enabled, a missing or blank management password fails the startup.
- The `LocalFileController` is only registered for the local file storage provider.
- S3: the client uses the AWS regional endpoint by default; with `object-uri-type: Subdomain`, object URIs of non-AWS
  providers are `{bucket}.{hostname}` (URIs in the 1.4 format are still accepted).
- MJML 5 and Node.js 24.

### Removed

- **Breaking**: JWT support (`AuthenticationTokenService`, `JwtTokenService`, `BearerTokenAuthenticationFilter`,
  `kiwi.jwt.*`, the `_accessToken` parameter). Use Spring Security's OAuth2 resource server instead.
- **Breaking**: property `kiwi.mail.template-renderers`; disable MJML with `kiwi.mail.mjml.enabled=false`.
- **Breaking**: `entityDetails(...)` and the `Fieldset.jsonDetails` extension.

### Fixed

- Concurrent use of the MJML compiler, which now runs on a worker-thread queue.
- Thread safety of the buses, invalidation of the handler cache, and compare-and-clear of global singletons.
- `UserDescriptor.isAdmin` calls the overridable `hasRole`.
- Attributes of subtypes are joined consistently with Hibernate 7.
- `PaginationResolver` keeps the resolved page number and size when sorting.
- `LocalFileStorageService` builds and parses file URIs including the servlet context path.
- The command, query and event bus beans are `@Primary`.
- `splitWithEscape` with a trailing backslash.

### Security

- Signed URIs of the local file storage use HMAC-SHA256 tokens with a secret key of at least 256 bits instead of
  JWTs. Signed URIs issued by 1.4 are invalid.

## [1.4.1] - 2026-06-25

### Added

- `GlobalSingleton` and `GlobalSingletonBean`, a common lifecycle for the framework's global singletons.

### Changed

- `DomainEvent.severity` can be overridden in subclasses.

### Removed

- The `userInfo` field (user ID and username) of error responses; `ExceptionResponseManager.resolveException` and
  the exception resolvers don't take the user anymore.

### Fixed

- The mail configuration of `kiwi-bundle` loads without Mustache on the classpath; the Mustache mail template
  renderer has its own configuration, applied only if Mustache is present.
- Path and expression handling of sort orders in `JpaQuerySortBuilder`.

## [1.4.0] - 2026-05-29

First open-source release of the Kiwi Framework, licensed under the EUPL.

### Added

- Modules `kiwi-api`, `kiwi-bundle`, `kiwi-storage`, `kiwi-audit-log` and `kiwi-mjml` (group `de.kiwi-framework`).
- Partial user guide in `docs/`
- Demo applications `todo-app` and `access-control-tests`.

[unreleased]: https://github.com/wer-denkt-was/kiwi-framework/compare/release/1.5.2...HEAD
[1.5.2]: https://github.com/wer-denkt-was/kiwi-framework/compare/release/1.5.1...release/1.5.2
[1.5.1]: https://github.com/wer-denkt-was/kiwi-framework/compare/release/1.5.0...release/1.5.1
[1.5.0]: https://github.com/wer-denkt-was/kiwi-framework/compare/release/1.4.1...release/1.5.0
[1.4.1]: https://github.com/wer-denkt-was/kiwi-framework/compare/release/1.4.0...release/1.4.1
[1.4.0]: https://github.com/wer-denkt-was/kiwi-framework/releases/tag/release/1.4.0
