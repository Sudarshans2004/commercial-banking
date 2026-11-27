# Local JWT and MFA setup

## Prerequisites

- Java 21 and Maven (IntelliJ bundled Maven is supported).
- PostgreSQL available at 127.0.0.1:5433, database banking_dev.
- Keycloak 26.8.2 available at http://localhost:8180.
- Each developer uses their own local passwords and OTP enrollment.

## Application configuration

Activate the dev Spring profile.

Configure DB_PASSWORD for banking_app and DB_OWNER_PASSWORD for banking_owner.
The dev properties currently set the database URL and usernames.
Other profiles require DB_URL and DB_USER as configured in application.properties.

Set JAVA_TOOL_OPTIONS=-Duser.timezone=UTC.

Default trusted issuers:
- http://localhost:8180/realms/bank-staff
- http://localhost:8180/realms/company

Issuer overrides:
- BANK_STAFF_ISSUER_URI
- COMPANY_ISSUER_URI

Required audience:
- commercial-banking-api
- Override with API_AUDIENCE.

## Keycloak configuration

Repeat the client setup in both bank-staff and company realms.

Create an OpenID Connect client commercial-banking-api as the API audience.
Disable its login and grant flows.

Create an OpenID Connect client banking-postman-dev:
- Client authentication: Off.
- Standard flow: On.
- Other grant flows: Off.
- PKCE: S256.
- Valid redirect URIs, as separate entries:
  https://oauth.pstmn.io/v1/browser-callback
  https://oauth.pstmn.io/v1/callback

In banking-postman-dev's dedicated client scope, add:
- Audience mapper: included client audience commercial-banking-api;
  add to access token On, add to ID token Off.
- Authentication Method Reference (AMR) mapper:
  add to access token On, add to ID token On.

## Browser MFA flows

Copy the built-in browser flow in each realm:
- bank-staff: bank-staff-browser-mfa
- company: company-browser-mfa

Within the copied forms flow, configure the conditional 2FA subflow:
- 2FA subflow: Required.
- Condition - user configured: Disabled.
- Condition - credential: Disabled.
- OTP Form: Required.
- WebAuthn and recovery-code alternatives: Disabled.

Configure execution references:
- Username Password Form: pwd, max age 3600 seconds.
- OTP Form: otp, max age 3600 seconds.

Save and bind each copy as its realm's Browser flow.
Leave the Postman client's authentication-flow overrides unset to inherit it.

Create local test users and set their passwords privately.
Verify OTP enrollment for a new user and OTP login for an enrolled user.
The username/password/OTP path has been manually checked;
other authentication paths require separate review.

## Postman

Use Authorization Code With PKCE, SHA-256, and authorize using browser.
Client ID: banking-postman-dev. Client secret: empty.
Scope: openid profile email.
Callback URL: https://oauth.pstmn.io/v1/browser-callback

For the selected realm, use:
- Auth URL: http://localhost:8180/realms/{realm}/protocol/openid-connect/auth
- Token URL: http://localhost:8180/realms/{realm}/protocol/openid-connect/token

Obtain a token through password and OTP login, then select Use Token.
Confirm its audience includes commercial-banking-api and its AMR includes pwd and otp.
Do not commit tokens, passwords, OTP seeds or private keys.

## Verification

In IntelliJ's Maven configuration:
- Command: verify -Dspring.profiles.active=dev
- Configure database environment variables in that Maven configuration.
- Set JAVA_TOOL_OPTIONS=-Duser.timezone=UTC.
- Keep PostgreSQL running.

Local verification passed: 24 tests, no failures or errors.
The application-context test uses the configured local database.
CI must supply its own database and configuration; local success does not verify CI.

Expected HTTP results:
- GET /actuator/health without authorization: 200 when healthy.
- GET / without authorization: 401.
- GET / with a valid MFA access token from either realm: 403.

## Current scope and limitations

JWT validation checks signature, issuer, timestamps, audience,
and an AMR array containing both pwd and otp.

All business endpoints remain denied by default.
Application roles, membership and entitlements are separate work.

AMR max age controls claim inclusion when Keycloak issues tokens.
The backend does not independently enforce MFA age on an issued token.

Pulling Git changes does not transfer local Keycloak configuration or users.