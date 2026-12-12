\# US Commercial Banking Administration and Entitlement Management System



\## 1. Project Objective



Develop a commercial banking administration and entitlement management platform based on real-world US commercial banking business processes, using JPMorgan-style administration and authentication as a reference.



\## 2. Release 1.0 Scope



\- Bank Administration

\- Company Administration

\- Banking product and account management

\- Service provisioning

\- Company user management

\- Account assignments

\- User entitlements

\- Monetary-limit configuration

\- Authentication, authorization and auditing



Actual ACH and Wire payment execution will be implemented in future releases.



\## 3. Technology Stack



\- Java 21

\- Spring Boot

\- Spring Security

\- Spring Data JPA

\- Hibernate

\- PostgreSQL

\- Flyway

\- Keycloak

\- OAuth 2.0 and OpenID Connect

\- Maven

\- Docker

\- GitHub Actions

\- JUnit and Mockito



\## 4. Architecture



\- Modular monolith

\- Provider-neutral identity provider integration

\- Separate bank-staff and company identity realms

\- Multi-factor authentication

\- Backend-enforced authorization

\- Tenant isolation

\- Application-managed entitlements

\- Database integrity and auditability



Keycloak is the current development identity provider. The architecture should allow future integration with providers such as Ping Identity or Okta without unnecessarily changing business modules.



\## 5. Mandatory Business Rules



1\. Bank administrators provision banking services for companies.

2\. Company administrators cannot enable services that the bank has not provisioned.

3\. Company administrators assign eligible accounts and grant user-level permissions.

4\. Company administrators configure user monetary limits within bank-delegated authority.

5\. Disabled company services invalidate dependent effective permissions.

6\. Suspended or deactivated accounts must not provide effective user access.

7\. Historical entitlements and audit records must be preserved.

8\. All authorization must be validated by the backend.



\## 6. Developer Responsibilities



\### Developer 1 — Bank Administration and Shared Security



\- Application foundation

\- Identity provider and MFA integration

\- Shared Spring Security configuration

\- Bank profile management

\- Bank administrator management

\- Banking products and account types

\- Service catalog and compatibility

\- Bank-side company onboarding and service provisioning



\### Developer 2 — Company Administration and Entitlements



\- Company-side administration

\- Company user management

\- Invitation and enrollment

\- User lifecycle management

\- Account assignments

\- User entitlements

\- User monetary-limit configuration



Shared database, security and module interface changes require coordination between both developers.



\## 7. Git Workflow



\- main: Release-ready branch

\- dev: Integration branch

\- Feature branches: Individual developer implementation



Feature changes must be reviewed and tested before integration into dev.



\## 8. Authoritative Project References



\- US\_Commercial\_Banking\_SRS.docx

\- US\_Commercial\_Banking\_Architecture\_HLD\_LLD (1).pdf

\- Commercial\_Banking\_SRS\_ER\_Diagram.html

\- security-local-setup.md

\- HANDOVER.md

\- DEVELOPER\_SYNC.md



The approved SRS, architecture and database design govern implementation. Any discrepancy must be identified and discussed before making changes.



\## 9. Development Instructions



\- Continue the existing implementation rather than restarting development.

\- Verify current source code and Git status before implementing tasks.

\- Work incrementally, one task at a time.

\- Preserve existing approved business rules.

\- Explain implementation decisions before writing code.

\- Add appropriate tests.

\- Coordinate dependencies between both developers.

\- Do not commit, push or merge without approval.

\- Update HANDOVER.md and DEVELOPER\_SYNC.md after development milestones.



\## 10. AI Model Constraints



\- Use text-based tools only.

\- Do not capture screenshots or invoke image-processing tools.

\- Extract document content as text where possible.

\- Read only relevant source files to minimize token consumption.

\- Maintain persistent development context through the documentation.

\- Do not assume completion of tasks without implementation and testing evidence.



## Current checkpoint — P6.7.10B (12 December 2026)

This section supersedes older P5-only status and unavailable-ZIP statements. Current repository snapshot is available and inspected. See DEVELOPER_SYNC.md section 19 for the detailed API, security, database, test evidence and open gates.

- Developer 1 HEAD `30354bb`, branch `feature/service-management`; P5 merged PR #12; stored origin/dev `9f17d3c` includes Developer 2 D2.4 PR #13. No live remote verification or merge.
- P6–P6.7 service catalog, compatibility and company provisioning implemented; P6.8 and downstream eligibility enforcement remain pending.
- Retained reports: 1,940 Surefire + 305 Failsafe + 75 listener = 2,320, zero failures/errors/skips. No fresh execution or post-integration regression.
- Next gate: review duplicate policy class, module descriptor, denial audit and historical receipt replay; coordinate and obtain approval for integration, full regression and CI before proceeding.
- Technical lead confirmed BACKEND_DEVELOPER_GUIDELINES.md does not exist; use project instructions and approved docs. Developer 1/2/3 ownership boundaries remain mandatory.
- Documentation only; no source, migration, configuration or test changes; no Git mutations.
