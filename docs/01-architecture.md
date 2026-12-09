# 01 — System Architecture

## 1. System Overview & Technology Stack

**Dugouts & Dragons** is a two-player, turn-based baseball strategy game combining D&D attribute checks, a unified card system (players, pitches, equipment, plays, and stadiums), and kinematic batted-ball physics. The application is built as a single deployable Spring Boot service that serves both the static compound-document frontend (HTML/CSS/JS + SVG) and the authoritative backend (REST API + WebSockets + MySQL).

### Stack & Rationale

| Layer                | Technology                                                                          | Rationale                                                                                                                                                                                  |
| :------------------- | :---------------------------------------------------------------------------------- | :----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Backend Runtime**  | Java 21 + Spring Boot 4.2 (Maven)                                                   | Strong typing for card payloads, state machines, and physics math; clean layered packaging.                                                                                                |
| **Web & REST**       | `spring-boot-starter-webmvc`                                                        | Standard REST controllers, Jackson JSON serialization, and `HandlerInterceptor` session enforcement.                                                                                       |
| **Database Access**  | `spring-boot-starter-jdbc` + MySQL Connector/J                                      | Direct `JdbcTemplate` usage guarantees 100% explicit prepared statements (`?` placeholders) with zero hidden ORM SQL generation.                                                           |
| **Password Hashing** | `spring-security-crypto` _(standalone, no filter chain)_                            | Provides `BCryptPasswordEncoder` without introducing opaque Spring Security filter chains, keeping custom session and registration nonce logic fully transparent for code review.          |
| **Real-Time Comms**  | `spring-boot-starter-websocket` _(raw `TextWebSocketHandler`)_                      | Lightweight bidirectional JSON messaging for lobby/game chat, presence updates, challenge notifications, and state sync pings without STOMP/SockJS overhead or third-party chat libraries. |
| **Database**         | MySQL 8.x                                                                           | Relational persistence for accounts, sessions, nonces, unified card catalog, user collections, loadouts, challenges, matches, authoritative game state, event logs, and chat history.      |
| **Frontend**         | Vanilla HTML5, CSS3, ES6 Modules, SVG 1.1                                           | Zero build-step friction; direct DOM control over parametric SVG stadium rendering and animations across Chrome, Firefox, Safari, and Edge.                                                |
| **Testing**          | JUnit 5 + Spring Boot Test (+ H2 in MySQL compatibility mode for isolated DB tests) | Deterministic pure-Java unit tests for the game engine and integration tests for security/nonce/API flows.                                                                                 |

---

## 2. Repository & Package Layout

```text
dugouts-and-dragons/
├── AGENTS.md
├── pom.xml
├── docs/
│   ├── 01-architecture.md
│   ├── 02-database-schema.md
│   ├── 03-api-and-websockets.md
│   ├── 04-game-rules.md
│   └── 05-commit-plan.md
└── src/
    ├── main/
    │   ├── java/com/dugoutsanddragons/
    │   │   ├── DugoutsAndDragonsApplication.java
    │   │   ├── config/
    │   │   │   ├── AppProperties.java
    │   │   │   ├── WebMvcConfig.java
    │   │   │   └── WebSocketConfig.java
    │   │   ├── controller/
    │   │   │   ├── AuthController.java
    │   │   │   ├── GameController.java
    │   │   │   ├── GlobalExceptionHandler.java
    │   │   │   ├── LoadoutController.java
    │   │   │   └── LobbyController.java
    │   │   ├── websocket/
    │   │   │   ├── AuthHandshakeInterceptor.java
    │   │   │   ├── GameWebSocketHandler.java
    │   │   │   ├── PresenceRegistry.java
    │   │   │   └── WsMessageRouter.java
    │   │   ├── service/
    │   │   │   ├── AuthService.java
    │   │   │   ├── ChatService.java
    │   │   │   ├── GameService.java
    │   │   │   ├── LoadoutService.java
    │   │   │   ├── LobbyService.java
    │   │   │   └── NonceService.java
    │   │   ├── engine/
    │   │   │   ├── BattedBallPhysics.java
    │   │   │   ├── CardGenerator.java
    │   │   │   ├── CardStatsCalculator.java
    │   │   │   ├── DiceRoller.java
    │   │   │   ├── FieldingResolver.java
    │   │   │   ├── GameEngine.java
    │   │   │   ├── MatchupResolver.java
    │   │   │   └── SecureDiceRoller.java
    │   │   ├── repository/
    │   │   │   ├── CardRepository.java
    │   │   │   ├── ChallengeRepository.java
    │   │   │   ├── ChatRepository.java
    │   │   │   ├── GameEventRepository.java
    │   │   │   ├── GameRepository.java
    │   │   │   ├── LoadoutRepository.java
    │   │   │   ├── NonceRepository.java
    │   │   │   ├── SessionRepository.java
    │   │   │   └── UserRepository.java
    │   │   ├── model/
    │   │   │   ├── Card.java
    │   │   │   ├── CardType.java
    │   │   │   ├── CardRarity.java
    │   │   │   ├── CardOrigin.java
    │   │   │   ├── CardAffix.java
    │   │   │   ├── SignatureTrait.java
    │   │   │   ├── BatterPayload.java
    │   │   │   ├── PitcherPayload.java
    │   │   │   ├── PitchPayload.java
    │   │   │   ├── EquipmentPayload.java
    │   │   │   ├── PlayPayload.java
    │   │   │   ├── StadiumPayload.java
    │   │   │   ├── PendingPitch.java
    │   │   │   ├── BattedBallTelemetry.java
    │   │   │   ├── DiceLog.java
    │   │   │   ├── GameState.java
    │   │   │   ├── GameEvent.java
    │   │   │   └── User.java
    │   │   ├── dto/
    │   │   │   ├── ApiError.java
    │   │   │   ├── AuthDtos.java
    │   │   │   ├── CardDtos.java
    │   │   │   ├── GameDtos.java
    │   │   │   ├── LobbyDtos.java
    │   │   │   └── WsEnvelope.java
    │   │   └── exception/
    │   │       ├── ApiException.java
    │   │       ├── GameFinishedException.java
    │   │       ├── IllegalCardUsageException.java
    │   │       ├── InvalidNonceException.java
    │   │       ├── InvalidPhaseActionException.java
    │   │       └── NotYourTurnException.java
    │   └── resources/
    │       ├── application.properties
    │       ├── schema.sql
    │       ├── seed.sql
    │       └── static/
    │           ├── index.html
    │           ├── css/
    │           │   └── styles.css
    │           └── js/
    │               ├── api.js
    │               ├── auth.js
    │               ├── game.js
    │               ├── lobby.js
    │               ├── svg-board.js
    │               └── ws.js
    └── test/
        └── java/com/dugoutsanddragons/
            ├── engine/
            │   ├── BattedBallPhysicsTest.java
            │   ├── CardGeneratorTest.java
            │   ├── FieldingResolverTest.java
            │   ├── FixedDiceRoller.java
            │   └── GameEngineTest.java
            └── service/
                ├── AuthServiceTest.java
                ├── GameServiceTest.java
                ├── LoadoutServiceTest.java
                └── LobbyServiceTest.java
```

---

## 3. Layer Responsibilities & Dependency Boundaries

Dependency flow is strictly unidirectional:

- `controller` -> `service`
- `websocket` -> `service`
- `service` -> `repository`, `engine`
- `engine` -> `model`, `exception` _(pure Java only)_
- `repository` -> `model`

### Layer Contracts

1. **Controller Layer (`controller/`):**
   - Exposes REST endpoints under `/api/**`.
   - Binds and validates incoming request DTOs (null checks, length bounds, enum checks).
   - Extracts the authenticated `User` from `HttpServletRequest` attributes populated by `SessionInterceptor`.
   - Delegates all business logic to `service/`. Never imports `repository.*` or `engine.*`.
   - `GlobalExceptionHandler` (`@RestControllerAdvice`) translates all domain and validation exceptions into the uniform `ApiError` JSON structure (`{ "code", "message" }`).

2. **WebSocket Layer (`websocket/`):**
   - Exposes a single authenticated WebSocket endpoint at `/ws`.
   - `AuthHandshakeInterceptor` reads the `DD_SESSION` cookie during the HTTP upgrade handshake, validates it against `sessions`, and stores `userId` and `username` in the `WebSocketSession` attributes. Unauthenticated upgrades are rejected with HTTP `401`.
   - `PresenceRegistry` maintains a thread-safe `ConcurrentHashMap<Long, PlayerPresence>` mapping connected users to active WebSocket sessions and room state (`IN_LOBBY` vs. `IN_GAME:{gameId}`).
   - `GameWebSocketHandler` and `WsMessageRouter` validate room membership, delegate chat persistence to `ChatService`, and route targeted or room-scoped JSON envelopes.

3. **Service Layer (`service/`):**
   - Owns all `@Transactional` boundaries and database row-locking orchestration.
   - Bridges `repository/` and `engine/`: loads entities from MySQL, constructs immutable engine inputs, invokes `GameEngine` or `CardGenerator`, writes updated snapshots and events back to MySQL, and emits WebSocket notifications strictly after commit (or via transaction synchronization).

4. **Engine Layer (`engine/`):**
   - Pure Java with zero Spring annotations, zero servlet imports, zero SQL/JDBC imports, and zero direct `java.util.Random` calls.
   - All randomness flows through `DiceRoller` (`SecureDiceRoller` in production, `FixedDiceRoller` in unit tests).
   - Implements every formula, rule, and illegal-move invariant specified in `docs/04-game-rules.md`.

5. **Repository Layer (`repository/`):**
   - Executes explicit SQL queries via `JdbcTemplate` with `?` parameter placeholders only.
   - Uses dedicated `RowMapper` methods and Jackson `ObjectMapper` for JSON column serialization (`payload_json`, `pending_pitch_json`, `dice_log_json`, `telemetry_json`).
   - Exposes explicit locking reads (`SELECT ... FOR UPDATE`) for `registration_nonces` and `game_state`.

---

## 4. Authentication & Security Lifecycle

### 4.1 Custom Registration Nonce Flow

1. User navigates to the registration view; `auth.js` calls `GET /api/auth/nonce`.
2. `NonceService` generates a 256-bit `SecureRandom` hex string (64 chars), captures the client's IP address and `User-Agent` header, sets `expires_at = NOW() + 10 minutes`, and inserts a row into `registration_nonces`.
3. Browser submits `{ username, password, nonce }` to `POST /api/auth/register`.
4. Inside a `@Transactional` block, `NonceService` executes `SELECT * FROM registration_nonces WHERE nonce_token = ? FOR UPDATE` and verifies all five conditions: row exists, unused, unexpired, IP matches, and User-Agent matches.
5. On failure, throws `InvalidNonceException` (HTTP `400`, `code = "INVALID_NONCE"`).
6. On success, immediately updates `used = TRUE`, hashes the password with `BCryptPasswordEncoder`, and inserts the `users` row. Starter-kit provisioning is deferred to commit 6, when `LoadoutService` is introduced; registration must not depend on that service during commit 2.

### 4.2 Session Enforcement

1. `POST /api/auth/login` verifies the username and BCrypt password hash.
2. Generates a 256-bit `SecureRandom` hex session token, inserts it into `sessions` with a 24-hour TTL, and sets the cookie `DD_SESSION=<token>; Path=/; HttpOnly; SameSite=Lax; Max-Age=86400`.
3. `SessionInterceptor` intercepts all `/api/**` requests except `/api/auth/nonce`, `/api/auth/register`, and `/api/auth/login`.
4. Valid sessions resolve the `User` and attach it as `request.setAttribute("authUser", user)`. Missing, unknown, or expired sessions return HTTP `401` with `{ "code": "UNAUTHORIZED", "message": "Authentication required." }`.

---

## 5. Hybrid AJAX + WebSocket Synchronization Pattern

WebSockets carry bidirectional chat, lobby presence, challenge notifications, and lightweight state-change signals. REST/Fetch carries all authoritative game state reads, move submissions, loadout edits, and authentication operations.

### Turn Sync Sequence

1. Active player submits a move via `POST /api/games/{gameId}/move` using `fetch()`.
2. `GameService` acquires `SELECT * FROM game_state WHERE game_id = ? FOR UPDATE`, executes `GameEngine.applyMove(...)`, updates `game_state`, inserts a `game_events` record, updates `games` if finished, and commits.
3. Post-commit, `GameService` pushes a lightweight `GAME_STATE_UPDATED` ping to both participants in `game:{gameId}` (or `GAME_OVER` if the match ended).
4. Both clients receive the ping and execute `fetch('/api/games/42/state')`.
5. `GameService` returns a viewer-specific `GameStateViewDTO`, redacting hidden pending pitch details from the batter during `AWAITING_SWING`.
6. `game.js` and `svg-board.js` update the HUD, stat cards, play-by-play log, and SVG animations driven by `latestEvent.telemetry`.

### Room Isolation Rules

- **Lobby Room (`LOBBY`):** Only users with no `ACTIVE` game may join the lobby room or send lobby chat. Messages persist with `room_type = 'LOBBY'`, `game_id = NULL` and broadcast exclusively to `IN_LOBBY` sockets.
- **Game Room (`game:{gameId}`):** The server verifies participant membership before allowing `JOIN_GAME` or `CHAT_SEND` for `roomType = "GAME"`. Messages persist with `room_type = 'GAME'`, `game_id = {gameId}` and broadcast exclusively to the two players.

---

## 6. Concurrency, Reload Recovery & End-of-Game Flow

- **Pessimistic Row Locking:** All writes to `game_state` (`submitMove`, `concedeGame`) acquire `SELECT ... FOR UPDATE` inside `@Transactional`. Rapid double-clicks or concurrent requests serialize cleanly; the second request observes the advanced turn/phase and fails with `403 NOT_YOUR_TURN` or `400 INVALID_PHASE_ACTION`.
- **Page Reload Recovery:** On `index.html` startup, `auth.js` calls `GET /api/auth/me`. A `401` shows `#view-auth`; an active game opens `/ws`, sends `JOIN_GAME`, and hydrates `/state` and `/chat`; otherwise the client opens `/ws`, sends `JOIN_LOBBY`, and hydrates lobby state, cards, and loadout.
- **Concede & Winner Notification:** Concession marks `games.status = 'CONCEDED'`, sets `winner_user_id = opponentId`, broadcasts `GAME_OVER`, and shows the winner/loser modal with post-match rewards. Return-to-Lobby transitions presence back to `IN_LOBBY`.

---

## 7. Frontend Compound Document Architecture

`src/main/resources/static/index.html` hosts three mutually exclusive view containers (`#view-auth`, `#view-lobby`, `#view-game`) controlled by modular vanilla ES6 scripts:

- **`api.js`:** Central `apiRequest(method, path, body)` wrapper around `fetch()` with same-origin credentials, JSON serialization, automatic `401` redirect, and structured error banner display.
- **`ws.js`:** Manages the native WebSocket connection to `/ws`, automatic reconnect, outbound JSON envelope dispatch, and event listeners by `type`.
- **`auth.js`:** Handles login, registration, nonce fetching/refreshing, and initial `/api/auth/me` routing.
- **`lobby.js`:** Renders live online player presence, challenge initiation and accept/decline modal, persistent lobby chat (`textContent` only), and the 30-point loadout editor.
- **`svg-board.js`:** Owns `<svg id="baseball-field">`, dynamically computes and renders the outfield fence `<path>` and warning track from the active StadiumCard's five polar fence coordinates, applies `svgThemeKey` CSS variables, updates base runner tokens and count lights, and animates pitch flight, batted-ball trajectories, and baserunning.
- **`game.js`:** Renders active batter and pitcher D&D cards, effective stats, stamina, turn indicator, pitch arsenal/basic play/tactical hand trays, play-by-play dice and EV/LA telemetry, isolated game chat, Concede, and the end-game reward modal.

### Cross-Browser & Security Checklist

- Standard ES6 modules, native `fetch()`, native `WebSocket`, and standard SVG 1.1 DOM APIs (`createElementNS`) support Chrome, Firefox, Safari, and Edge.
- Zero `innerHTML` with dynamic data; all user/server strings are inserted via `textContent`.
- All input fields are validated client-side for UX and server-side for authority.
