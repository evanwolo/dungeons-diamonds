# 03 — REST API & WebSocket Protocol Specification

This document is the exact wire contract between the Spring Boot backend and the vanilla JS frontend. Do not invent undocumented endpoints, message types, or JSON keys.

## 1. Global Conventions

- **Content-Type:** `application/json` for all REST requests and responses.
- **Authentication:** `HttpOnly`, `SameSite=Lax` session cookie named `DD_SESSION`; enable `Secure` for HTTPS deployments. The database stores a session digest, not the cookie value.
- **Uniform Error Envelope:** `{ "code": "NOT_YOUR_TURN", "message": "It is currently your opponent's turn to pitch." }` for all `4xx`/`5xx` responses.

## 2. Authentication Endpoints (`/api/auth`)

- `GET /api/auth/nonce` (public): returns `{ "nonce": "64-char-hex-string", "expiresAt": "..." }`. The opaque token identifies a server-side record bound to the request IP and User-Agent, with a ten-minute expiry. The browser does not supply the trusted binding or expiry.
- `POST /api/auth/register` (public): accepts `{ "username", "password", "nonce" }`; validates username (3–24 alphanumeric/underscore), password (at least 8 characters, at most 72 UTF-8 bytes), and nonce binding; returns `201 { "userId", "username" }`; errors include `INVALID_NONCE`, `VALIDATION_ERROR`, and `USERNAME_TAKEN`.
- `POST /api/auth/login` (public): accepts `{ "username", "password" }`; returns `{ "userId", "username", "activeGameId" }` and sets `DD_SESSION`; errors include `INVALID_CREDENTIALS`.
- `POST /api/auth/logout` (protected): deletes the active session, closes its local WebSockets, and clears the cookie; returns `204`. Each auth endpoint has its own request budget (`429 RATE_LIMITED`).
- `GET /api/auth/me` (protected): returns `{ "userId", "username", "activeGameId" }`.

## 3. Collection & Loadout Endpoints

- `GET /api/cards` (protected): returns all owned cards with `id`, `cardType`, `rarity`, `origin`, `name`, `loadoutCost`, `traitCode`, and `payload`.
- `GET /api/loadout` (protected): returns `{ totalCost, maxCost, slots }`, with `maxCost = 30`.
- `PUT /api/loadout` (protected): accepts `{ slots }` and atomically replaces the current loadout. Returns the same summary as GET or `400 INVALID_LOADOUT`.
- Each slot is `{ slotType, slotIndex, cardId, attachedToCardId }`. All referenced cards must be owned by the session user. Each slotted card must match its slot type; only equipment has a non-null attachment.
- Assign four distinct `BATTER` cards in indexes 0–3; one `PITCHER` at 0; two to four distinct `PITCH` cards in indexes 0–3; zero to ten distinct `EQUIPMENT` cards in indexes 0–9; one `STADIUM` at 0; and six to ten distinct tactical `PLAY` cards (`tier = TACTICAL`) in `TACTICAL_DECK` indexes 0–9. Slot indexes are unique within each type. Equipment must attach to a batter or pitcher in the same loadout, respect `slotTarget`, and be limited to two pieces per attached card.
- The sum of `loadout_cost` across slotted cards must be at most 30.

### Starter Kit (21 / 30 Points)

- Grant the six seed Basic Play cards (0 points); never slot them.
- Grant and equip Ironworks Field (1 point), three common and one uncommon procedural batter (5 points), one uncommon procedural pitcher (2 points), two common and one rare procedural pitch (5 points), two common procedural equipment cards (2 points), and six common procedural tactical plays (6 points).
- Attach one eligible equipment card to batter slot 0 and the other eligible equipment card to the pitcher. Derive generation seeds deterministically from the user ID and persist each generated card's seed.
- Provision the kit atomically when registering. On a successful login or authenticated `GET /api/auth/me`, backfill only if the account has zero rows in `user_cards`. A concurrent request must not grant a second kit.

## 4. Lobby & Matchmaking Endpoints

- `GET /api/lobby/state` (protected): returns `{ onlinePlayers, pendingChallenges, recentChat }`. Pending challenges are limited to those involving the caller, with `{ challengeId, challengerId, challengerUsername, challengedId, challengedUsername, createdAt }`. Recent chat contains the latest 50 lobby messages, oldest first, using the `CHAT_MESSAGE` payload shape.
- `POST /api/lobby/challenges` (protected): accepts `{ "challengedUserId" }`; returns `201 { "challengeId", "status": "PENDING" }`. Both players must be in the lobby without an active game. Reject self-challenges with `400 SELF_CHALLENGE`, unavailable players with `409 TARGET_UNAVAILABLE`, and an existing pending challenge in either direction with `409 DUPLICATE_CHALLENGE`.
- `POST /api/lobby/challenges/{challengeId}/respond` (protected): accepts `{ "action": "ACCEPT" | "DECLINE" }`; returns `{ status, gameId }`, with `gameId = null` for `DECLINED`. Only the challenged player may respond (`403 FORBIDDEN`); a non-pending challenge returns `409 CHALLENGE_NOT_PENDING`.
- Acceptance rechecks availability (`409 TARGET_UNAVAILABLE`) and both loadouts (`400 INVALID_LOADOUT`). The challenged player is home, supplies the stadium, and pitches first. The game, initial state, roster and tactical snapshots, acceptance, and cancellation of both players' other pending challenges commit atomically. Presence and WebSocket notifications change only after commit.

## 5. Gameplay Endpoints

- `GET /api/games/{gameId}/state` (protected, participant only): returns the authoritative, viewer-specific state. Returns `404 NOT_FOUND` if the game does not exist and `403 FORBIDDEN` if the authenticated user is neither participant.
- `POST /api/games/{gameId}/move` (protected, participant only): pitch payload is `{ "actionType": "PITCH", "pitchCardId", "playCardId" }` with optional `targetRow` and `targetCol` (`1..3` within the 3×3 strike zone); swing payload is `{ "actionType": "BATTER_ACTION", "playCardId" }`; returns `{ "accepted": true, "turnNumber", "gameStatus" }`; errors include `NOT_YOUR_TURN`, `INVALID_PHASE_ACTION`, `ILLEGAL_CARD_USAGE`, and `GAME_FINISHED`.
- `POST /api/games/{gameId}/concede` (protected, participant only): returns `{ "gameId", "status": "CONCEDED", "winnerUserId" }`.
- `GET /api/games/{gameId}/chat` (protected, participant only): returns the latest 50 persisted messages in this game, oldest first, as an array of `CHAT_MESSAGE` payloads. Game chat uses the same nonblank, 500-character limit as lobby chat.

### Viewer-Specific State

- HUD fields: `gameId`, `status`, `winnerUserId`, `homeUserId`, `awayUserId`, `totalInnings`, `turnNumber`, `inning`, `half`, `currentTurnUserId`, `turnPhase`, `outs`, `balls`, `strikes`, `homeScore`, `awayScore`, `bases`, `stadium`, `activeBatter`, `activePitcher`, and `pitcherStamina`. `winnerUserId` is null while active; `turnPhase` is null when the match has ended.
- `bases` is `{ first, second, third }` with nullable runner card IDs. `stadium` is the stadium Card DTO. The active batter and pitcher each use `{ card, effectiveStats }`, with `effectiveStats: { str, dex, con, intStat, wis, cha }`; `pitcherStamina` is `{ current, max }`.

- `viewerSide` is `HOME` or `AWAY`. `isViewerTurn` is true only when `status == ACTIVE` and `currentTurnUserId` is the viewer.
- Never expose `pending_pitch_json` or the pending pitch itself to either participant.
- `pitcherArsenal` is the active pitcher's slotted pitches, each `{ id, name, rarity, traitCode, payload }`, for the defending viewer (home in the top half, away in the bottom). For the batting viewer, it is `[]`.
- `basicPlays` contains the three Basic Play cards for the viewer's role in the current half: defense for the pitching viewer, offense for the batting viewer.
- `tacticalHand` contains only the viewer's own 0–3 tactical cards in the `HAND` zone. Never expose the opponent's hand or deck.
- `scoutingHint` is the Stage 2 passive hint for the batting viewer during `ACTIVE / AWAITING_SWING`, or `null` if perception failed. It is `null` in all other cases.
- `latestEvent` is the most recent resolved pitch, with `{ turnNumber, inning, half, outcomeCode, outcomeText, diceLog, telemetry }`, or `null` before any resolution.
- `recentEvents` contains up to 15 resolved events, newest first, each `{ turnNumber, inning, half, outcomeCode, outcomeText }`.
- `postMatchRewards` contains only the viewer's reward Card DTOs for this game, loaded via `reward_game_id = gameId AND user_id = viewerUserId`. It is `[]` while active or if the viewer received no rewards.

### Post-Match Rewards

Award rewards once, in the same transaction that locks `game_state` with `SELECT ... FOR UPDATE` and transitions an `ACTIVE` game to `FINISHED` or `CONCEDED`. Normal finishes and concessions from inning 2 onward qualify only if the same two players have not already earned rewards together in the previous 24 hours, regardless of home/away order. An unrewarded match does not restart the window.

| Recipient | Cards | Common | Uncommon | Rare | Epic |
| --------- | ----: | -----: | -------: | ---: | ---: |
| Winner    |     3 |    40% |      30% |  20% |  10% |
| Runner-up |     1 |    55% |      25% |  13% |   7% |

Each card independently draws a uniform card type across all six types, and uses `CardGenerator` with a secure random seed persisted in `cards.generation_seed`. Store the card with `origin = 'PROCEDURAL'` and the associated ownership row with `source = 'MATCH_REWARD'` and `reward_game_id = gameId`.

## 6. WebSocket Protocol (`/ws`)

Authenticated with the `DD_SESSION` cookie during the HTTP upgrade. Sessions are rechecked before routing inbound frames and before sending broadcasts; revoked or expired recipients are closed. Frames are UTF-8 JSON objects shaped as `{ "type": "...", "payload": { ... } }`.

The default limits are 500 connections per server and three per account. A maintenance pass every five seconds closes connections that have not joined an authorized room within 15 seconds, or whose session has expired or been revoked.

Each `onlinePlayers` entry is `{ "userId", "username" }`. Lobby chat requires a nonblank message of at most 500 characters; lobby messages have no associated game and broadcast with `"gameId": null`. Use `WS_ERROR` with `VALIDATION_ERROR` for malformed or unsupported frames and invalid chat text, and `ROOM_ACCESS_DENIED` for denied room access.

### Client → Server

| `type`       | `payload`              | Server Action                                                              |
| ------------ | ---------------------- | -------------------------------------------------------------------------- | ----------------------------------------------------- |
| `JOIN_LOBBY` | `{}`                   | Enters `IN_LOBBY`; rejects users with an active game; broadcasts presence. |
| `JOIN_GAME`  | `{ "gameId": 42 }`     | Verifies participant membership and binds to `game:42`.                    |
| `CHAT_SEND`  | `{ "roomType": "LOBBY" | "GAME", "gameId": 42, "message": "..." }`                                  | Validates room access, persists, and broadcasts chat. |

### Server → Client

| `type`               | `payload`                                                                      | Recipients                                 |
| -------------------- | ------------------------------------------------------------------------------ | ------------------------------------------ | ----------------- |
| `PRESENCE_UPDATE`    | `{ "onlinePlayers": [ ... ] }`                                                 | All lobby sockets                          |
| `CHAT_MESSAGE`       | `{ "id", "roomType", "gameId", "userId", "username", "message", "createdAt" }` | Target room                                |
| `CHALLENGE_RECEIVED` | `{ "challengeId", "challengerId", "challengerUsername", "createdAt" }`         | Challenged user                            |
| `CHALLENGE_DECLINED` | `{ "challengeId", "challengedUsername" }`                                      | Challenger                                 |
| `GAME_STARTED`       | `{ "gameId": 42 }`                                                             | Both participants                          |
| `GAME_STATE_UPDATED` | `{ "gameId": 42, "turnNumber": 5 }`                                            | Both participants; triggers REST hydration |
| `GAME_OVER`          | `{ "gameId": 42, "status": "FINISHED"                                          | "CONCEDED", "winnerUserId": 15 }`          | Both participants |
| `WS_ERROR`           | `{ "code": "ROOM_ACCESS_DENIED", "message": "..." }`                           | Originating socket                         |
