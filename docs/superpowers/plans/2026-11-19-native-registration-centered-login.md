# Native registration and centered login Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Center the native account card, add self-service registration with immediate sign-in, and reserve invitation codes for dual-kitchen joining.

**Architecture:** Add an active-user registration operation to the existing account service, reuse password hashing, sessions, workspace provisioning, and account attempt limits, and remove the operations invitation and account redemption flows. Update the existing Compose account gate to submit registration through `AccountApi` and render the login/register card in a keyboard-aware centered viewport.

**Tech Stack:** Kotlin, Spring Boot, JDBC/MySQL, Android Jetpack Compose, existing PowerShell local test helpers.

**Spec:** `docs/superpowers/specs/2026-11-19-native-registration-and-centered-login-design.md`

**Verification note:** The full backend suite ran 210 tests and exposed two reproducible pre-existing catalog failures: recipe-version ordering in `CatalogMarketIntegrationTests` and seeded ingredient count in `FoodCatalogFoundationIntegrationTests`. Registration tests, `DualKitchenIntegrationTests`, local HTTP smoke, Android debug build, and the two `AccountLoginPageTest` cases passed. AI/Kimi remained disabled.

## Global Constraints

- Use only `E:\DevProjects\Food` as the project workspace.
- Keep project data, builds, temporary files, SDKs, and caches on E:.
- Load `.local/dev-env.ps1` before build or test commands.
- Run backend integration tests only through `.local/test-local.ps1` against its disposable `*_test_*` database.
- Use offline Maven and Gradle caches where available. Do not enable AI or live Kimi calls.
- Leave the existing dual-kitchen invite-code API and behavior unchanged.
- Keep local secrets and machine helpers out of Git.

## Review Focus

- A normalized account name already exists, including as a pending legacy invite: registration must not claim or overwrite it.
- Two simultaneous registrations race for the same account name: exactly one account is created and the loser receives a conflict.
- Registration fails after account creation but before session creation: transaction rollback must not leave a partial active account.
- Passwords at both length limits and invalid account-name characters: validate consistently with the existing login account rules and screen guidance.
- A small viewport with the keyboard visible: the centered card remains scrollable and its submit and mode-switch actions remain reachable.

## File Map

- `backend/src/main/kotlin/com/yanxu/api/ops/OperationsAccounts.kt`: active user registration, session issuance, and registration audit.
- `backend/src/main/kotlin/com/yanxu/api/ops/AccountWeb.kt`: registration request DTO/route and removal of account redemption and operations invite routes.
- `backend/src/main/resources/static/ops/index.html`: remove invitation issuance, retain account management.
- `backend/src/main/resources/static/account/index.html`: describe username/password registration and login.
- `backend/src/main/resources/static/account-ui/accounts.js`: remove account invite UI behavior and obsolete invite labels.
- `backend/src/test/kotlin/com/yanxu/api/ops/OperationsAccountTests.kt`: service registration and compatibility tests.
- `backend/src/test/kotlin/com/yanxu/api/ops/OperationsAccountHttpTests.kt`: public registration, rate limit, audit, and removed-route contract tests. Reuse an existing ops HTTP test file if one is present instead of creating this exact path.
- `android/app/src/main/java/com/yanxu/android/data/AccountSession.kt`: add registration transport.
- `android/app/src/main/java/com/yanxu/android/ui/account/AccountGate.kt`: route register action through the existing secure session submission path.
- `android/app/src/main/java/com/yanxu/android/ui/account/AccountLoginPage.kt`: centered scrollable login/register modes, field validation, and no account invite input.
- `android/app/src/androidTest/java/com/yanxu/android/ui/account/AccountLoginPageTest.kt`: account mode, field, and center/scroll behavior checks.
- `docs/superpowers/specs/2026-11-19-native-registration-and-centered-login-design.md`: approved behavior and compatibility decisions.

### Task 1: Add public self-service account registration

**Files:**
- Modify: `backend/src/main/kotlin/com/yanxu/api/ops/OperationsAccounts.kt`
- Modify: `backend/src/main/kotlin/com/yanxu/api/ops/AccountWeb.kt`
- Test: `backend/src/test/kotlin/com/yanxu/api/ops/OperationsAccountTests.kt`
- Test: an existing or new account HTTP integration test under `backend/src/test/kotlin/com/yanxu/api/ops/`

**Interfaces:**
- Produce `OperationsAccounts.register(username: String, password: String): AccountSession`.
- Produce `POST /api/v1/accounts/register` with JSON `{ "username": String, "password": String }`, returning the existing `AccountSession` response.
- Reuse `AccountAttemptLimits.authenticate(address, "register", username)` and the existing account errors.

- [x] **Step 1: Write failing service tests**

Add tests that a valid registration returns an active `USER` session; the normalized username authorizes through `/me`; password storage is a hash; the audit record has action `REGISTER`; invalid names/passwords are rejected; a duplicate or legacy pending username is not overwritten.

- [x] **Step 2: Run the service tests and verify the intended failures**

Run through `.local/test-local.ps1 -Backend` after adding the tests, or use its documented test selection mechanism if available. Expected: the new registration method is missing.

- [x] **Step 3: Implement atomic registration and the rate-limited route**

Normalize the username with the existing helper, require 12–128 password characters, insert an active `USER` with the existing password hash, record `REGISTER`, and issue a session in the same transaction. Translate unique-name races into HTTP 409. Do not turn `PENDING` rows into active rows.

- [x] **Step 4: Add failing HTTP assertions and run them**

Cover successful registration, immediate `/me` authorization, duplicate response, invalid request, and registration attempt limiting. Expected: the route contract or one of the expected responses is absent.

- [x] **Step 5: Verify service and HTTP tests pass**

Run the account service and HTTP tests through the isolated local test helper. Keep the helper's database name under `yanxu_test_*` and leave the development `yanxu` database untouched.

### Task 2: Remove account invitation-code provisioning from the operations web flow

**Files:**
- Modify: `backend/src/main/kotlin/com/yanxu/api/ops/AccountWeb.kt`
- Modify: `backend/src/main/kotlin/com/yanxu/api/ops/OperationsAccounts.kt`
- Modify: `backend/src/main/resources/static/ops/index.html`
- Modify: `backend/src/main/resources/static/account/index.html`
- Modify: `backend/src/main/resources/static/account-ui/accounts.js`
- Modify: `.local/start-ops-preview.ps1`
- Modify: `backend/src/test/kotlin/com/yanxu/api/ops/OperationsAccountTests.kt`
- Modify: existing operations HTTP contract tests

**Interfaces:**
- Consume the registration route from Task 1.
- Remove `/api/v1/accounts/redeem` and `/api/v1/ops/invites` from the account provisioning contract.
- Preserve account listing, status management, audit, and metrics. Preserve `/api/v1/kitchens/join`.

- [x] **Step 1: Add static/API smoke assertions**

Assert the operations/account pages no longer expose account invitation issuance or redemption, the removed routes are not mapped, and dual-kitchen join remains mapped and usable by its existing tests.

- [x] **Step 2: Run the updated account HTTP smoke assertions**

- [x] **Step 3: Remove account invite/redeem route and UI code**

Delete service methods used only to issue/redeem account invitations, remove the operations invite form/action and account redemption form, and update status/audit labels for self-registration. Change the local HTTP smoke helper to create users through `/register` while retaining its role, disable, and audit checks. Keep historical `PENDING` rows visible to operators and avoid adding a schema migration.

- [x] **Step 4: Verify operations/account HTTP tests and dual-kitchen tests pass**

Run them in the disposable backend test database. Confirm tests for `/api/v1/kitchens/join` still pass.

### Task 3: Add native registration and center the account card

**Files:**
- Modify: `android/app/src/main/java/com/yanxu/android/data/AccountSession.kt`
- Modify: `android/app/src/main/java/com/yanxu/android/ui/account/AccountGate.kt`
- Modify: `android/app/src/main/java/com/yanxu/android/ui/account/AccountLoginPage.kt`
- Create or reuse: `android/app/src/androidTest/java/com/yanxu/android/ui/account/AccountLoginPageTest.kt`

**Interfaces:**
- Produce `AccountApi.register(username: String, password: String): AccountSession` using `/accounts/register`.
- Keep `AccountGate.submit` as the single persistence path for login and registration so success is saved to the encrypted store before the account graph opens.
- Replace the `onInvite` UI callback with `onRegister(username, password)`.

- [x] **Step 1: Add Compose account-mode and validation tests**

Verify the default login mode has username/password fields and no invitation-code field; switching to registration shows username/password/confirmation and a register action; matching valid passwords submit; mismatch and invalid lengths do not submit; the card stays within a vertically scrollable centered container.

- [x] **Step 2: Run the Compose tests on the existing E: AVD**

Use the existing offline Gradle cache on E:.

- [x] **Step 3: Implement registration transport and secure session transition**

Send only username/password to `/accounts/register`; hand the returned session to the existing `submit` function.

- [x] **Step 4: Implement the centered, keyboard-aware login/register card**

Place the card in a `Box` with centered alignment in the content region below the header. Keep a scroll container with IME and system-bar padding so fields and actions can be reached on compact screens. Provide login/register mode controls. Confirm the password locally and do not send it.

- [x] **Step 5: Verify Android UI tests and debug assembly pass offline**

Run the affected Android tests, then `:app:assembleDebug` with `--offline`.

### Task 4: Full verification and local delivery

**Files:**
- Update: `.superpowers/sdd/2026-11-19-native-registration-centered-login/progress.md`

- [x] **Step 1: Run backend tests in a disposable database**

Use `.local/test-local.ps1 -Backend`; verify the disposable database is removed and development database `yanxu` remains untouched.

- [x] **Step 2: Build Android from cached E: dependencies**

Run `.local/dev-env.ps1`, then Gradle `--offline :app:assembleDebug`.

- [x] **Step 3: Run the local account/kitchen smoke checks**

Verify registration, login, session restoration, private workspace provisioning, account invitation removal, and the independent dual-kitchen join-code path. Keep AI/Kimi disabled.

- [x] **Step 4: Review diff and workspace state**

Run `git diff --check`; inspect `git status` to ensure pre-existing edits remain. Do not commit, fetch, or push as part of this plan.

## Review Focus Test Ownership

- Legacy pending name is reserved: Task 1 service and HTTP tests.
- Concurrent duplicate registrations: Task 1 service/HTTP test.
- Atomic account/session creation: Task 1 service test or HTTP integration test.
- Password boundaries and account-name characters: Tasks 1 and 3 validation tests.
- IME and compact viewport reachability: Task 3 Compose test.
