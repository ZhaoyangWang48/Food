# Native registration and centered login design

## User outcome

The native account card should sit in the visual center of the screen and remain reachable when the software keyboard is open. A person should be able to register with an account name and password, then enter their personal workspace without receiving or entering an invitation code. Invitation codes remain part of the dual-kitchen collaboration flow.

## Current behavior

- Android `AccountLoginPage` places login/account-opening content in a scroll column below the branded header. It offers username login or account activation by invitation code.
- `AccountController` exposes `/accounts/login` and `/accounts/redeem`.
- `OperationsAccounts` creates pending user accounts and single-use invitation codes. The operations page issues codes; the account page redeems them.
- Dual-kitchen collaboration has its own join-code flow under `/api/v1/kitchens/join`.

## Proposed behavior

### Android account page

- Center the account card horizontally and vertically within the available area below the brand header. Keep it scrollable and apply insets so small screens and the keyboard do not clip fields or actions.
- Provide `登录` and `注册` modes in the same card.
- Login asks for account name and password.
- Registration asks for account name, password, and password confirmation. Enforce the existing account-name format and 12–128 character password policy before submission.
- A successful registration returns an authenticated session. Reuse the existing encrypted session store and account-specific workspace graph.
- Remove invitation-code entry from account login and registration.

### Account API and operations page

- Add a public, rate-limited `POST /api/v1/accounts/register` endpoint that creates an active `USER` account, hashes its password with the existing password hashing helper, records registration in the account audit log, and returns a session.
- Account names remain unique and normalized with the existing ASCII account-name rules. Registration fails with a conflict when the name is already present. A legacy pending account is not claimable through public registration.
- Remove account `/redeem` and operations `/invites` as account-activation mechanisms. Remove invitation issuance and redemption UI text/actions from the account and operations pages. Operations account list, enable/disable, metrics, and audit remain.
- Existing pending accounts remain visible to operators for explicit handling. New accounts do not enter `PENDING` state.
- Leave `/api/v1/kitchens/join`, kitchen invite codes, and kitchen membership behavior unchanged.

## Persistence and compatibility

- Use the existing `app_accounts` and `app_account_sessions` tables. No schema migration is needed; `status`, `invite_hash`, and `invite_expires` can continue to represent historical accounts without being used for new account creation.
- No password, invitation, or session token is stored in clear text. Registration requests follow the existing account rate-limit and error-response conventions.

## Verification

- Backend coverage verifies successful registration, validation, case-normalized uniqueness, existing-name conflict, audit action, immediate session authorization, and rate limiting.
- Android coverage verifies the centered login/register modes, no account invitation-code field, and the registration request/session transition.
- Run the local backend suite against a disposable `*_test_*` database and build the Android app offline from the E: caches. Confirm the normal dual-kitchen join-code flow remains available.

## Self-review

- The requirement that registration automatically enters a personal workspace is satisfied by returning the same active account session used by login; the existing request filter provisions its personal workspace on the first private API call.
- Account invitation and kitchen invitation are separate interfaces. Only account invitation endpoints/UI are removed.
- The design preserves accounts already stored in the database and does not make old pending accounts publicly claimable.
- There are no placeholder flows or schema changes in this scope.
