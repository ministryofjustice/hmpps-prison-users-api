# AGENTS.md

## What this service is
- Kotlin/Spring Boot API for prison user data: users, NOMIS-style user accounts, accessible caseloads, and migration/sync/reconciliation endpoints for NOMIS data load and verification.
- Main flow is `resource/` → `service/` → `jpa/repository/` → PostgreSQL/Flyway. Start with `src/main/kotlin/uk/gov/justice/digital/hmpps/prisonusersapi/resource/` and `service/`.
- Core packages: `resource/` (REST + auth), `service/` (transactions/business rules), `service/converters/` (entity↔DTO mapping), `jpa/` + `jpa/repository/` (entities/repos), `data/` (API DTOs), `config/` (OpenAPI + exception mapping).

## Architecture and data model
- `UserAccount` is the main lookup root for read APIs; it links to `User`, `activeCaseload`, and `userAccessibleCaseloads` (`jpa/UserAccount.kt`).
- `UserCaseloadAdministrator` and `UserCaseloadMember` are separate composite-key JPA entities for caseload admin/member rows; both are `@Audited`, so keep their fields aligned with the base tables in `V1_0__create_tables.sql` and the audit tables in `V1_4__add_envers_audit_tables.sql` when changing either side.
- Main API endpoints currently include:
  - `GET /users/basic/{username}` in `resource/UserResource.kt`
  - `POST /users/basic/find-by-usernames` in `resource/UserResource.kt`
  - `GET /users/{username}` in `resource/UserResource.kt`
  - `GET /users/{username}/administered-by/{localAdministratorUsername}` in `resource/UserResource.kt`
  - `GET /users/attributes/lastnames` in `resource/UserResource.kt` (requires `ROLE_VIEW_NOMIS_STAFF_DETAILS`; ported from `GET /users/lastnames` in `nomis-user-roles-api`, moved under `/attributes` to avoid clashing with `GET /users/{username}`, and must keep identical behaviour, so it is unordered and unpaged; returns one entry per user account with a title-cased `lastName`)
  - `POST /users/local-admin-account` in `resource/UserAccountResource.kt` (see below)
  - `POST /users/link-local-admin-account/{linkedUsername}` in `resource/UserAccountResource.kt` (see below)
  - `GET /users/{username}/caseloads` in `resource/UserCaseloadManagementResource.kt`
  - `PUT /users/{username}/default-caseload/{defaultCaseloadId}`, `POST /users/{username}/caseloads`, `POST /users/{username}/caseloads/{caseloadId}` and `DELETE /users/{username}/caseloads/{caseloadId}` in `resource/UserCaseloadManagementResource.kt`
  - `GET /reference-data/caseloads` in `resource/ReferenceDataResource.kt`
  - `GET /reconciliation/user/{legacyStaffId}` in `resource/ReconciliationResource.kt` (fully wired to `service/ReconciliationService.kt` and repositories)
- `resource/UserManagementResource.kt` provides `PUT /users/{username}/unlock-user`, `/change-name`, and `/change-email`, plus `POST /users/{username}/record-sign-in`. All use the per-user sync lock and publish domain events. Unlock and sign-in require `ROLE_MANAGE_NOMIS_USER_ACCOUNT`; name and email changes require `ROLE_MAINTAIN_ACCESS_ROLES_ADMIN`.
- Name changes update the user record's `modifiedBy` and `modifiedTimestamp`; unlock updates those fields on both the user and account. Recording a sign-in updates the account's `lastLoggedIn` and `modifiedTimestamp` to the current time, sets `modifiedBy` to the authenticated principal, and publishes `prison-users.user.logon.date.recorded`. Email changes consume a `text/plain` address and replace all existing emails with one primary email stored in lower case, including when the address is unchanged. The new email's `createdBy` identifies the authenticated principal.
- Caseload writes use the per-user sync lock. Setting the default caseload requires `ROLE_MAINTAIN_ACCESS_ROLES_ADMIN` or `ROLE_MAINTAIN_ACCESS_ROLES`, requires an existing accessible caseload, updates the account's modification fields, and publishes `prison-users.user.active.caseload.updated`.
- Adding caseloads requires `ROLE_MAINTAIN_ACCESS_ROLES_ADMIN` and a non-empty JSON array of non-blank caseload IDs. Unknown IDs return 404; IDs already accessible or repeated in the request return 409, rolling back earlier additions. New rows record the authenticated principal and current time. A successful request returns 201 and publishes `prison-users.user.accessible.caseloads.updated`.
- `POST /users/{username}/caseloads/{caseloadId}` adds a single caseload with the same rules and event (201). `DELETE /users/{username}/caseloads/{caseloadId}` requires `ROLE_MAINTAIN_ACCESS_ROLES_ADMIN` and returns 200. It removes the accessible caseload and the user's `user_caseload_members` rows for that caseload, and clears the active caseload if it matches. An unknown caseload returns 404; a caseload the user doesn't have returns 400. It publishes `prison-users.user.accessible.caseloads.updated`.
- `POST /users/local-admin-account` (`service/LocalAdminAccountService.kt`) requires `ROLE_CREATE_USER`. Request validation (`data/account/CreateLocalAdminUserRequest.kt`) returns 400 for a blank or over-long username, an invalid name, a blank or invalid email, or a `localAdminGroup` that is blank or not 3–6 characters long.
  - The username is stored in uppercase. The endpoint creates an ACTIVE user with a new legacy staff id from `legacy_staff_id_seq` (starts at 5,000,000) and a primary email.
  - It also creates an OPEN `ADMIN` account with `NWEB` and `CADM_I` accessible caseloads (`CADM_I` is the active caseload), plus an active `user_caseload_administrators` row for the `localAdminGroup` caseload. All new rows record the authenticated principal and current time.
  - Returns 201 with `UserAccountDetails` and publishes `prison-users.user.created` after the transaction commits. Returns 400 (`UserAlreadyExistsException`) if the username already exists, or 404 if the `localAdminGroup` caseload does not exist.
  - No per-user lock is used. Instead the account is inserted with `EntityManager.persist` (never `save`, which would merge over a concurrently created account) and flushed inside the service. A `user_account_pkey` violation from a concurrent request is translated to `UserAlreadyExistsException` (400). On H2 the constraint name differs, so the lost race surfaces as the generic 409.
- `POST /users/link-local-admin-account/{linkedUsername}` (`LocalAdminAccountService.linkLocalAdminAccount()`) requires `ROLE_CREATE_USER` and adds an admin account to the existing user who owns `linkedUsername`. Request validation (`data/account/CreateLinkedLocalAdminUserRequest.kt`) returns 400 for a blank or over-long username, or a `localAdminGroup` that is blank or not 3–6 characters long.
  - Both usernames are uppercased. The admin account is created like `POST /users/local-admin-account` (OPEN `ADMIN` account, `NWEB` and `CADM_I` caseloads, `user_caseload_administrators` row for `localAdminGroup`), using the same `persist` + flush handling for a concurrently created username.
  - Runs under the per-user lock taken on `linkedUsername`; the checks run inside the lock so concurrent requests cannot add two admin accounts. Returns 400 if the new username exists (`UserAlreadyExistsException`), the linked account is not `GENERAL` (`LinkedAccountNotGeneralException`), or the user already has an admin account of any status. Returns 404 if the linked account or `localAdminGroup` caseload does not exist.
  - Returns 201 with `UserDetails` and publishes `prison-users.user.linked.local.admin.account.created` (with the new admin username) after the transaction commits.
- `PUT /sync/user/{legacyStaffId}` in `resource/SyncResource.kt` is fully wired to `service/SyncService.kt` (update-only: returns 404 via `UserNotFoundException` if no user with that legacy staff id exists; otherwise transactional update + replace semantics for emails/accounts/roles/caseloads, with per-user locking via `SELECT ... FOR UPDATE` on the `users` row).
- `DELETE /sync/user/{legacyStaffId}` in `resource/SyncResource.kt` deletes a user and linked data.
- `POST /migrate/user` in `resource/MigrateResource.kt` (`service/MigrateService.kt`) is create-only: it requires `ROLE_PRISON_USERS_API__MIGRATION__RW`, takes the mandatory `legacyStaffId` in the body, does not use the sync lock, returns 400 if a user with that legacy staff id already exists or if any account username is already in use or repeated in the request (`UsernameAlreadyInUseException`), and returns 201 on success.
- Sync update (update + replace) logic lives in `service/PrisonUserWriteService.kt` (`updateUser`), which never creates users (users are created only via migration), which accepts the `PrisonUserRequest` interface implemented by both `PrisonUserSyncRequest` and `PrisonUserMigrationRequest`; callers handle locking.
- Migration does not use `PrisonUserWriteService`. `MigrateService` is strictly create-only: it validates up front (user/usernames new, all referenced caseloads exist as reference data — 404 otherwise, active caseload is an accessible caseload — 400 otherwise), then inserts the user, emails, accounts, roles, accessible caseloads and caseload administrator/member rows via `EntityManager.persist` (never merge/update/delete). Duplicate emails/roles/caseloads within a request are de-duplicated.
- Sync and migration always store email addresses in lower case (`withLowerCaseAddresses()` in `service/converters/FromPrisonUserRequest.kt`): request emails are lower-cased and de-duplicated case-insensitively before primary email detection. Stored emails are assumed to already be lower case, so sync matches them exactly.
- Response DTOs for reconciliation, sync and migration are in `data/reconciliation/` (e.g. `PrisonUserReconciliationResponse.kt`), `data/sync/` (e.g. `PrisonUserSyncRequest.kt`) and `data/migrate/` (e.g. `PrisonUserMigrationRequest.kt`). Nested request types shared by sync and migration (`NomisUserEmail`, `NomisUserAccount`, `NomisUserRole`, `NomisUserCaseload`, `NomisUserCaseloadAdministrator`, `NomisUserCaseloadMember`) are in `data/prisonuser/PrisonUserRequest.kt`. Converters include:
  - `User.toPrisonUserReconciliationResponse()` in `service/converters/FromUser.kt`;
  - `PrisonUserRequest.toUser()` and `addEmailsTo()` in `service/converters/FromPrisonUserRequest.kt`;
  - the nested `Nomis*` converters (`NomisUserAccount.toUserAccount()`, `NomisUserRole.toUserRole()`, `NomisUserCaseload.toUserAccessibleCaseload()`, `NomisUserCaseloadAdministrator.toUserCaseloadAdministrator()`, `NomisUserCaseloadMember.toUserCaseloadMember()`) in `service/converters/FromNomisUserModel.kt`;
  - the local admin request converters (`toUser()`, `toLocalAdminUserAccount()` for both create and link requests, `UserAccount.toUserCaseloadAdministrator()`) in `service/converters/FromCreateLocalAdminUserRequest.kt`.
- Schema lives in Flyway SQL under `src/main/resources/db/prison-users/` (base migrations) and `src/main/resources/db/prison-users_postgresql/` (PostgreSQL-specific migrations, e.g. partial indexes).

## Local run / build / test
- **Build tooling**: Kotlin, JVM 25; `build.gradle.kts` with `uk.gov.justice.hmpps.gradle-spring-boot` v11.1.2. `hmpps-kotlin-spring-boot-starter` and `hmpps-kotlin-spring-boot-starter-test` are 3.1.0. OpenAPI is `springdoc-openapi-starter-webmvc-ui` 3.2.0; test fixtures use `wiremock-standalone` 3.13.2 and `swagger-parser` 2.1.49.
- Build the jar: `./gradlew clean assemble`
- Build the Docker image locally by assembling first, copying `build/libs/*.jar` into the repository root, then running `docker build --build-arg GIT_REF=... --build-arg GIT_BRANCH=... --build-arg BUILD_NUMBER=... .`; the container expects `HMPPS_AUTH_URL` when started.
- Run the app + HMPPS Auth in Docker: `docker compose pull && docker compose up`
- Run only auth, then start the app from IntelliJ with profile `dev`: `docker compose pull && docker compose up --scale hmpps-prison-users-api=0`
- For a real local Postgres instead of in-memory H2, start `docker-compose-test.yml` and run with profile `local-postgres` (DB is on `localhost:5434`, credentials are in `src/main/resources/application-local-postgres.yml`).
- Run tests with `./gradlew test` after starting the database with `docker compose -f docker-compose-test.yml up -d`. The `test` profile group activates `dev` and then `local-postgres`, so integration tests run against PostgreSQL, not H2; CI's `gradle_verify` job in `.github/workflows/pipeline.yml` starts a matching `postgres:18` service. Integration tests use `@SpringBootTest` + `WebTestClient`, not MockMvc.
- Run a single test class: `./gradlew test --tests "uk.gov.justice.digital.hmpps.prisonusersapi.resource.UserResourceIntTest"`
- Run a single test method: `./gradlew test --tests "uk.gov.justice.digital.hmpps.prisonusersapi.resource.UserResourceIntTest.should return 404 when user not found"`
- Gradle may report cached test results when inputs are unchanged; add `--rerun` to force tests to execute.
- Ktlint Gradle tasks are not used in this repository. Do not run `ktlintCheck`, `ktlintFormat`, or any other ktlint Gradle task.

## Project-specific conventions
- Every API method is expected to carry explicit `@PreAuthorize`; `src/test/kotlin/.../integration/ResourceSecurityTest.kt` fails if an endpoint is missing it (except allowlisted endpoints such as `GET /reference-data/caseloads` which needs any valid token but no role, returns non-sensitive reference data and is documented with the role-neutral `bearer-jwt` OpenAPI scheme (also the global default), and Swagger/error paths).
- OpenAPI annotations are kept directly on controller methods and DTOs (`resource/*.kt`, `data/**/*.kt`). Swagger/OpenAPI is enabled in `dev` and `test`, disabled in base `application.yml`.
- Error responses are centralized in `config/PrisonUsersApiExceptionHandler.kt`; prefer throwing the named service exceptions already used there (e.g., `UserNotFoundException`, `CaseloadNotFoundException`, `ActiveCaseloadNotInUserAccessibleCaseloadsException`, `UserAlreadyExistsException`) rather than returning ad hoc `ResponseEntity` errors. These map to specific HTTP status codes: 404 for not found, 409 for conflicts/lock failures, 400 for validation/state violations.
- Mapping logic belongs in `service/converters/`, not controllers. Example: `FromUserAccount.kt` title-cases names and strips DPS caseloads when `removeDpsCaseload = true`. For endpoints returning detailed response objects (e.g., `PrisonUserReconciliationResponse`), converters are extension functions on domain entities (e.g., `User.toPrisonUserReconciliationResponse()` in `FromUser.kt`). Email selection during sync is delegated to `PrimaryEmailDetector.getPrimaryEmail()`, which prioritizes `@justice.gov.uk` addresses.
- Prison/caseload name formatting goes through `service/converters/PrisonNameFormat.kt` (`capitalizeLeavingAbbreviations()`), which keeps abbreviations such as `HMP`, `YOI`, and `VCC` uppercase when title-casing names.
- `AccountStatusConverter` in `jpa/` is `@Converter(autoApply = true)` and persists `AccountStatus.desc`; keep enum descriptions aligned with the stored database values.
- `UserStatusConverter` persists the `UserStatus` enum name, not its human-readable description; keep enum names aligned with stored values and sync/reconciliation payloads.
- User services are split by resource: `UserQueryService` (`UserResource`, class-level `@Transactional(readOnly = true)`), `UserAccountManagementService` (`UserManagementResource`), `UserCaseloadService` (`UserCaseloadManagementResource`) and `LocalAdminAccountService` (`UserAccountResource`). Per-user locked writes go through `UserAccountLocker.withLockedUserAccount()`, which is `Propagation.MANDATORY` so it always joins the calling service's transaction. Service exceptions live in `service/Exceptions.kt`.
- Reads are explicitly `@Transactional(readOnly = true)` in services (`service/UserQueryService.kt`, `service/ReconciliationService.kt`); writes keep transactions at service level. `SyncService.kt` uses `TransactionTemplate` for fine-grained control, while the other user services use `@Transactional`.
- JPA entity graphs control loading and are declared as `@NamedEntityGraph` annotations (`jpa/UserAccount.kt`). Multiple graphs exist for different access patterns:
  - `UserAccount.withCaseloads`: used by `UserAccountRepository.findAllByUserUserId()` for full caseload details
  - `UserAccount.withUserAndActiveCaseload`: used by `UserAccountRepository.findWithUserAndActiveCaseloadByUsername()` and its batch variant for basic user lookups
  - `UserAccount.withUserActiveCaseloadUserRoleCodes`: used by `UserAccountRepository.findWithUserAndActiveCaseloadAndUserRoleCodesByUsername()` for user details with role codes
  - `UserAccountRepository.findById()` references `UserAccount.caseloads`, but that named graph is not declared on the entity; do not assume its accessible-caseload collection is initialized outside a transaction. Use `findAllByUserUserId()` when full caseload details are needed.
  Preserve or update the graph when adding fields that must be eagerly available to converters.
- Service-level unit tests (e.g. `service/EventPublishServiceTest.kt`) are plain JUnit 5 tests with `org.mockito.kotlin` mocks and a fixed `Clock`; no Spring context or database is needed.
- Tests build data through `integration/helper/EntityDataLoader.kt` (`DataBuilder`) and authenticate with `JwtAuthorisationHelper` via `IntegrationTestBase.setAuthorisation()`.
- `IntegrationTestBase` imports `config/TestConfig.kt`, which supplies a fixed UTC clock to application services. Assert application-generated timestamps against `TestConfig.FIXED_TIME`; framework-generated timestamps such as build metadata and Envers revisions use their own clocks.
- Domain-event integration tests use `SqsIntegrationTestBase` and LocalStack; its test queue subscribes using the event prefixes in `src/test/resources/application-test.yml`. Add a matching prefix when testing a new event type.
- Existing tests prefer nested classes per endpoint/scenario and assert both auth behaviour and payload shape (`resource/UserResourceIntTest.kt`).

## Configuration and integrations
- Auth is HMPPS Auth as an OAuth2 resource server; JWT keys come from `${hmpps-auth.url}/.well-known/jwks.json` (`src/main/resources/application.yml`).
- `dev` uses in-memory H2 with Flyway (`application-dev.yml`) for the default local development setup; `local-postgres` overrides it with PostgreSQL; deployed environments use PostgreSQL with datasource values injected from Kubernetes secrets (`helm_deploy/hmpps-prison-users-api/values.yaml`).
- `application.yml` enables graceful shutdown and health probes; Spring Boot management endpoints are exposed at `/`, with `/health` and `/info` available for readiness/liveness and diagnostics.
- The per-user sync lock is a pessimistic row lock (`SELECT ... FOR UPDATE`) on the `users` row, taken via `UsersRepository.lockByLegacyStaffId()` (implemented in `jpa/repository/UserLockRepository.kt`) inside the service transaction before any other entity for that user is read. Concurrent writers wait for the holder's transaction to commit or roll back, for at most `sync.lock.timeout-ms` (default 5000, 1000 in tests); Hibernate applies this via the `jakarta.persistence.lock.timeout` hint, which becomes `SET LOCAL lock_timeout` on PostgreSQL. The lock is released automatically if the connection is lost. Lock timeouts and deadlocks surface as `PessimisticLockingFailureException` and map to 409 "Conflict: Unable to acquire user lock". Migration does not lock because it only creates new users.
- `EventPublishService` publishes management events to the `domainevents` SNS topic through `SnsService`; publication failures are logged and do not fail the request.
- `springdoc-openapi-starter-webmvc-ui` 3.2.0 is used for API documentation; when updating, check compatibility with test utilities like `swagger-parser` 2.1.49.
- Deployment config is Helm-based under `helm_deploy/`; env-specific overrides (for example dev auth URL and Swagger enablement) are in `values-*.yaml`.
- For broader HMPPS Kotlin conventions, see the "Common Kotlin patterns" section in `README.md` and the linked tech docs; the project is community managed via `#kotlin-dev`.
- If you add endpoints, remember there are tests asserting security coverage and OpenAPI availability/validity (`integration/ResourceSecurityTest.kt`, `integration/OpenApiDocsTest.kt`).

## Dependency injection

Prefer constructor injection over field injection in Spring components, including test classes.

- In production code, declare dependencies as constructor parameters (e.g. `private val fooRepository: FooRepository`) rather than using `@Autowired` on a field.
- In integration test classes, pass `@Autowired` repositories/beans as primary constructor parameters instead of using `@Autowired` on a `lateinit var` field.

## Tests

Prefer `@BeforeAll`/`@AfterAll` over `@BeforeEach`/`@AfterEach` where possible in nested integration test classes.

- Use `@TestInstance(TestInstance.Lifecycle.PER_CLASS)` on the nested test class so that `@BeforeAll`/`@AfterAll` can be non-static (instance) methods.
- Build shared fixture data once in `@BeforeAll` and clean it up once in `@AfterAll`, rather than rebuilding it before every test, when the fixture is not mutated in a way that would leak between tests.
- When copying or adapting an integration test, preserve the full nested test structure, including `Security`, `Validation`, and `HappyPath` scenarios for each endpoint.
- Place each `@AfterAll` method immediately after the corresponding `@BeforeAll` setup method.
- OAuth2 propagation tests must verify the exact WireMock header value with `equalTo("Bearer ABCDE")`; do not weaken this assertion to a regex or non-empty-header matcher.

## Linting

Do not run `ktlintCheck` (or any ktlint gradle task) in this repository. Skip ktlint validation entirely.
