# Developer Synchronization and Implementation Status

- **Project:** US Commercial Banking Administration and Entitlement Management System
- **Last Updated:** 10 December 2026
- **Release:** 1.0 — Core Administration Modules
- **Architecture:** Modular Monolith
- **Development Team:** Developer 1 and Developer 2
- **Current Status:** D2.3 and UIT integrated into dev. Developer 1 P5 implementation and local regression completed with 1,444 passing tests. P5 final review, CI and merge pending. Section 18 contains the latest verified status.
---

## 1. Project Development Scope

The current release focuses on:

- Bank Administration.
- Company registration and administration.
- Company user management.
- Account product and service catalog management.
- Account inventory and company account linking.
- Bank-controlled service provisioning.
- Company user entitlements.
- Monetary-limit configuration.
- Authentication, MFA and session management.
- Shared security, audit and API infrastructure.

Payment execution, ACH processing and wire transfer processing are outside the current release scope.

All development must follow the approved SRS, HLD, LLD, ER diagram, API specifications and Backend Developer Guidelines.

---

## 2. Developer 1 — Bank Administration and Shared Security

### 2.1 Responsibilities

- Shared application foundation.
- Identity provider integration.
- Keycloak configuration.
- Authentication and MFA.
- JWT validation.
- Shared Spring Security configuration.
- Bank profile management.
- Bank administrator management.
- Banking product and account-type management.
- Bank-side company registration and maintenance.
- Bank account inventory and company account linking.
- Service catalog management.
- Service provisioning and eligibility.
- Shared infrastructure in coordination with Developer 2.

### 2.2 Current Git Information

| Parameter | Last verified status (8 December 2026) |
|---|---|
| Developer 1 last known remote feature branch | `origin/feature/security` — `d7eac0b` |
| Shared integration branch | `origin/dev` — `8c00864` |
| Bank administration and account product integration | PR #8, merge `88e75db` |
| Account product implementation commit | `22591e2` |
| Documentation/synchronization commit | `a056d2d` |
| Developer 1 current local HEAD, working tree and stash | Not reverified; request confirmation from Developer 1 |

The previous P4 working-tree and stash records (7 December) are historical, not current Git status. Preserve any remaining backup stash until its owner confirms it is no longer needed.

### 2.3 Previously Integrated Development

The following foundation functionality has been implemented and integrated:

- Spring Boot application foundation.
- PostgreSQL database configuration.
- Flyway migration baseline.
- Shared database constraints and role catalog.
- Keycloak bank-staff and company realms.
- Authorization Code Flow with PKCE for development testing.
- Password and OTP-based MFA.
- Trusted JWT issuer validation.
- JWT signature and expiration validation.
- JWT audience validation.
- Mandatory MFA evidence validation.
- Stateless Spring Security configuration.
- Deny-by-default authorization.

Developer 1's initial security implementation was integrated into dev through Pull Request #3.

Relevant commits:

| Commit | Description |
|---|---|
| 16f92f3 | Multi-issuer JWT authentication and MFA validation |
| d8c2cfe | Security branch database baseline integration |
| 8025640 | Merge of Pull Request #3 |

### 2.4 Current Implementation Progress

| Functionality | Requirement | Status |
|---|---|---|
| Bank staff authentication | FR-001 | Implemented and integrated |
| Bank profile retrieval | FR-002 | Implemented; API alignment pending |
| Bank profile maintenance | FR-002 | Pending |
| Company registration | FR-003 | Implemented; API alignment pending |
| Company maintenance | FR-004 | Implemented; API alignment pending |
| Company listing and detail retrieval | FR-003, FR-004 | Pending |
| Account product listing | FR-002 | Implemented and tested |
| Account product creation | FR-002 | Implemented and tested |
| Account product maintenance | FR-002 | Implemented and tested |
| Account product retirement | FR-002 | Implemented and tested |
| Existing account linking | FR-005 | Pending |
| Service catalog management | As specified in SRS | Pending |
| Service provisioning and eligibility | As specified in SRS | Pending |
| Tenant isolation | FR-036 | Implemented for current operations |
| Optimistic locking | FR-037 | Implemented for Account Product Catalog |
| Transactional audit logging | FR-038 | Implemented for Account Product Catalog |
| Secure logout | FR-040 | Bank Staff live HTTP verification passed |
| Session timeout enforcement | FR-040 | Integrated implementation; final verification pending |
| Retry safety and idempotency | FR-041 | Implemented for Account Product creation |

Implementation status does not imply that all acceptance criteria for the corresponding requirement have been completed.

### 2.5 Current Development Task

**Task:** P4 — Account Product Catalog Implementation

**Current phase:** P4 integrated through PR #8; remaining acceptance checks and next assigned task require Developer 1 confirmation.

**Requirement mapping:**

- FR-002 — Bank profile and catalog authority.
- BR-002 — Bank profile and catalog business rules.
- AT-002 — Bank profile and catalog acceptance criteria.
- FR-036 — Tenant isolation.
- FR-037 — Concurrent updates.
- FR-038 — Audit integrity.
- FR-041 — Retry safety.
- Architecture API A02 — Bank profile and product catalog.

The Account Product Catalog establishes the approved account-type definitions required by future account inventory and linking operations.

FR-005 existing account linking remains a separate requirement and must not be marked completed.

### 2.6 Account Product Catalog Implementation

Implemented functionality:

- Bank-scoped account product listing.
- Cursor-based pagination.
- Account product status filtering.
- Account product creation.
- Account product display-name maintenance.
- Account product retirement.
- Immutable product identity and product code.
- Approved account product families.
- Duplicate product prevention.
- Idempotent account product creation.
- Optimistic locking.
- ETag and If-Match handling.
- Transactional audit logging.
- Bank administrator authorization.
- Bank-level data isolation.
- Shared API response and error contracts.

Supported account product families:

- DDA.
- SAVINGS.
- MMDA.

Supported account product statuses:

- ACTIVE.
- RETIRED.

Retirement is a one-way lifecycle transition. Retired products must not be reactivated through the implemented maintenance operation.

Historical account relationships must be preserved.

### 2.7 Implemented Account Product APIs

| Method | Endpoint | Purpose |
|---|---|---|
| GET | /api/v1/bank/account-types | List account products |
| POST | /api/v1/bank/account-types | Create an account product |
| PATCH | /api/v1/bank/account-types/{type} | Rename or retire an account product |

All endpoints require:

- Valid JWT authentication.
- Mandatory MFA evidence.
- Valid session status.
- Bank Staff issuer.
- Active local Bank Admin authority.
- Correct bank scope.

Account product creation uses an Idempotency-Key header.

Account product maintenance uses an If-Match header containing the expected resource version.

### 2.8 Existing Bank Administration APIs

| Method | Current Endpoint | Purpose |
|---|---|---|
| GET | /api/bank/profile | Retrieve bank profile |
| POST | /api/bank/companies | Register a company |
| PUT | /api/bank/companies/{id} | Maintain company details |

These earlier endpoints remain functional implementation components but require alignment with the approved architecture.

Known API contract gaps:

- Legacy endpoints do not use the /api/v1 prefix.
- Company maintenance uses PUT instead of the specified PATCH method.
- Existing responses do not consistently use the shared success envelope.
- Some exception responses do not use the shared error envelope.
- Company maintenance requires alignment with the shared If-Match contract.
- Bank profile maintenance is not yet exposed.
- Company listing and detail retrieval are not yet exposed.

These gaps must be addressed through a separately approved API alignment task.

Do not silently introduce breaking API changes.

---

## 3. Developer 1 — Implementation Change Inventory

Historical P4 implementation inventory retained for handover. It is not a current unstaged/staged file list.

### 3.1 Account Product Application Layer

- AccountTypeApplicationService.java
- AccountTypeCreateCommand.java
- AccountTypeCreationService.java
- AccountTypeMaintenanceService.java
- AccountTypeCursor.java
- AccountTypeNotFoundException.java
- DuplicateAccountTypeException.java
- InvalidAccountTypeCommandException.java
- InvalidAccountTypeQueryException.java

Purpose:

Implement account product use cases, command validation, pagination, authorization coordination and business exception handling.

### 3.2 Account Product Domain Layer

- AccountType.java
- AccountTypeFamily.java
- AccountTypeStatus.java
- AccountProductPolicy.java
- AccountProductTransitionException.java

Purpose:

Represent account product identity, supported families, lifecycle state and product transition rules.

### 3.3 Account Product Persistence Layer

- AccountTypeRepository.java

Purpose:

Provide bank-scoped account product queries and persistence operations.

### 3.4 Account Product Web Layer

- AccountTypeController.java
- AccountTypeErrors.java
- InvalidIdempotencyKeyException.java
- AccountTypeCreateRequest.java
- AccountTypeUpdateRequest.java
- AccountTypeResponse.java
- AccountTypeListResponse.java

Purpose:

Expose REST APIs, validate requests, enforce HTTP header conventions and translate application errors into standard API responses.

### 3.5 Bank Administration Module

Application layer:

- BankActor.java
- BankActorWriteAuthority.java
- BankScopePolicy.java
- BankProfileApplicationService.java
- CompanyRegistrationService.java
- CompanyMaintenanceService.java
- CompanyNotFoundException.java
- DuplicateCompanyException.java
- UnauthorizedBankAdminException.java

Domain layer:

- Bank.java
- BankAdmin.java
- Company.java
- CompanyAddress.java

Persistence layer:

- BankAdminRepository.java
- BankRepository.java
- CompanyRepository.java

Web layer:

- BankAdministrationController.java
- BankAdministrationErrors.java
- BankProfileResponse.java
- CompanyRegistrationRequest.java
- CompanyRegistrationResponse.java
- CompanyMaintenanceRequest.java
- CompanyMaintenanceResponse.java

### 3.6 Shared Audit Infrastructure

- AuditPort.java
- AuditWriter.java
- AuditLogRepository.java
- AccountTypeCreatedAudit.java
- AccountTypeMaintainedAudit.java

Purpose:

- Record successful business mutations.
- Capture actor and resource references.
- Preserve before and after state.
- Record business justification.
- Preserve request correlation identifiers.
- Persist audit records within the business transaction.

### 3.7 Shared Idempotency Infrastructure

- CommandDigests.java
- CommandReceipt.java
- CommandReceiptRepository.java
- CommandResult.java
- CommandScope.java
- CommandTransactionLock.java
- IdempotencyConflictException.java
- IdempotencyService.java

Purpose:

- Identify duplicate command submissions.
- Prevent duplicate successful resource creation.
- Validate idempotency-key reuse.
- Scope command receipts to the appropriate actor and tenant.
- Store request digests instead of raw command keys.
- Preserve transactional consistency between business operations and command receipts.

### 3.8 Shared Web Infrastructure

- ApiErrorCode.java
- ApiErrorResponse.java
- ApiResponse.java
- ResourceVersionHeaders.java

Purpose:

- Standard API success responses.
- Standard pagination metadata.
- Standard API error responses.
- Safe field-level validation errors.
- Strong ETag formatting.
- Strict If-Match parsing.
- Correlation ID preservation.

### 3.9 Shared Security Changes

- FoundationSecurity.java

Changes include:

- Bank Staff issuer-specific route authorization.
- Preservation of trusted issuer validation.
- Preservation of JWT and MFA validation.
- Preservation of session status verification.
- Preservation of secure logout.
- Preservation of shared authentication failure handling.
- Authorization of implemented Account Product endpoints.
- Deny-by-default handling of unrecognized endpoints.

Application services remain responsible for local administrator authority and bank scope verification.

Realm membership alone does not authorize banking operations.

### 3.10 Configuration and Build Changes

- pom.xml
- compose.integration.yaml
- dev/init-integration.sh
- application-integration.properties
- application-test.properties

Additional test dependencies support:

- Spring MVC testing.
- Spring Security testing.
- Spring Data JPA testing.
- PostgreSQL-backed isolated tests using Flyway-managed schemas.

PostgreSQL-specific behavior is verified separately using the real PostgreSQL integration environment.

### 3.11 Removed Placeholder Files

- account/package-info.java
- bank/package-info.java
- security/package-info.java

These removals were recorded in the historical P4 change set. Current Git status must be verified before any further staging.

### 3.12 Historical Untracked Files Requiring Separate Review

- Dockerfile
- .dockerignore
- docs/DEVELOPER_SYNC.md
- docs/HANDOVER.md
- docs/PROJECT_CONTEXT.md
- Project SRS, architecture and ER diagram copies.

Do not automatically include unrelated files in the implementation commit.

The final authoritative file inventory must be obtained from Git after documentation and staging are completed.

---

## 4. Shared Security and Session Management

### 4.1 Integrated Session Management

Developer 2's session-management implementation has been integrated into dev through Pull Request #4.

| Commit | Description |
|---|---|
| adf5eb9 | Session revocation, secure logout and shared error handling |
| 28b0a7c | Merge of Pull Request #4 |

The integrated baseline also includes Redis-backed session lifecycle and Keycloak event integration (PR #7, `0a30e36`, implementation `da3dfcc`), followed by Bank Administration/P4 (PR #8) and D2.2 (PR #9).

### 4.2 Authentication and Authorization Sequence

1. The user authenticates through the configured identity provider.
2. Password and OTP verification are performed.
3. The identity provider issues an access token.
4. Spring Security validates the token signature.
5. The trusted issuer is verified.
6. The audience and expiration are verified.
7. Mandatory MFA evidence is validated.
8. SessionAwareAuthenticationManager verifies session validity.
9. Route-level authorization is performed.
10. Application-level authority and tenant scope are verified.
11. The requested business operation is executed.

A cryptographically valid JWT alone must not grant access if its associated session is revoked or the user's operational authority has been withdrawn.

### 4.3 Secure Logout API

`DELETE /api/v1/auth/session`

The endpoint is available to authenticated users from both trusted identity realms.

Expected behavior:

- Successful logout returns HTTP 204.
- The terminated session must no longer authorize protected operations.
- Reuse of the original revoked credential returns HTTP 401.
- A new successful MFA login creates a distinct session.

### 4.4 Keycloak Session-Management Configuration

Client:

`banking-session-management`

Bank Staff realm local development configuration requires the following service-account role:

`realm-management → manage-users`

The permission was assigned during live verification after the initial logout operation returned HTTP 503.

Subsequent live responses were:

- Protected API access: HTTP 200.
- Secure logout: HTTP 204.
- Post-logout API access: HTTP 401.

The replay result must be interpreted using the original unexpired access token with automatic refresh disabled.

Do not assign realm-admin or administrative permissions to ordinary banking users.

The manage-users permission is broader than session termination alone. Production least-privilege review remains mandatory.

Company realm logout and rejection of the original token on company GET/PATCH routes were subsequently reported successful during D2.3; wider session-boundary and fresh-login checks remain outstanding.

### 4.5 Identity Provider Environment Variables

Bank Staff realm:

- BANK_STAFF_SESSION_MANAGEMENT_CLIENT_SECRET
- BANK_STAFF_INTROSPECTION_CLIENT_SECRET

Company realm:

- COMPANY_SESSION_MANAGEMENT_CLIENT_SECRET
- COMPANY_INTROSPECTION_CLIENT_SECRET

Actual credentials must remain outside source control.

### 4.6 Outstanding Security Verification

| Security Requirement | Status |
|---|---|
| Bank Staff secure logout | Live HTTP responses verified |
| Post-logout credential rejection | HTTP 401 observed |
| Fresh MFA login creates a distinct session | Pending final live verification |
| Company realm secure logout | D2.3 logout and old-token rejection reported successful |
| Maximum 15-minute idle timeout | Final boundary verification pending |
| Maximum 8-hour absolute timeout | Final boundary verification pending |
| Immediate suspension-based access withdrawal | Final verification pending |
| Identity provider outage handling | Final verification pending |
| Production least-privilege configuration | Pending review |
| Shared error contract compatibility | Reviewed; automated regression passed |

Requirement references:

- FR-040.
- BR-040.
- AT-040.
- NFR-001.
- NFR-002.
- NFR-003.
- NFR-004.

---

## 5. Database and Environment Synchronization

### 5.1 Development Database

| Configuration | Value |
|---|---|
| Database engine | PostgreSQL 18.7 |
| Host | 127.0.0.1 |
| Port | 5433 |
| Database | banking_dev |
| Migration user | banking_owner |
| Runtime user | banking_app |

### 5.2 Integration Databases

Current repository contains two integration Compose definitions, both binding PostgreSQL to `127.0.0.1:5434`. They must not be started simultaneously on that host port.

| Configuration | Legacy Developer 1 | Combined/Developer 2 |
|---|---|---|
| Compose | `compose.integration.yaml` | `compose.it.yaml` |
| Initialization | `dev/init-integration.sh` | `dev/init-it.sh` |
| Logical databases | `banking_test` | `banking_shared_test`, `d21_users_test`, `d22_users_test` |
| Test configuration | `application-integration.properties`; `IT_DB_*` | `application-test.properties`; `TEST_DB_*`, `D21_TEST_DB_*`, `D22_TEST_DB_*` |
| PostgreSQL users | `banking_owner`, `banking_app` | `banking_owner`, `banking_app` |

Retain separate logical test databases where needed for fixture isolation. A single integration PostgreSQL container provisioning all required databases is the proposed joint infrastructure task, not yet implemented.

Development PostgreSQL remains separate on port 5433. Never point integration tests at `banking_dev`.

Local Redis uses `compose.redis.yaml`, port 6379, logical database 0 for application sessions and database 1 for integration tests. Older Developer 1/shared test defaults use port 6380; the D2.2/D2.3 Redis integration class hardcodes 6379. Standardize these settings jointly; no additional local Redis container is required for this proposal.

### 5.3 Database Safety Configuration

- Hibernate ddl-auto is set to validate.
- Flyway migrations are enabled.
- Flyway migration validation is enabled.
- Flyway clean is disabled.
- Out-of-order migrations are disabled.
- Additional SQL initialization is disabled.
- JDBC timezone is UTC.
- Open Session in View is disabled.
- Database passwords are externalized.

Integration tests must never run against banking_dev.

The integration identity-provider configuration currently points to local development Keycloak URLs and uses test client-secret placeholders. Confirm that external identity-provider operations are mocked or otherwise isolated before considering the integration environment fully isolated.

### 5.4 Database Migration Status

Existing baseline:

- V1__commercial_banking_schema.sql
- V2__seed_fixed_role_permission_catalog.sql

No additional Flyway migration was introduced by the current Account Product Catalog change set.

The current implementation uses the existing approved schema.

Any future schema changes must be coordinated between both developers before implementation.

---

## 6. Testing and Verification Status

### 6.1 Verified Automated Test Results

Historical Developer 1 verification date: 7 December 2026. For the latest Developer 2 and combined regression evidence, see sections 7 and 16.

| Test Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Maven regression suite | 373 | 0 | 0 | 0 |
| PostgreSQL integration suite | 38 | 0 | 0 | 0 |
| Total | 411 | 0 | 0 | 0 |

Both reported test executions passed.

The Maven regression build completed successfully in 32.692 seconds and produced the Spring Boot application JAR.

### 6.2 PostgreSQL Integration Tests

| Test Class | Tests | Result |
|---|---:|---|
| AccountTypeCreationServiceIT | 11 | Passed |
| AccountTypeMaintenanceServiceIT | 6 | Passed |
| AuditWriterIT | 3 | Passed |
| CompanyPersistenceIT | 13 | Passed |
| IdempotencyServiceIT | 4 | Passed |
| PostgreSqlSchemaIT | 1 | Passed |
| Total | 38 | Passed |

All integration tests reported zero failures, errors and skipped tests.

### 6.3 Live Account Product API Verification

| Scenario | Expected Result | Reported Result |
|---|---|---|
| List account products | HTTP 200 | Passed |
| Create account product | HTTP 201 | Passed |
| Identical idempotent replay | Same resource ID | Passed |
| Modified request with reused key | HTTP 409 | Passed |
| Valid product maintenance | HTTP 200 | Passed |
| Stale If-Match | HTTP 412 | Passed |
| Missing If-Match | HTTP 428 | Passed |
| Malformed If-Match | HTTP 400 | Passed |
| Product retirement | HTTP 200 | Passed |
| Retired product reactivation | HTTP 409 | Passed |
| Product status filtering | Correct filtered results | User-confirmed |
| Missing access token | HTTP 401 | Passed |
| Invalid access token | HTTP 401 | Passed |
| Expired access token | HTTP 401 | User-confirmed |
| Cross-realm access | HTTP 403 with valid Company token | Final evidence review pending |
| Unauthorized Bank Staff access | HTTP 403 | Observed; token identity confirmation pending |
| Secure logout | HTTP 204 | Passed |
| Post-logout access | HTTP 401 | Observed; unexpired original-token condition must hold |

### 6.4 Live Database Verification

The live Account Product test produced:

- One account_type record.
- Four successful mutation audit records.
- One command_receipt record.
- Final account product status: RETIRED.
- Final account product version: 4.
- Preserved product identity across maintenance operations.
- Before and after audit snapshots.
- Correlation identifiers associated with successful mutations.
- Command key and body digests of 32 bytes each.

The duplicate replay did not create an additional account product record or command receipt.

### 6.5 Remaining Verification

- Successful-response ETag headers.
- Live verification of existing account-link preservation.
- Prevention of new account usage involving retired products when the dependent linking functionality is implemented.
- Complete session timeout boundary testing.
- Fresh MFA authentication after logout.
- Wider company realm session lifecycle verification (logout and old-token rejection reported successful during D2.3).
- Integration-test identity-provider isolation.
- Complete source-level review of the pending implementation.
- Shared component compatibility review with Developer 2.

---

## 7. Developer 2 — Company Management and Entitlements

### 7.1 Responsibilities

- Company Administration.
- Company user management.
- User invitation and enrollment.
- User lifecycle management.
- Company-scoped authorization.
- Account assignments.
- User-level service permissions.
- Entitlement management.
- User monetary-limit configuration.
- Company-side service and account access controls.
- Shared security components assigned through coordination.

### 7.2 Development Branch and Git Status

| Parameter | Last verified status |
|---|---|
| Active branch | `feature/company-management` |
| Local HEAD / local dev / origin/dev | `8c00864` (merge PR #9) |
| Remote feature branch | `477ce93` (D2.2 implementation) |
| Divergence from origin/dev | 0 behind / 0 ahead at last fetch, 8 December 2026 |
| D2.3 | Local changes; commit, push and PR pending |

The one extra commit relative to the remote feature branch was the D2.2 merge commit, not a D2.3 commit. Recheck Git after the final local changes before staging.

### 7.3 Company User Management Progress

| Task | Status |
|---|---|
| D2.1 — Company User Listing | Implemented and integrated; two PostgreSQL tests reported passed |
| D2.2 — Company User Creation and Detail | Integrated through PR #9; production audit and command receipt integration included |
| D2.3 — Company User Profile Maintenance | Implemented locally; final Maven regression reported 724 tests; review/CI/merge pending |
| Invitation enrollment and lifecycle transitions | Further implementation and verification pending |
| Account assignments, entitlements and monetary limits | Pending; outside D2.3 scope |

D2.3 implements A11 contact profile maintenance via `PATCH /api/v1/company/users/{id}`. Only `firstName`, `lastName` and `phone` may change. ACTIVE and INVITED members are eligible; suspended/deactivated members are rejected. The company administrator is authorized through database-backed tenant and role checks. Mandatory resource-specific strong ETag/If-Match and Hibernate `@Version` protect concurrent changes. Identity, lifecycle and epoch are unchanged; audit records contain changed-field indicators rather than contact values. PostgreSQL update and audit commit together; a failed session activity check rolls them back, but Redis is not part of the PostgreSQL transaction. No new migrations or dependencies were introduced.

### 7.4 Shared Infrastructure Changes and Review

- Shared audit: `ProfileAudit`, `AuditPort`, `AuditWriter`, `AuditLogRepository`.
- Company application/web/persistence: `ProfilePatch`, `ProfileService`, `ProfileController`, `CompanyUserEntity`, `CompanyUserRepository`, `CompanyUserListErrors`.
- Shared security: `FoundationSecurity` gates PATCH by company realm and default-disabled feature flag; application-level authority remains mandatory.
- Concurrent administrator self-edit reproduced a PostgreSQL deadlock during Hibernate flush. `lockActiveMember()` was changed from `FOR SHARE` to `FOR NO KEY UPDATE`; targeted build reported successful. This serializes commands using the same administrator, including D2.2 creation, and requires joint review.
- Strict UTF-8 decoding added after review; malformed requests rejected rather than silently replacing bytes.
- Four isolated MVC tests were corrected to explicitly set `app.identity.events.enabled=false`: `AccountTypeControllerTest`, `AccountTypeErrorsHttpTest`, `BankAdministrationControllerTest`, `AccountTypeRouteSecurityTest`. Their existing business assertions remain intact; the change does not disable production session enforcement. Fifty targeted tests passed.
- D2.3 tests cover validation, service behavior, route security, feature flag, PostgreSQL version/audit/rollback/tenant isolation and concurrent self-edit. Existing Redis integration testing was separately enabled.

### 7.5 Latest Test Evidence and Outstanding Review

| Verification | Result |
|---|---|
| Initial configured regression | 721 tests: 658 passed, 1 failure, 60 errors, 2 skipped |
| Regression after credential, MVC configuration and fixture corrections | 721 tests, zero failures/errors/skips (8 December) |
| Concurrent administrator self-edit diagnostic | Deadlock reproduced; subsequent targeted build reported successful after lock correction |
| Final configured Maven regression | 724 tests, build success reported by Developer 2 |
| Separate Redis integration test | Explicitly enabled with `-Dd22.redis.it=true`; build success reported, exact executed count not supplied |
| GitHub CI and fresh-environment combined integration | Pending |

Live D2.3 verification reported: authorized PATCH, correct ETag and version increment with unchanged epoch, protected-field/invalid/no-op/stale/missing precondition rejection, cross-company rejection, bank realm rejection, unauthenticated rejection, primary-admin self-edit, post-logout old-token rejection and disabled-feature behavior. Ordinary active member live authorization remains deferred (no enrolled test user available).

Final local flag mapping to confirm in `application-dev.properties`:

```properties
app.company.profile-patch-enabled=${BANKING_COMPANY_PROFILE_PATCH_ENABLED:false}
```

The last supplied diff still showed a literal `false`. The hardcoded identity-events override was removed; the existing environment-driven security setting must be preserved. The latest post-review source was not independently rechecked from a new ZIP. Final staged review, Developer 1 approval and CI remain outstanding.

---

## 8. Shared Component Coordination

The following shared components require coordination between both developers.

| Component | Coordination Requirement |
|---|---|
| FoundationSecurity.java | Route authorization and session enforcement |
| ApiErrorCode.java | Standard HTTP error mappings |
| ApiErrorResponse.java | Shared error response compatibility |
| ApiResponse.java | Standard success response structure |
| ResourceVersionHeaders.java | ETag and If-Match conventions |
| AuditPort.java | Shared audit contracts and transaction boundaries |
| IdempotencyService.java | Shared command retry behavior |
| CommandReceipt.java | Receipt scoping and persistence rules |
| pom.xml | Dependency compatibility |
| Flyway migrations | Shared database integrity |
| Test configuration | Isolation and repeatable testing |
| Keycloak configuration | Realm, client and permission compatibility |

Developer 2 should inspect the shared infrastructure before introducing equivalent functionality.

Neither developer should maintain duplicate implementations of a shared capability without an approved architectural reason.

Existing Developer 2 session enforcement must be preserved when additional Bank Administration or Company Administration routes are authorized.

---

## 9. Shared Development Rules

1. Follow the approved SRS, HLD, LLD, ER diagram and Backend Developer Guidelines.
2. Respect developer ownership and module boundaries.
3. Communicate shared security, database and API changes.
4. Coordinate Flyway migrations.
5. Do not duplicate shared functionality.
6. Do not change approved API contracts without authorization.
7. Preserve existing working functionality.
8. Do not overwrite another developer's uncommitted changes.
9. Maintain bank-level and company-level data isolation.
10. Enforce authorization at application and resource boundaries.
11. Never bypass authentication, MFA or session validation.
12. Never commit credentials, access tokens or client secrets.
13. Use separate development and integration databases.
14. Support completed tasks with actual implementation and test evidence.
15. Use focused commits with meaningful messages.
16. Integrate feature branches through reviewed pull requests.
17. Do not push directly to protected branches.
18. Update project documentation after significant changes.
19. Preserve existing development stashes until integration is confirmed.
20. Keep payment execution outside the current release scope.

---

## 10. Git Branching and Integration Strategy

| Branch | Purpose |
|---|---|
| main | Release-ready code |
| dev | Shared integration branch |
| feature/security | Developer 1's current working branch |
| feature/company-management | Developer 2's working branch |

Development workflow:

1. Verify the active feature branch.
2. Inspect current Git status.
3. Implement the assigned task.
4. Execute relevant automated tests.
5. Perform live verification where applicable.
6. Review implementation and security changes.
7. Update implementation documentation.
8. Stage only approved files.
9. Create focused commits.
10. Push the feature branch.
11. Open a pull request targeting dev.
12. Obtain code review and successful CI results.
13. Merge after approval.

The main branch must receive reviewed release-ready changes only.

---

## 11. Developer 1 — Current Task Completion Checklist

| Task | Status |
|---|---|
| P4 — Account Product implementation | Integrated via PR #8 |
| P4.6G — Live API verification | Principal scenarios verified; remaining items recorded |
| P4.6H.1 — Maven regression testing | Historical result: 373 passed |
| P4.6H.2 — PostgreSQL integration testing | Historical result: 38 passed |
| P4.6H.3 — Final code and security review | Earlier record partially completed; remaining acceptance evidence to confirm |
| P4.6H.4 — Documentation | Verification and synchronization documentation present |
| P4.6H.5 — Git integration | PR #8 merged into dev |
| D2.3 shared component review | Pending Developer 1 review |
| Next Bank Administration task | Confirm with Developer 1; FR-005 remains pending |

Integration history is confirmed by the supplied Git graph; it does not prove every remaining P4 acceptance check has been executed.

## 12. Required Synchronization Information

Each developer must report the following after completing an assigned task:

- Developer name or identifier.
- Current branch.
- Current task ID.
- Applicable SRS requirement IDs.
- Architecture and API references.
- Last completed task.
- Files created.
- Files modified.
- Files deleted.
- Implemented business rules.
- Database schema changes.
- API contract changes.
- Shared security changes.
- Shared infrastructure changes.
- Dependencies on the other developer.
- Actual automated test results.
- Live API verification results.
- Known limitations.
- Remaining issues.
- Git commit information.
- Pull request status.
- Exact next implementation step.

Task status must use one of the approved values:

- COMPLETED AND VERIFIED
- IMPLEMENTED — TESTING PENDING
- PARTIALLY COMPLETED
- BLOCKED — CLARIFICATION REQUIRED

---

## 13. Known Issues and Technical Debt

| ID | Issue | Status |
|---|---|---|
| TD-001 | Legacy Bank Administration API versioning | Pending |
| TD-002 | Bank Administration response envelope alignment | Pending |
| TD-003 | Company maintenance HTTP method and If-Match alignment | Pending |
| TD-004 | Bank profile maintenance and company retrieval APIs | Pending |
| TD-005 | Keycloak production least-privilege permission design | Pending |
| TD-006 | Complete session timeout boundary verification | Pending |
| TD-007 | Company realm secure logout verification | D2.3 live logout and token replay reported passed; wider verification pending |
| TD-008 | Live verification of successful-response ETags | Pending |
| TD-009 | Existing account-link preservation verification | Pending |
| TD-010 | Integration-test isolation from development Keycloak | Pending |
| TD-011 | Complete pending source-level review | Pending |
| TD-012 | Developer 2 local implementation synchronization | Status updated; D2.3 review/merge pending |
| TD-013 | Duplicate PostgreSQL integration Compose definitions and credential conventions | Joint consolidation pending |
| TD-014 | Inconsistent Redis test ports and fixed recovery-gate fixture isolation | Joint consolidation pending |
| TD-015 | Maven `*IT.java` discovery, CI Redis provisioning and listener module verification | Joint consolidation pending |
| TD-016 | Same-administrator command serialization after D2.3 lock correction | Joint performance/concurrency review pending |
| TD-017 | D2.3 ordinary active member live authorization and final flag mapping | Pending |

These items must remain visible until resolved or formally deferred by the Technical Lead.

---

## 14. Supporting Project Documentation

Authoritative requirements and design:

- BACKEND_DEVELOPER_GUIDELINES.md
- US_Commercial_Banking_SRS.docx
- US_Commercial_Banking_Architecture_HLD_LLD (1).pdf
- Commercial_Banking_SRS_ER_Diagram.html

Development and synchronization documentation:

- docs/PROJECT_CONTEXT.md
- docs/DEVELOPER_SYNC.md
- docs/HANDOVER.md
- docs/security-local-setup.md
- docs/P4_ACCOUNT_PRODUCT_VERIFICATION.md

The SRS and approved architecture remain authoritative.

Development progress documents must not independently introduce new business requirements or override approved API contracts.

Documentation convention: use this shared synchronization file for GitHub handover. Detailed D2.2 and D2.3 development reports are intended to remain local per Developer 2's instruction. D2.2 report is already tracked in the PR #9 baseline; removing it from the current repository tree requires an explicit untracking change, which does not remove historical copies. Do not stage new detailed reports.

---

## 15. Next Implementation Steps

### Developer 1

1. Confirm current local branch/task and remaining P4 acceptance checks.
2. Review D2.3 shared audit, security, authorization locking and MVC test-isolation changes.
3. Review D2.3 pull request and CI before merging.
4. Coordinate the unified integration-testing foundation with Developer 2.
5. Continue the next approved Bank Administration task; existing account inventory/linking under FR-005 remains pending.

### Developer 2

1. Confirm the environment-variable feature flag mapping and verify final staged/unstaged changes.
2. Keep detailed development reports local; update this shared sync file.
3. Commit and push approved D2.3 implementation changes only after final verification; open a PR to dev.
4. Obtain Developer 1 review and CI evidence before merge.
5. Complete the joint unified testing task before starting D2.4, subject to joint approval.

### Joint task — Unified Integration Testing Foundation (proposed)

Suggested branch: `feature/unified-integration-testing`, created from synchronized dev after D2.3 integration. Do not mix this infrastructure refactor into D2.3.

| Work item | Proposed approach |
|---|---|
| PostgreSQL | One integration Compose definition/container; provision all four logical test databases (including legacy `banking_test`) with restricted runtime role and isolated fixtures. Retire duplicate configuration only after migration and fresh-volume verification. |
| Configuration | Standardize shared credentials, URLs and test profiles; preserve explicit disposable-database guards and adapt older aliases during migration. |
| Redis | Reuse existing local Redis server at 6379, DB 0 development and DB 1 tests; standardize configurable host/port/password/database. Use unique keys and reliable cleanup, including recovery gates; never flush development data. Disposable Redis for CI. |
| Maven | Configure Surefire/Failsafe discovery without double-running tests; required IT suites must not silently skip. Explicitly verify the Keycloak listener module. |
| CI | Provision test PostgreSQL and Redis, initialize legacy and current test fixtures, execute all configured tests, verify no unexpected skips, publish reports and clean up. Avoid globally disabling security coverage. |
| Developer workflow | Provide a shared PowerShell setup/verification script and documented equivalent for CI; validate independently on both developers' machines. |

Current root Maven configuration does not explicitly configure Failsafe for the 11 `*IT.java` classes found during the ZIP review. The latest 724-test configured regression is not evidence that all those suites ran. The Redis company session activity test uses a fixed recovery gate; review its cleanup before combining Redis suites. These are proposed changes, not implemented infrastructure.

---

## 16. Final Synchronization Summary

- PR #7: Redis-backed session lifecycle and Keycloak event integration merged (`0a30e36`).
- PR #8: Bank Administration and Account Product Catalog merged (`88e75db`).
- PR #9: D2.2 company member creation/detail and shared infrastructure merged (`8c00864`).
- D2.3 profile maintenance: local implementation and final 724-test build success reported, not yet merged.
- Historical Developer 1 verification: 373 Maven and 38 PostgreSQL tests passed (411 total as previously reported). Historical combined regression below is a separate run and must not be added to the 724-test count.
- Remaining: D2.3 final flag/staging/PR/CI, outstanding live security/acceptance checks, and joint PostgreSQL/Redis/Maven/CI consolidation.

**Final Status: PARTIALLY COMPLETED** — Release 1.0 remains under active development.

**Current Phase:** D2.3 final handover and integration; unified testing foundation proposed as next joint task.

Update this document whenever either developer completes a task, changes a shared component or integrates a pull request.

---

## Combined Integration Regression — 7 December 2026 (Historical Record)

### Integration Fixture Initialization

A fresh PostgreSQL integration database contains the schema and fixed role-permission catalog after Flyway V1 and V2 complete.

The account product, company persistence, audit and idempotency integration tests additionally require predefined synthetic business records.

A reusable fixture initialization script is available at:

`dev/seed-integration-fixtures.sql`

The script:

- Requires the `banking_test` database and `banking_owner` user.
- Requires empty fixture tables.
- Inserts 12 synthetic records across six tables.
- Accepts the bank-staff issuer through the `bank_staff_issuer` psql variable.
- Executes all insertions in one transaction.
- Does not modify production Flyway migrations.
- Must not be executed against development or production databases.

Execute the script after successful Flyway initialization and before running business integration tests.

The fixture issuer must match the application's integration-test issuer.

### Combined Regression Results

| Test suite | Tests passed |
|---|---:|
| Unit and controller regression | 617 |
| Redis integration | 68 |
| Developer 1 PostgreSQL integration | 38 |
| D2.1 PostgreSQL integration | 2 |
| D2.2 PostgreSQL integration | 14 |
| Total | 739 |

The additional 60-test security regression passed but is excluded from the total because it overlaps with the broader regression suite.

### Environment Isolation

- Development PostgreSQL: port 5433.
- Integration PostgreSQL: port 5434.
- Developer 1 and Developer 2 use separate PostgreSQL containers and volumes locally.
- Development Redis sessions use database 0.
- Redis integration tests explicitly select database 1.
- Only one integration PostgreSQL container may occupy port 5434 at a time.

### Remaining Development

At the time of this historical regression, D2.2 production audit and idempotency integration were pending. This was superseded by PR #9 (`8c00864`). Current D2.3 handover and joint infrastructure work are recorded in sections 7 and 15.

---

## 17. Unified Integration Testing Foundation

- **Date:** 9 December 2026
- **Implementation:** Developer 2
- **Branch:** feature/unified-integration-testing
- **Status:** COMPLETED AND VERIFIED - Local technical scope
- **Integration:** Final commit, CI, review and merge pending

This section supersedes earlier outdated D2.3 and unified testing
statuses. Previous sections are retained as historical records.

### 17.1 D2.3 Integration

- D2.2 merged through PR #9, commit 8c00864.
- D2.3 implementation commit: f31f5d7.
- D2.3 merged through PR #10, commit 50d5e1b.
- Unified testing branch created from the D2.3 merge.
- Profile maintenance remains disabled by default.

Feature flag:

```properties
app.company.profile-patch-enabled=${BANKING_COMPANY_PROFILE_PATCH_ENABLED:false}
```

### 17.2 Unified PostgreSQL Infrastructure

- PostgreSQL 18.7.
- Standard integration Compose file: compose.it.yaml.
- Initialization script: dev/init-it.sh.
- Integration port: 5434.
- Development port: 5433.
- Migration owner: banking_owner.
- Runtime user: banking_app.

Integration databases:

- banking_test
- banking_shared_test
- d21_users_test
- d22_users_test

All four databases were verified.
Restricted runtime privileges are preserved.
Existing Flyway V1 and V2 migrations remain unchanged.
Legacy integration containers and volumes remain preserved.

### 17.3 Unified Redis Infrastructure

- Redis 8.2.11-bookworm.
- Host: 127.0.0.1.
- Port: 6379.
- Development database: 0.
- Integration database: 1.
- Existing local Redis container reused.
- No additional local Redis instance created.
- Redis recovery-gate ownership and cleanup corrected.
- Developer-specific container selection supported.
- Integration tests must execute sequentially.

Never flush shared Redis databases or delete existing volumes.

### 17.4 Common Environment Variables

Required credentials:

- TEST_DB_OWNER_PASSWORD
- TEST_DB_PASSWORD
- REDIS_TEST_PASSWORD

Optional local Redis configuration:

- REDIS_TEST_CONTAINER
- REDIS_TEST_HOST
- REDIS_TEST_PORT

Default Redis container: commercial-banking-redis-redis-1.

Actual credentials must remain outside source control.
Existing PostgreSQL volumes retain their initialized passwords.
The .env.example file does not export PowerShell variables.

### 17.5 Spring and Maven Test Configuration

- Common integration-test-common.properties introduced.
- application-test.properties and
  application-integration.properties share configuration.
- Surefire 3.6.1 executes unit and isolated tests.
- Failsafe 3.6.1 executes integration tests.
- Required integration suites no longer silently skip.
- Five database-backed test classes renamed to IT conventions.
- Mockito explicitly configured as a Java agent in both modules.
- Test execution and report validation are mandatory.

### 17.6 Local Test Automation

Shared scripts:

- dev/set-test-env.ps1
- dev/start-test-infrastructure.ps1
- dev/prepare-test-databases.ps1
- dev/seed-integration-fixtures.sql
- dev/run-tests.ps1
- dev/validate-test-reports.ps1

Supported commands:

```powershell
.\dev\run-tests.ps1 -Mode Unit
.\dev\run-tests.ps1 -Mode Integration
.\dev\run-tests.ps1 -Mode All
```

Unit mode does not require running Docker containers.

Integration and All modes prepare PostgreSQL and Redis,
validate schema and fixtures, execute tests and validate reports.

The fixture script inserts required synthetic records only
when the fixture tables are empty and validates existing records.
Production Flyway migrations remain unchanged.

### 17.7 GitHub Actions CI

Workflow: .github/workflows/build.yml

Implemented:

- Java 21 configuration.
- Disposable PostgreSQL and Redis infrastructure.
- Fresh schema initialization and fixture preparation.
- All four integration database readiness checks.
- Runtime database privilege validation.
- Surefire and Failsafe execution.
- Independent Keycloak listener verification.
- Test report validation.
- Redis cleanup verification.
- Application and listener artifact publication.
- Disposable CI infrastructure cleanup.

Updated GitHub Actions:

- actions/checkout@v5
- actions/setup-java@v5
- actions/upload-artifact@v6

Last successful CI baseline:

- Commit: dcf9494
- Workflow run: 48303449308
- Tests passed: 905

Latest dependency and portability changes require a new CI run.

### 17.8 Dependency Security Maintenance

| Dependency | Previous | Updated |
|---|---|---|
| Tomcat modules | 11.0.27 | 11.0.29 |
| Hibernate ORM | 7.4.15.Final | 7.4.17.Final |
| PostgreSQL JDBC | 42.7.14 | 42.7.15 |
| Objenesis - both modules | 3.3 | 3.6 |
| Android JSON | Legacy version | Excluded |
| JSON-java | Absent | 20260814 |

Spring Boot remains at 4.2.0.
Java remains at 21.
Keycloak remains at 26.8.2.

JSON-java and Objenesis remain test-scoped.
Runtime dependency isolation and full local regression passed.

Review temporary version overrides when suitable Spring Boot
maintenance releases become available.

### 17.9 Keycloak Server Dependency Inspection

| Dependency | Maven version | Actual server image |
|---|---|---|
| Jackson Databind | 2.21.7 | 2.21.7 |
| Jackson CBOR | 2.20.1 | 2.21.7 |
| Commons Codec | 1.11 | 1.22.1 |
| Keycloak Common | 26.8.2 | 26.8.2 |
| OpenTelemetry API | 1.62.0 | 1.62.0 |

The server image was inspected without starting Keycloak.

Provider JAR inspection confirmed that the inspected
third-party packages and nested dependency JARs were absent.

Changing provided dependencies in the listener POM does not
automatically patch the deployed Keycloak server.

No manual server library replacement was performed.

### 17.10 Final Local Regression

Verification date: 9 December 2026.

| Suite | Reports | Tests | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|---:|
| Surefire | 71 | 684 | 684 | 0 | 0 | 0 |
| Failsafe | 16 | 146 | 146 | 0 | 0 | 0 |
| Keycloak listener | 7 | 75 | 75 | 0 | 0 | 0 |
| Total | 94 | 905 | 905 | 0 | 0 | 0 |

Failsafe summary cross-check passed.
All required application test reports validated successfully.

Artifacts:

- Application JAR: 73532432 bytes.
- Keycloak listener JAR: 37142 bytes.

Redis verification:

| Database | Before | After |
|---|---:|---:|
| Development DB 0 | 1 | 1 |
| Integration DB 1 | 0 | 0 |

Redis DB 1 scan returned no remaining keys.
DB 0 key count remained unchanged.

Negative configuration scenarios verified:

- External datasource URL rejected.
- External Flyway URL rejected.
- External Redis host rejected.
- Unexpected Redis port rejected.
- Nonexistent Redis container rejected before startup.

Developer-specific container selection was verified locally.
Actual Developer 1 environment verification remains pending.

### 17.11 Developer 1 Setup

Preserve existing local changes, stashes and database volumes.

Identify the existing Redis container:

```powershell
docker ps -a --format "{{.Names}}"
```

Configure the container name if different from the default:

```powershell
$env:REDIS_TEST_CONTAINER = "your-existing-redis-container"
```

Configure the required test credentials privately.
Stop any conflicting PostgreSQL integration container.

Execute:

```powershell
.\dev\run-tests.ps1 -Mode All
```

Then execute the listener regression:

```powershell
mvn --batch-mode --no-transfer-progress -f keycloak-session-listener/pom.xml clean verify
```

Expected combined baseline: 905 passing tests.

### 17.12 Git History

| Commit | Description |
|---|---|
| 50d5e1b | D2.3 merge into dev |
| 32b0e3a | Unified testing foundation |
| 338ffee | GitHub Actions version migration attempt |
| 3320ed3 | Corrected repository checkout configuration |
| dcf9494 | Completed setup-java v5 migration |

Final dependency, portability and documentation changes
are pending commit and push.

### 17.13 Outstanding Concerns

- Final GitHub CI execution and Developer 1 review.
- Developer 1 independent environment verification.
- Keycloak security advisories:
  - CVE-2026-110879
  - CVE-2026-106554
  - CVE-2026-133537
  - CVE-2026-118259
- Additional Tomcat advisory applicability review.
- Comprehensive container vulnerability scanning.
- Rotation of previously exposed local Redis credentials.
- Deprecated Keycloak API maintenance.
- Retirement of obsolete Compose configurations.
- Production identity-provider least-privilege review.
- Remaining live session lifecycle and timeout verification.
- D2.3 same-administrator command serialization review.
- D2.3 ordinary active member live authorization verification.

Relevant technical debt updates:

- TD-012: D2.3 integrated.
- TD-013: PostgreSQL consolidation verified; legacy retirement pending.
- TD-014: Redis configuration and cleanup corrected.
- TD-015: Maven integration discovery and CI implemented.
- TD-016: Concurrency and performance review pending.
- TD-017: Feature flag corrected; live member verification pending.

Successful functional regression is not production security approval.

### 17.14 Completion and Next Steps

- UIT.1 through UIT.10: Completed locally.
- UIT.11.1: Consolidated local development report prepared.
- UIT.11.2: Developer synchronization document updated.
- UIT.11.3: Final commit and push pending.
- UIT.11.4: Final CI verification pending.
- UIT.11.5: Developer 1 review and merge pending.
- UIT.11.6: Feature branch synchronization pending.

Developer 2 will resume D2.4 after shared integration.
Developer 1 will continue the next approved Bank Administration task.

No new production business rules, API contracts or database
migrations were introduced by UIT.

Detailed development reports remain local and must not be committed.

**Local Status: COMPLETED AND VERIFIED - 905 tests passed.**

**Integration Status: PARTIALLY COMPLETED - CI, review and merge pending.**

---

## 18. Developer 1 — P5 Account Inventory and Company Account Linking

- **Date:** 10 December 2026
- **Developer:** Developer 1
- **Task:** P5 — Account Management
- **Branch:** `feature/account-management`
- **Integrated baseline:** `b6ccdfb`
- **Local implementation:** COMPLETED AND VERIFIED
- **Integration status:** PARTIALLY COMPLETED — final review, commit, CI and merge pending.

This section supersedes outdated implementation and integration statuses in earlier sections. Historical development and testing records remain preserved.

### 18.1 Shared Integration Status

- D2.3 integrated through PR #10, merge commit `50d5e1b`.
- Unified Integration Testing integrated through PR #11, merge commit `b6ccdfb`.
- Developer 1 synchronized `feature/account-management` with the latest fetched `origin/dev`.
- P5 implementation restored from its verified backup stash.
- P4 and P5 backup stashes preserved.
- Developer 1 independently configured and verified the UIT environment.

Four shared class conflicts were resolved:

- `AuditPort.java`
- `AuditWriter.java`
- `AuditLogRepository.java`
- `FoundationSecurity.java`

Both developers' audit contracts, persistence operations and endpoint authorization rules were retained.

Developer 2's profile maintenance feature flag remains disabled by default.

### 18.2 Requirement and Architecture Mapping

| Reference | Implemented scope |
|---|---|
| FR-005 | Existing account linking |
| FR-006 | Account lifecycle-related access restrictions |
| FR-025, FR-026 | Account association and withdrawal controls |
| FR-036 | Tenant isolation |
| FR-037 | Optimistic concurrency |
| FR-038 | Transactional audit integrity |
| FR-041 | Command retry safety |
| Architecture API A04 | Account inventory and company account links |

Relevant database entities:

- `bank_account`
- `account_type`
- `company`
- `company_account_link`
- `audit_log`
- `command_receipt`

Requirement mapping identifies the implemented P5 scope and does not imply completion of every acceptance criterion associated with these requirements.

### 18.3 Implemented Functionality

- Source bank account domain model and lifecycle.
- Bank-scoped account inventory listing.
- Cursor-based pagination and account filtering.
- Account title and purpose maintenance.
- Source account suspension, restoration and closure.
- Optimistic concurrency using ETag and If-Match.
- Account eligibility and customer ownership validation.
- Company account link listing.
- Idempotent company account link creation.
- Duplicate live link prevention.
- Company account link withdrawal.
- Relinking using a new digital link identity.
- Historical relationship preservation.
- Transactional success auditing.
- Independent security denial auditing.
- PostgreSQL concurrency and rollback verification.

### 18.4 Implemented APIs

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/bank/accounts` | List source bank accounts |
| PATCH | `/api/v1/bank/accounts/{accountId}` | Maintain source bank accounts |
| GET | `/api/v1/bank/companies/{companyId}/links` | List company account links |
| POST | `/api/v1/bank/companies/{companyId}/links` | Create a digital account link |
| PATCH | `/api/v1/bank/companies/{companyId}/links/{linkId}` | Withdraw a digital account link |

POST account linking requires an Idempotency-Key header.

PATCH operations require a resource-specific If-Match header.

All endpoints require authenticated Bank Staff identity, valid session status, applicable local administrator authority and correct bank scope.

### 18.5 Business Rules

- Only existing source bank accounts can be linked.
- The account and company must belong to the same bank.
- The account owner customer reference must match the company's customer reference.
- New links require an eligible company, active source account and active account product.
- The implemented company eligibility policy requires an APPROVED relationship and PENDING or ACTIVE digital status.
- Suspended and closed source accounts cannot receive new links.
- An account cannot have multiple simultaneous live links.
- ENDED digital links cannot be reactivated.
- Relinking creates a new digital link UUID.
- Withdrawal does not close or modify the underlying source account.
- Source account suspension and closure advance the authorization epoch.
- Account metadata maintenance does not independently advance the authorization epoch.
- Failed commands must not persist successful command receipts.
- Identical valid idempotent retries must not create duplicate links or duplicate success audit records.
- Successful business mutations and their audits must commit atomically.
- Security denial evidence is independently persisted after rollback, with unauthorized resource references omitted.

The relationship eligibility interpretation remains subject to joint requirement review. Downstream entitlement enforcement remains a separate implementation responsibility.

### 18.6 Shared Infrastructure Changes

Existing shared infrastructure was extended rather than duplicated.

Reused components include:

- `BankScopePolicy`
- `BankActorWriteAuthority`
- `IdempotencyService`
- `CommandDigests`
- `CommandReceiptRepository`
- `ResourceVersionHeaders`
- Shared API response and error contracts.

Shared repository extensions provide scoped locking for company and account product records.

Success audit operations retain mandatory participation in the enclosing business transaction.

Denial audit writers use independent transactions.

No new application dependencies or production Flyway migrations were introduced by P5.

### 18.7 Developer 1 UIT Environment

| Resource | Configuration |
|---|---|
| Development PostgreSQL | 127.0.0.1:5433 / banking_dev |
| Integration PostgreSQL | 127.0.0.1:5434 |
| Migration role | banking_owner |
| Runtime role | banking_app |
| Redis | 127.0.0.1:6379 |
| Development Redis database | 0 |
| Integration Redis database | 1 |
| JVM timezone | UTC |

All four integration databases are available:

- `banking_test`
- `banking_shared_test`
- `d21_users_test`
- `d22_users_test`

Developer 1's legacy integration database volume was preserved.

Three missing logical databases were provisioned using the existing restricted runtime role.

Legacy synthetic fixture identifiers were reconciled with the approved UIT fixture requirements. The subsequent fixture preparation and complete regression succeeded.

No existing volume was deleted. No additional Redis container was created. Production Flyway migrations and shared fixture validation were preserved.

### 18.8 Verified Automated Regression

Execution date: 9 December 2026 UTC.

| Suite | Reports | Tests | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|---:|
| Surefire | 107 | 1167 | 1167 | 0 | 0 | 0 |
| Failsafe | 19 | 202 | 202 | 0 | 0 | 0 |
| Keycloak listener | 7 | 75 | 75 | 0 | 0 | 0 |
| Total | 133 | 1444 | 1444 | 0 | 0 | 0 |

Application UIT execution time: 2 minutes 8 seconds.

Keycloak listener build time: 23.372 seconds.

Application Maven build, listener Maven build and application XML test report validation succeeded.

P5 integration reports confirmed:

- `BankAccountPersistenceIT`
- `BankAccountMaintenanceServiceIT`
- `CompanyAccountLinkListingIT`

The previous combined regression baseline was 905 tests. The current verified regression contains 539 additional tests.

The proposed shared minimum thresholds are 1167 Surefire tests and 202 Failsafe tests. Threshold changes require developer coordination.

### 18.9 Live API and Database Verification

Nineteen account-link API scenarios were reported completed.

Verified database evidence includes:

- Successful account link creation.
- Duplicate link prevention.
- Historical link withdrawal.
- Relinking with a new UUID.
- Preservation of the source account's lifecycle state.
- Three retained successful command receipts.
- Three successful creation audits.
- One successful withdrawal audit.
- Correct before and after audit snapshots.
- Authenticated cross-company rejection with HTTP 404.
- Independent sanitized denial audit with RESOURCE_NOT_FOUND.

An earlier HTTP 401 prevented the ownership validation from executing. Authentication was restored and the cross-company request was successfully retested.

### 18.10 Outstanding Requirements and Technical Review

The following items remain outstanding:

- P5 final staged source and seed-script review.
- Shared regression threshold coordination.
- Fresh-environment GitHub Actions verification.
- Developer 2 peer review and approval.
- Cross-module locking-order review before downstream entitlement mutations.
- Historical idempotent response semantics following withdrawal or relinking.
- Joint review of company relationship eligibility rules.
- Account assignment and entitlement enforcement.
- Production core banking integration.
- Existing Bank Administration API alignment.
- Remaining session lifecycle, timeout and identity-provider security verification.
- Retirement of obsolete integration Compose configurations.

Successful local regression does not establish production security approval or complete Release 1.0 acceptance.

### 18.11 Git and Handover Status

- Current branch: `feature/account-management`.
- Current integrated baseline: `b6ccdfb`.
- P5 implementation commit: Pending.
- P5 pull request: Pending.
- Fresh-environment CI: Pending.
- Detailed P5 development report: To be completed and retained locally.
- Existing P4 and P5 backup stashes: Preserve.

Only approved P5 implementation, test and synchronization files should be committed.

Unrelated Docker files, local handover documents and copies of requirements documents require separate review.

### 18.12 Next Steps

1. Complete staging of all P5 production and test classes.
2. Review the complete staged changes and synthetic account inventory seed script.
3. Coordinate the new UIT regression baseline with Developer 2.
4. Complete the consolidated P5 development report.
5. Commit and push the approved feature changes.
6. Open a pull request targeting dev.
7. Obtain successful fresh-environment CI and Developer 2 approval.
8. Merge through the approved GitHub workflow.
9. Synchronize both developers before the next approved development task.

**Local Status: COMPLETED AND VERIFIED — 1,444 tests passed.**

**Overall Integration Status: PARTIALLY COMPLETED — final review, CI and merge pending.**

## 19. Developer 1 — P6.7.10B synchronization (12 December 2026)

This checkpoint supersedes earlier pending P5 integration statements, without rewriting historical records. P5 merged through PR #12 (`4f84ba6`). Snapshot HEAD is `30354bb` on `feature/service-management`, tracking its local remote-tracking reference. The commit contains 134 files, 43,969 insertions and 98 deletions. The stored `origin/dev` is `9f17d3c` (PR #13, D2.4 invitation issuance/replacement; `0775efe`, `3746350`). No live fetch or integration with that baseline was performed here. Feature push was previously reported; current remote state is not independently verified.

### Scope and requirements

P6–P6.7 implement bank service catalog creation/listing/maintenance, fixed service-action policy, product compatibility and withdrawal, and company provisioning creation/listing/suspension/restoration. SRS FR-007 (Non-payment catalog), FR-008 (Company provisioning) and FR-009 (Account eligibility) apply; architecture Figure 9 links BR-007–009, UC-004 and AT-007–009. FR-009 is partial: compatibility withdrawal is implemented, but P6.8 account eligibility and downstream effective authorization remain outstanding. Do not mark acceptance tests or Release 1.0 complete. Payment execution is excluded.

### Implemented API surface (controller inspection)

| Method | Route | Concurrency / command control |
|---|---|---|
| GET | `/api/v1/bank/services` | Catalog listing |
| POST | `/api/v1/bank/services` | Idempotency-Key; version ETag |
| PATCH | `/api/v1/bank/services/{serviceId}` | Strong If-Match; version ETag |
| PUT | `/api/v1/bank/account-types/{typeId}/services/{serviceId}` | If-None-Match: * for creation; strong If-Match for maintenance |
| GET | `/api/v1/bank/companies/{companyId}/services` | Company-scoped listing |
| POST | `/api/v1/bank/companies/{companyId}/services` | Idempotency-Key; version ETag |
| PATCH | `/api/v1/bank/companies/{companyId}/services/{provisioningId}` | Strong If-Match; version ETag |

Company maintenance controller documents 428 for missing If-Match and 400 for malformed If-Match. Preserve strict request/header validation and bank/tenant authorization. This is an endpoint inventory, not a replacement for the full DTO/error contract.

### Security, shared infrastructure and database

`FoundationSecurity` contains explicit route matchers for all seven method/route combinations. `CompanyProvisioningFacade.existsCompany` and `lockCompany` provide shared company access; `lockCompany` uses MANDATORY transaction propagation and `CompanyRepository` uses PESSIMISTIC_WRITE. `AccountProductLockFacade.lockProduct` also requires an existing transaction. `AuditPort` / `AuditWriter` expose bank-service creation/maintenance, product-service change and company-service creation/maintenance success operations; writer methods use MANDATORY propagation. `AuditLogRepository` includes corresponding inserts and eligibility withdrawal. Company creation service scopes receipts to authorized bank/company/actor and checks authorization before receipt access. Preserve shared interfaces when integrating D2.4.

Company provisioning starts at epoch 1; suspension advances epoch, restoration preserves it. Product compatibility restoration does not automatically restore eligibility. Version and epoch are distinct. V1/V2 are the existing migrations; no new migration is present. V1 enforces bank-scoped service-code uniqueness, product/service and company/service pair uniqueness, composite bank foreign keys, positive versions/epochs, company status ENABLED/SUSPENDED and bank service ACTIVE/RETIRED. Command receipts enforce 32-byte key/body digests, successful HTTP status and scoped unique indexes. No schema changes authorized here.

### Evidence and limits

Retained XML independently counted: Surefire 153 reports / 1,940 tests; Failsafe 23 / 305; application total 2,245; separate Keycloak listener 7 / 75; combined 183 reports / 2,320 tests, zero failures/errors/skips. Failsafe summary confirms 305 completed and zero errors/failures/skips. Reported application duration 2:22. No tests rerun, no targeted-test double counting, no claim of regression after D2.4 integration.

Previously reported runtime evidence (not independently replayed): 40 Postman cases passed; final provisioning ENABLED, version 7, epoch 4; seven successful lifecycle audits; one creation receipt verified before final restoration (201, 32-byte key/body digests), one unique association. Additional suspension reconciled using correlation ID and database audit, then restored; original intention unknown. Historical creation replay after later state changes and independent denial audit remain to be evidenced.

### Open review and integration gates

- P6.8 account eligibility is not implemented as an approved completed task; coordinate downstream entitlement enforcement with Developer 3 and preserve Developer 2 invitation/user ownership.
- Review duplicate `ProductServiceCompatibilityPolicy.java` in main and test source trees (potential class shadowing); no fix made. Review minimal bankingservice package descriptor and module boundaries.
- Complete full DTO/error mapping, cross-module lock-order and denial-audit review; verify historical receipt replay behavior.
- Integrate latest dev only with authorization, then run targeted tests, full UIT/regression, fresh-environment CI and peer review. No production readiness claim.
- Missing standalone BACKEND_DEVELOPER_GUIDELINES.md confirmed by technical lead; use project instructions and existing approved documents for this task. Standalone DEVELOPMENT_PROGRESS, API_REFERENCE, REQUIREMENTS_TRACEABILITY, ARCHITECTURE_DECISIONS, DATABASE_REFERENCE, OPEN_QUESTIONS and allocation/integration documents were not found in docs; this checkpoint consolidates available evidence without creating duplicates.
- Snapshot tracked files appear modified under default Linux Git settings; read-only `git -c core.autocrlf=true diff --ignore-space-at-eol --name-only` was empty before documentation edits. No normalization or Git configuration mutation performed. Preserve untracked local files and stashes.

**Status:** P6.7 implementation committed; retained local regression verified. Integration and full acceptance pending. P6.7.10B documentation checkpoint prepared from snapshot only.
