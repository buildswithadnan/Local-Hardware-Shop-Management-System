# THSMS Phase 1 Architecture

## 1. Cross-Platform Authentication Parity

- **Android (`:app`)**: `AndroidFirebaseAuthGateway` uses Jetpack `CredentialManager` (`GetGoogleIdOption` for silent startup auto-sign-in and `GetSignInWithGoogleOption` for interactive sign-in) and exchanges the Google ID token with `Firebase.auth.signInWithCredential`.
- **Windows Desktop (`:desktopApp`)**: `WindowsFirebaseAuthGateway` uses Ktor `FirebaseAuthRestClient` against `identitytoolkit.googleapis.com/v1/accounts:signInWithIdp` and `securetoken.googleapis.com/v1/token`. It supports both interactive browser Google OAuth loopback (`http://127.0.0.1:<port>/callback`) and direct Google ID Token / Firebase Refresh Token authentication.
- **Data Synchronization**: Android uses `FirebaseFirestore.getInstance(R.string.firestore_database_id)`; Windows Desktop uses `FirestoreRestClient` targeting `projects/{projectId}/databases/{databaseId}/documents` with `Authorization: Bearer <idToken>` and `REQUEST_TIME` server timestamps, satisfying the exact same `firestore.rules`.

## 2. Role-Based Navigation Matrix

| Role | Overview | Store Setup | Employees | Session & Env | POS (Phase 2) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `OWNER` | Yes | Yes | Yes | Yes | Locked |
| `MANAGER` | Yes | Yes | Yes | Yes | Locked |
| `CASHIER` | Yes | No | No | Yes | Locked |
| `INVENTORY_CLERK` | Yes | No | No | Yes | Locked |
| `VIEWER` | Yes | No | No | Yes | Locked |

## 3. Environment Configuration (Windows Desktop)

By default, `DesktopFirebaseConfigLoader` reads `app/google-services.json` and `app/src/main/res/values/firebase_applet_config.xml`. Override any value via JVM properties or environment variables:
- `THSMS_FIREBASE_PROJECT_ID`
- `THSMS_FIRESTORE_DATABASE_ID`
- `THSMS_GOOGLE_WEB_CLIENT_ID`
- `THSMS_FIREBASE_API_KEY`
- `THSMS_USE_FIRESTORE_EMULATOR=true` (`THSMS_FIRESTORE_EMULATOR_HOST`, `THSMS_FIRESTORE_EMULATOR_PORT`)
