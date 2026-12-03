# Authentication service

Spring Boot service on port **5005**. Owns `app_users` in the shared PostgreSQL
instance. Budget and Event do not query this table.

## Local startup

From the repository root:

```bash
./scripts/run-local.sh
```

The script applies migrations including `006_auth_users.sql` and `010_account_totp.sql`, starts Auth, Event, Budget,
Salles, Prestataires, Invités and the frontend, and generates a persistent signing key in the ignored
`.local/jwt-secret` file. The key is shared by the three Java services.

Development login (created only when the email does not already exist):

- Email: `admin@eventflow.local`
- Password: `EventFlow-dev-2026!`

Override `BOOTSTRAP_USER_EMAIL` and `BOOTSTRAP_USER_PASSWORD` before startup to
choose different credentials. Existing passwords are never overwritten.
The development credentials are for local use. For other environments provide a
private `JWT_SECRET` of at least 32 bytes and your own bootstrap credentials.

For standalone startup, export the variables in `.env.example` (Spring does not
load that file automatically) and run `mvn spring-boot:run` using Java 21.

### Two-step sign-in from Settings

Existing accounts start with 2FA off. In **Paramètres → Sécurité**, select **Configurer**,
enter your current password, scan the QR code (or enter the setup key manually), then
confirm a code. The pairing request expires after five minutes. To disable 2FA, use
the same section and provide the current password and a fresh code. If you already
used the displayed code to log in, wait for the next code.

The authenticator secret is encrypted in PostgreSQL. Keep `AUTH_TOTP_ENCRYPTION_KEY`
stable once users enroll; do not delete or regenerate it on restart. It is optional
(minimum 32 bytes if provided): otherwise the service derives a separate encryption
key from the stable Auth JWT secret. In that setup, rotating the JWT secret also
requires a 2FA migration or reset. Recovery codes are not implemented, and changing
2FA settings does not revoke tokens already issued.

### Optional server-managed demo account

Generate a unique setup key using `openssl rand 20 | base32`. In your authenticator
app, add a time-based account manually with that key (6 digits, 30 seconds, SHA-1).
Then configure the email of an existing demo account and paste the same key at the
hidden prompt before starting EventFlow:

```bash
export AUTH_TOTP_EMAIL=admin@eventflow.local
read -rsp 'Authenticator setup key: ' AUTH_TOTP_SECRET
printf '\n'
export AUTH_TOTP_SECRET
./scripts/run-local.sh
```

Keep the key private; do not commit it. The two variables are optional together.
If set, they enforce 2FA for that account, and its Settings card is read-only.
Leave them unset to enroll and disable 2FA from Settings instead. The server-managed
mode is intended only for a single Auth instance. Login challenges and attempt limits
are in memory; self-managed enrollment and an account's last accepted OTP step are persistent.

## Endpoints

| Method | Endpoint | Authentication | Result |
|---|---|---|---|
| POST | `/api/auth/login` | Public | Returns a JWT and user details, or `202` with a two-minute `challengeId` (no JWT) for the configured account |
| POST | `/api/auth/login/totp` | Public | Accepts `{ challengeId, code }` and returns the JWT only if verification succeeds |
| GET | `/api/auth/totp` | Bearer JWT | Reports the current account's 2FA status |
| POST | `/api/auth/totp/setup` | Bearer JWT | Verifies the current password and starts a five-minute setup |
| POST | `/api/auth/totp/enable` | Bearer JWT | Confirms a code from the pending authenticator and enables 2FA |
| POST | `/api/auth/totp/disable` | Bearer JWT | Verifies the current password and a fresh code; deletes enrollment |
| GET | `/api/auth/me` | Bearer JWT | Returns the current user's public profile |
| GET | `/actuator/health` | Public | Health check |

```bash
curl -X POST http://localhost:5005/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"admin@eventflow.local","password":"EventFlow-dev-2026!"}'
```

Use the returned `accessToken` as `Authorization: Bearer <token>` for Auth,
Budget and Event calls. Tokens expire after one hour; sign in again afterwards.

## Storage and validation

`app_users` contains `id`, unique normalized `email`, `nom` and a BCrypt
`password_hash`. Passwords and hashes never appear in API responses. There is no
public registration endpoint. The bootstrap account is created by Auth at startup.
The existing `organisateurs` table represents event organizers and is independent
of application login accounts.

JWTs use HS256, a common issuer (`eventflow` by default), and an expiry date.
All Budget and Event routes require a valid token except health checks and CORS
preflight. Budget forwards the caller's JWT when validating an event through the
Event API. Teammate services remain unchanged; their callers must integrate JWT
validation before their APIs have equivalent protection.

This release provides shared access to events and budgets for authenticated
users. It does not yet implement organizer ownership, roles, refresh tokens,
password reset or immediate token revocation. Logging out clears the browser
session; an issued token remains valid until expiry.

The frontend stores its token in session storage, adds it only to the Budget
and Event Axios clients, and clears its session on expiry or a 401 response.

## Tests

```bash
mvn test
```

Tests cover valid login, wrong and unknown credentials, hashed password storage,
current-user access, and missing, forged, expired and wrong-issuer JWTs.
