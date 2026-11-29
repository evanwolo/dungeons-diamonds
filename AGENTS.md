# AGENTS.md — Dugouts & Dragons Engineering Contract

This repository uses **documentation-driven agentic coding**. Every feature, schema, endpoint, and rule is specified in `docs/` before implementation begins. You are strictly bound to implement only what the active commit ticket and referenced specification documents define.

---

## 1. Mandatory Per-Commit Workflow

For every commit ticket in `docs/05-commit-plan.md`, execute these steps in order:

1. **Context Pinning:** Read `AGENTS.md`, the assigned commit ticket in `docs/05-commit-plan.md`, and the exact `docs/*.md` files listed under that ticket's Inputs.
2. **Pre-Flight Plan (Stop Before Coding):** Output a concise plan listing every file to create or modify, the public classes/methods to add, and the tests to write. Wait for explicit approval before editing or creating files.
3. **Scoped Implementation:** Implement only what is specified in the approved plan. Do not refactor unrelated files, add speculative features, or jump ahead to later commits.
4. **No Silent Spec Drift:** If you encounter a missing database column, ambiguous API field, or edge case not covered in `docs/`, **stop and ask** to update the relevant spec document before coding a workaround. Never invent undocumented table columns, endpoint paths, or JSON keys.
5. **Verification & Walkthrough:** Run the test suite (`mvn test`) and provide a 5-bullet post-implementation walkthrough covering:
   - Files created or modified
   - End-to-end data flow across layers
   - Security and validation checks enforced
   - Edge cases covered by tests
   - Any documentation updates required to keep `docs/` in sync

---

## 2. Hard Architectural & Layering Rules

Dependency flow is strictly unidirectional:

`controller / websocket` -> `service` -> `repository`
`service` -> `engine`

- **Controllers (`controller/`):** Handle HTTP routing, request DTO binding/validation, extracting authenticated user context from request attributes, and returning HTTP responses. Zero SQL, zero game math, and zero direct repository calls.
- **WebSockets (`websocket/`):** Handle socket lifecycle, session-verified handshakes, room membership checks, and JSON message routing. Delegate persistence and domain logic to `service/`.
- **Services (`service/`):** Own `@Transactional` boundaries, row-level locking orchestration, authentication/session logic, matchmaking, and chat persistence. Coordinate between `repository/` and `engine/`.
- **Game Engine (`engine/`):** **Pure Java only.** Zero Spring annotations, zero `javax`/`jakarta` servlet imports, zero SQL/JDBC imports, and zero direct `java.util.Random` calls (all randomness must flow through the injectable `DiceRoller` interface for deterministic testing).
- **Repositories (`repository/`):** Data access only using Spring `JdbcTemplate`. Zero business rules or HTTP concerns.

---

## 3. Database & Security Invariants

- **Prepared Statements Only:** Every SQL query must use parameterized `?` placeholders via `JdbcTemplate`. String concatenation of user input or dynamic values into SQL is strictly forbidden.
- **Server-Side Authority:** Never trust client-supplied turn indicators, card stats, dice rolls, or user IDs. Derive `userId` exclusively from the validated server-side session.
- **Uniform Error Contract:** All REST errors must be handled by `GlobalExceptionHandler` and return:
  ```json
  {
    "code": "MACHINE_READABLE_CODE",
    "message": "Clear, human-readable feedback for the user."
  }