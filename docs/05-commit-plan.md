# 05 — Incremental Commit Plan

Every commit below is a scoped engineering ticket. Before writing code for any ticket, the agent must follow the workflow in `AGENTS.md`: read only the listed **Inputs**, present a **Pre-Flight Plan**, wait for approval, implement within scope, run tests, and provide a 5-bullet walkthrough.

## Commit 0: `docs: seed architecture, schema, api, game rules, and commit plan`

- **Status:** Baseline seed commit.
- **Files:** `AGENTS.md`, `docs/01-architecture.md`, `docs/02-database-schema.md`, `docs/03-api-and-websockets.md`, `docs/04-game-rules.md`, `docs/05-commit-plan.md`.

## Commit 1: `chore: scaffold Spring Boot app, MySQL schema, and static shell`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/02-database-schema.md`
- **Scope:** Create `pom.xml`; application bootstrap/configuration; package directories; `ApiError`; `GlobalExceptionHandler`; `schema.sql`; `seed.sql`; and the static shell (`index.html`, `styles.css`, `api.js`).
- **Out of Scope:** Auth logic, WebSockets, game engine math, UI feature scripts.
- **Acceptance:** `mvn test` passes; the application boots cleanly against MySQL and initializes schema and seed rows idempotently.

## Commit 2: `feat(auth): custom registration nonce, BCrypt accounts, and session interceptor`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/02-database-schema.md`, `docs/03-api-and-websockets.md`
- **Scope:** Implement nonce, user, and session repositories/services, auth endpoints, and session interceptor.
- **Acceptance:** Tests cover valid registration/login/logout, expired/replayed/mismatched nonces, duplicate usernames, and unauthenticated `/api/auth/me`.

## Commit 3: `feat(ui): login and registration views with nonce lifecycle`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/03-api-and-websockets.md`
- **Scope:** Implement `auth.js` and wire authentication views, nonce lifecycle, structured errors, and reload routing.

## Commit 4: `feat(chat): WebSocket server, lobby presence, and persistent lobby chat`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/02-database-schema.md`, `docs/03-api-and-websockets.md`
- **Scope:** Implement WebSocket authentication, presence, routing, chat persistence, `ws.js`, and initial lobby UI.

## Commit 5: `feat(engine): pure Java card generator, stats calculator, and 5-stage physics engine`

- **Inputs:** `AGENTS.md`, `docs/04-game-rules.md`
- **Scope:** Implement the pure-Java engine package, injectable dice, typed exceptions, deterministic generator/stat/physics/match tests, and all rules in the game specification.

## Commit 6: `feat(loadout): card collection, starter kit generation, and lobby loadout editor`

- **Inputs:** `AGENTS.md`, `docs/02-database-schema.md`, `docs/03-api-and-websockets.md`, `docs/04-game-rules.md`
- **Scope:** Implement card/loadout repositories and service/controller, starter kit generation, and the lobby loadout editor.

## Commit 7: `feat(lobby): player challenge workflow and atomic match initialization`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/02-database-schema.md`, `docs/03-api-and-websockets.md`
- **Scope:** Implement challenges, lobby endpoints, immutable match snapshots, initial game state, presence transition, and challenge UI.

## Commit 8: `feat(game): transactional move execution, state redaction, and WS sync pings`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/02-database-schema.md`, `docs/03-api-and-websockets.md`, `docs/04-game-rules.md`
- **Scope:** Implement game repositories/service/controller, row locking, redaction, rewards, and post-commit WebSocket state/game-over pings.

## Commit 9: `feat(svg): parametric SVG stadium field and AJAX game board hydration`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/03-api-and-websockets.md`, `docs/04-game-rules.md`
- **Scope:** Implement the parametric SVG board and AJAX game hydration/actions.

## Commit 10: `feat(game-chat): isolated game chat rooms, reload recovery, and end-game flow`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/03-api-and-websockets.md`
- **Scope:** Enforce room isolation, game chat UI, concession/end flow, and reload recovery.

## Commit 11: `feat(polish): SVG kinematics animations, cross-browser styling, and security hardening`

- **Inputs:** `AGENTS.md`, `docs/01-architecture.md`, `docs/04-game-rules.md`
- **Scope:** Implement SVG animations, visual polish, four-browser verification, and final security/break-it audit.
