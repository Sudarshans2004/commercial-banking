# P4 — Account Product Catalog Implementation and Verification

## Implementation Information

- Developer: Developer 1
- Branch: feature/security
- Baseline commit: 28b0a7c
- Verification date: 7 December 2026
- Scope: Account Product Catalog and shared supporting infrastructure
- Status: Implemented and tested; final review and integration pending

## Implemented Functionality

- Bank-scoped account product listing.
- Account product creation.
- Account product display-name maintenance.
- Account product retirement.
- Cursor-based pagination and status filtering.
- Idempotency and duplicate-request protection.
- Optimistic locking using ETag and If-Match.
- Transactional audit logging.
- Shared API response and error contracts.
- Bank Staff authorization.
- Integration with existing session validation and secure logout.

## API Endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| GET | /api/v1/bank/account-types | List account products |
| POST | /api/v1/bank/account-types | Create an account product |
| PATCH | /api/v1/bank/account-types/{type} | Rename or retire an account product |

## Automated Testing Results

| Test suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Maven regression | 373 | 0 | 0 | 0 |
| PostgreSQL integration | 38 | 0 | 0 | 0 |
| Total | 411 | 0 | 0 | 0 |

Both reported test executions passed.

## Live API Verification

- Account product listing: HTTP 200.
- Account product creation: HTTP 201.
- Identical idempotent replay: same product ID.
- Modified request with reused idempotency key: HTTP 409.
- Valid maintenance request: HTTP 200.
- Stale If-Match: HTTP 412.
- Missing If-Match: HTTP 428.
- Malformed If-Match: HTTP 400.
- Product retirement: HTTP 200.
- Retired product reactivation: HTTP 409.
- Status filtering: passed based on developer confirmation.
- Missing, invalid and expired access tokens: HTTP 401.
- Cross-realm and unauthorized Bank Staff access: expected HTTP 403, subject to token identity confirmation.
- Secure logout: HTTP 204.
- Post-logout access: HTTP 401, subject to confirmation that the original token was still unexpired.

## Database Verification

The live account product test produced:

- One account_type record.
- Four successful mutation audit records.
- One command_receipt record.
- Final product status: RETIRED.
- Final resource version: 4.
- SHA-256-compatible key and body digest lengths of 32 bytes.

Before and after audit snapshots were verified.

No new Flyway migration was introduced in this change set.

## Security Configuration

- Trusted bank-staff and company identity issuers.
- Mandatory password and OTP evidence.
- JWT signature, audience and expiration validation.
- Active session verification.
- Active Bank Admin authorization and bank scope enforcement.
- Deny-by-default route authorization.

The local bank-staff session-management service account required the realm-management manage-users role for successful logout.

This permission is broader than session termination alone and must undergo production least-privilege review.

## Development and Integration Environments

Development database:
- PostgreSQL 18.7
- Port: 5433
- Database: banking_dev

Integration database:
- PostgreSQL 18.7
- Port: 5434
- Database: banking_test
- Compose file: compose.integration.yaml
- Separate integration volume and credentials.
- Flyway migrations enabled.
- Hibernate schema validation enabled.
- Flyway clean disabled.

Actual credentials must remain outside version control.

## Outstanding Review Items

- Complete source-level review of the pending change set.
- Confirm successful-response ETag headers.
- Confirm existing account-link preservation during retirement.
- Verify session idle and absolute timeout boundaries.
- Confirm isolation of integration tests from the live development identity provider.
- Coordinate shared API and security changes with Developer 2.
- Align legacy Bank Administration APIs with the approved versioned API contracts in a separately approved task.

## Git and Integration Status

- Feature branch: feature/security.
- Existing development stash retained.
- Final staging pending.
- Commit pending.
- Pull request to dev pending.

Final status: PARTIALLY COMPLETED — final review and integration pending.