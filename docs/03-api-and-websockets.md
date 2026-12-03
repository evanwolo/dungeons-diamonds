# 03 — REST API & WebSocket Protocol Specification

This document is the exact wire contract between the Spring Boot backend and the vanilla JS frontend. Do not invent undocumented endpoints, message types, or JSON keys.

## 1. Global Conventions

- **Content-Type:** `application/json` for all REST requests and responses.
- **Authentication:** `HttpOnly`, `SameSite=Lax` session cookie named `DD_SESSION`.
- **Uniform Error Envelope:** `{ "code": "NOT_YOUR_TURN", "message": "It is currently your opponent's turn to pitch." }` for all `4xx`/`5xx` responses.

## 2. Authentication Endpoints (`/api/auth`)

- `GET /api/auth/nonce` (public): returns `{ "nonce": "64-char-hex-string", "expiresAt": "..." }`.
- `POST /api/auth/register` (public): accepts `{ "username", "password", "nonce" }`; validates username (3–24 alphanumeric/underscore), password (at least 8 characters), and nonce binding; returns `201 { "userId", "username" }`; errors include `INVALID_NONCE`, `VALIDATION_ERROR`, and `USERNAME_TAKEN`.
- `POST /api/auth/login` (public): accepts `{ "username", "password" }`; returns `{ "userId", "username", "activeGameId" }` and sets `DD_SESSION`; errors include `INVALID_CREDENTIALS`.
- `POST /api/auth/logout` (protected): deletes the active session and clears the cookie; returns `204`.
- `GET /api/auth/me` (protected): returns `{ "userId", "username", "activeGameId" }`.

## 3. Collection & Loadout Endpoints

- `GET /api/cards` (protected): returns all owned cards with `id`, `cardType`, `rarity`, `origin`, `name`, `loadoutCost`, `traitCode`, and `payload`.
- `GET /api/loadout` (protected): returns `totalCost`, `maxCost`, stadium, pitcher, batter, pitch, equipment, and tactical deck assignments.
- `PUT /api/loadout` (protected): validates ownership, required slot counts (4 batters, 1 pitcher, 2–4 pitches, at most 2 equipment per player, 1 stadium, 6–10 tactical plays), and `totalCost <= 30`; returns the updated summary or `400 INVALID_LOADOUT`.

## 4. Lobby & Matchmaking Endpoints

- `GET /api/lobby/state` (protected): returns online players, pending challenges, and recent lobby chat.
- `POST /api/lobby/challenges` (protected): accepts `{ "challengedUserId" }`; returns `201 { "challengeId", "status": "PENDING" }`; rejects `SELF_CHALLENGE`, `TARGET_UNAVAILABLE`, and `DUPLICATE_CHALLENGE`.
- `POST /api/lobby/challenges/{challengeId}/respond` (protected): accepts `{ "action": "ACCEPT" | "DECLINE" }`; returns status and game ID; rejects `FORBIDDEN` and `CHALLENGE_NOT_PENDING`.

## 5. Gameplay Endpoints

- `GET /api/games/{gameId}/state` (protected, participant only): returns the authoritative, viewer-tailored state including turn, count, bases, stadium, active cards, legal plays, scouting hint, latest/recent events, and rewards. During `AWAITING_SWING`, the batting player never receives `pending_pitch_json` or pitcher arsenal selection details.
- `POST /api/games/{gameId}/move` (protected, participant only): pitch payload is `{ "actionType": "PITCH", "pitchCardId", "playCardId" }`; swing payload is `{ "actionType": "BATTER_ACTION", "playCardId" }`; returns `{ "accepted": true, "turnNumber", "gameStatus" }`; errors include `NOT_YOUR_TURN`, `INVALID_PHASE_ACTION`, `ILLEGAL_CARD_USAGE`, and `GAME_FINISHED`.
- `POST /api/games/{gameId}/concede` (protected, participant only): returns `{ "gameId", "status": "CONCEDED", "winnerUserId" }`.
- `GET /api/games/{gameId}/chat` (protected, participant only): returns persisted game chat messages.

## 6. WebSocket Protocol (`/ws`)

Authenticated with the `DD_SESSION` cookie during the HTTP upgrade. Frames are UTF-8 JSON objects shaped as `{ "type": "...", "payload": { ... } }`.

Each `onlinePlayers` entry is `{ "userId", "username" }`. Lobby chat requires a nonblank message of at most 500 characters; lobby messages have no associated game and broadcast with `"gameId": null`. Use `WS_ERROR` with `VALIDATION_ERROR` for malformed or unsupported frames and invalid chat text, and `ROOM_ACCESS_DENIED` for denied room access.

### Client → Server

| `type` | `payload` | Server Action |
| --- | --- | --- |
| `JOIN_LOBBY` | `{}` | Enters `IN_LOBBY`; rejects users with an active game; broadcasts presence. |
| `JOIN_GAME` | `{ "gameId": 42 }` | Verifies participant membership and binds to `game:42`. |
| `CHAT_SEND` | `{ "roomType": "LOBBY" | "GAME", "gameId": 42, "message": "..." }` | Validates room access, persists, and broadcasts chat. |

### Server → Client

| `type` | `payload` | Recipients |
| --- | --- | --- |
| `PRESENCE_UPDATE` | `{ "onlinePlayers": [ ... ] }` | All lobby sockets |
| `CHAT_MESSAGE` | `{ "id", "roomType", "gameId", "userId", "username", "message", "createdAt" }` | Target room |
| `CHALLENGE_RECEIVED` | `{ "challengeId", "challengerId", "challengerUsername", "createdAt" }` | Challenged user |
| `CHALLENGE_DECLINED` | `{ "challengeId", "challengedUsername" }` | Challenger |
| `GAME_STARTED` | `{ "gameId": 42 }` | Both participants |
| `GAME_STATE_UPDATED` | `{ "gameId": 42, "turnNumber": 5 }` | Both participants; triggers REST hydration |
| `GAME_OVER` | `{ "gameId": 42, "status": "FINISHED" | "CONCEDED", "winnerUserId": 15 }` | Both participants |
| `WS_ERROR` | `{ "code": "ROOM_ACCESS_DENIED", "message": "..." }` | Originating socket |

