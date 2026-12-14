# THSMS — Phase 1 (Kotlin Multiplatform)

Phase 1 foundation for **THSMS**, targeting **Android Jetpack Compose** (`:app`) and **Windows Compose Desktop** (`:desktopApp`) over shared Kotlin Multiplatform modules.

> **Phase 1 Scope:** Identity, Firebase Authentication (Android SDK + Windows REST), session management, store initialization, employee membership, and role-based navigation. **POS is intentionally not implemented in Phase 1.**

## Modules

| Module | Role |
| :--- | :--- |
| `:shared:core` | `AppResult`, `AppError`, `UiState`, `AppDispatchers`, `EnvironmentMode`, `FirebaseEnvironmentConfig`, `ThsmsJson` |
| `:shared:domain` | Domain models (`AuthUser`, `AuthSession`, `Store`, `EmployeeMembership`, `EmployeeRole`, `StoreInvite`, `AuditLogEntry`, `AppDestination`) and gateway/repository contracts |
| `:shared:database` | SQLDelight `ThsmsDatabase` (`SessionRecord`, `StoreRecord`, `MembershipRecord`, `EnvironmentConfigRecord`) and `SqlDriverFactory` (`AndroidSqliteDriver` / `JdbcSqliteDriver`) |
| `:shared:data` | Ktor `FirebaseAuthRestClient`, `FirestoreRestClient`, and repository implementations |
| `:shared:business` | `ThsmsSessionCoordinator` (`StateFlow`), `RoleNavigationResolver`, `ThsmsValidators`, and Koin shared DI (`thsmsSharedModule`) |
| `:shared:ui` | Shared Material 3 Compose Multiplatform screens (`LoginScreen`, `StoreInitializationScreen`, `RoleBasedShellScreen`) |
| `:app` | Android app entry point (`AndroidFirebaseAuthGateway` via Credential Manager + Firebase Auth, `AndroidFirestoreStoreGateway`) |
| `:desktopApp` | Windows Compose Desktop entry point (`WindowsFirebaseAuthGateway` via Ktor REST + Browser OAuth loopback, `FirestoreRestClient`) |

## Shared Firebase Project

Both clients authenticate against the same Firebase project and named Firestore database:
- **Firebase Project ID:** `gen-lang-client-0976156949`
- **Firestore Database ID:** `ai-studio-android-thsms-afeafc6a-68b1-488b-9485-a2b80f1ab4cd`

## Build & Verification Commands

```bash
# Android APK & unit/Robolectric tests
./gradlew :app:assembleDebug :app:testDebugUnitTest

# Windows Compose Desktop compilation & tests
./gradlew :desktopApp:compileKotlin :desktopApp:test

# All KMP module desktop tests (Ktor MockEngine, SQLDelight, Business/Role Logic)
./gradlew :shared:data:desktopTest :shared:database:desktopTest :shared:business:desktopTest

# Firestore security rules tests against emulator
FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js
```
