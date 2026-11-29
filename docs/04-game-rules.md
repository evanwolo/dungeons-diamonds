# 04 — Game Rules, Unified Card Model & Physics Simulation

This document is the authoritative specification for the pure-Java `com.dugoutsanddragons.engine` package. Every formula, enum, state transition, and illegal-move rule below must be implemented deterministically using the injectable `DiceRoller` interface.

---

## 1. Match Structure & Loadout Constraints

- **Default Match Length:** 3 innings (`totalInnings = 3`). If tied after the bottom of the final regulation inning, play continues into unlimited extra innings until a winner is decided.
- **Walk-Off Rule:** If the home team takes the lead during the `BOTTOM` of the final regulation inning or any extra inning, the game immediately ends (`status = FINISHED`, `winner = homeUserId`).
- **Active Match Loadout (per player):**
  - **4 `BATTER` cards** (ordered slots 0–3, cycling modulo 4).
  - **1 `PITCHER` card** (with `maxStamina`).
  - **Up to 4 `PITCH` cards** slotted into the pitcher's arsenal (minimum 2 required).
  - **Up to 2 `EQUIPMENT` cards** per player card (`BATTER` or `PITCHER`).
  - **1 `STADIUM` card** (the home player's equipped stadium governs the match and is locked into `games.stadium_card_id` at match start).
  - **6–10 Tactical `PLAY` cards** forming the player's match deck (3-card hand dealt at match start; draw 1 card at the start of each half-inning up to max hand size of 3; reshuffle discard if empty).
  - **Basic `PLAY` cards** (always available, 0 loadout cost, never discarded):
    - Defense (Pitching): `ATTACK_ZONE`, `PAINT_CORNERS`, `CHASE_PITCH`
    - Offense (Batting): `CONTACT_SWING`, `POWER_SWING`, `TAKE_PITCH`
- **Loadout Point Cap:** Total `loadout_cost` across all equipped non-basic cards (4 batters, 1 pitcher, pitches, equipment, stadium, tactical deck) must be less than or equal to **30 points**.

---

## 2. Unified Card Model & Rarity System

All game entities share the `Card` model differentiated by `CardType`: `BATTER`, `PITCHER`, `PITCH`, `EQUIPMENT`, `PLAY`, `STADIUM`.

### 2.1 Rarity Tiers & Budgets

| Rarity | Origin | Loadout Cost | Player Stat Total (6 stats) | Procedural Affixes | Reward Pack Weight |
| :--- | :--- | :---: | :---: | :---: | :---: |
| `COMMON` | `PROCEDURAL` *(or Basic Play)* | 1 *(0 for Basic Play)* | 64–68 | 0 | 55% |
| `UNCOMMON` | `PROCEDURAL` | 2 | 69–73 | 0–1 | 25% |
| `RARE` | `PROCEDURAL` | 3 | 74–78 | 1 | 13% |
| `EPIC` | `PROCEDURAL` | 4 | 79–83 | 1–2 | 5% |
| `LEGENDARY` | `CURATED` *(Set Cards Only)* | 6 | 84–88 | 1 Signature Trait | 2% |

### 2.2 Card Type Payloads (`payload_json`)

1. **`BATTER`:** `{ str, dex, con, intStat, wis, cha, handedness ("L"|"R"|"S"), baseSpeedFtPerSec (24.0–30.0), equipmentSlots (2), affixes[] }`
2. **`PITCHER`:** `{ str, dex, con, intStat, wis, cha, handedness ("L"|"R"), maxStamina (65–100), arsenalSlots (4), equipmentSlots (2), affixes[] }`
3. **`PITCH`:** `{ pitchClass ("FASTBALL"|"BREAKING"|"OFFSPEED"), baseVeloMph (72.0–99.0), baseSpinRpm (1200–3100), hBreakIn (-20.0..20.0), vBreakIn (-20.0..20.0), staminaCost (3–6), primaryStat ("STR"|"DEX"|"INT"), stuffMod (-2..5), commandMod (-2..5), affixes[] }`
4. **`EQUIPMENT`:** `{ slotTarget ("BATTER"|"PITCHER"|"ANY"), statBonuses: { str, dex, con, intStat, wis, cha }, evBonusMph, spinBonusRpm, contactBonus, commandBonus, staminaCostDelta, affixes[] }`
5. **`PLAY`:** `{ side ("OFFENSE"|"DEFENSE"), tier ("BASIC"|"TACTICAL"), playCode, contactMod, evModMph, laBiasDeg, commandMod, stuffMod, specialRule (nullable: "STEAL"|"HIT_AND_RUN"|"BUNT"|"INFIELD_IN"|"PITCHOUT"|"MOUND_VISIT"|"AMBUSH_FASTBALL") }`
6. **`STADIUM`:** `{ lfLineDistFt, lfAlleyDistFt, cfDistFt, rfAlleyDistFt, rfLineDistFt, lfWallHeightFt, cfWallHeightFt, rfWallHeightFt, airDensityFactor (0.80–1.10), windSpeedMph (0.0–15.0), windDirectionDeg (0–359, 0 = out to CF, 180 = in from CF), surfaceType ("NATURAL_GRASS"|"FAST_TURF"|"HARDPACK_DIRT"), groundballSpeedMod (0.90–1.15), outfieldRangeMod (0.90–1.10), homeCrowdChaMod (0–2), pitchRecognitionMod (-2..1), svgThemeKey }`

### 2.3 Procedural Generator (`CardGenerator`)

- Takes `(CardType, Rarity, long seed)` and rejects `Rarity.LEGENDARY` (`IllegalArgumentException` — Legendaries are strictly curated).
- Selects an archetype for the `CardType` (e.g., `POWER_HITTER`, `FLAMETHROWER`, `LAUNCHPAD_STADIUM`), distributes the rarity's stat budget by archetype weights, applies bounded variance, clamps all values to legal physical ranges, rolls affixes from the `CardAffix` enum, and synthesizes a deterministic display name.

### 2.4 Curated Legendary Signature Traits (`trait_code`)

Implemented as explicit enum hooks in `MatchupResolver`, `BattedBallPhysics`, and `FieldingResolver`:

- `CALLED_SHOT` *(Batter)*: Once per match, `POWER_SWING` gains `+3` Contact and `+5.0 mph` EV if the pitch lands in the Heart of the Zone.
- `PAINT_THE_BLACK` *(Pitcher)*: Shadow/Edge zone pitches gain `+2` Stuff and never drift into Heart on a Mistake command roll.
- `BOTTOM_FALLS_OUT` *(Pitch)*: Forces `-10.0°` Launch Angle shift and doubles Chase penalty (`-8` instead of `-4`) if swung at outside the zone.
- `CRUSH_MISTAKES` *(Equipment)*: Pitches landing in the Heart of the Zone suffer `-2` Stuff against the equipped batter.
- `WALL_CAROM` *(Stadium)*: Balls striking the LF wall without clearing it hold runners with `DEX < 14` to a Single instead of a Double.

---

## 3. Effective Stats & Pitcher Fatigue

For any active batter or pitcher, `CardStatsCalculator` computes:

$$\text{EffectiveStat} = \text{BaseStat} + \sum \text{EquippedCard.statBonus}$$

$$\text{Mod}(s) = \left\lfloor \frac{\text{EffectiveStat}(s) - 10}{2} \right\rfloor$$

**Pitcher Fatigue:**

- Each thrown pitch reduces `currentStamina` by `max(1, pitch.staminaCost + equip.staminaCostDelta)`, clamped at `0`.
- Fatigue threshold percentage: `ThresholdPct = clamp(30 - 2 × Mod(CON), 15, 40)`.
- Let `staminaPct = (currentStamina * 100.0) / maxStamina`.
  - If `staminaPct >= ThresholdPct`: `fatiguePenalty = 0`, `fatigueVeloDrop = 0.0`.
  - If `staminaPct < ThresholdPct`:
    - `ratio = (ThresholdPct - staminaPct) / ThresholdPct` (in `(0.0, 1.0]`)
    - `fatiguePenalty = ceil(ratio * 4)` (1 to 4 penalty on Command and Stuff rolls)
    - `fatigueVeloDrop = ratio * 5.0` mph (up to 5.0 mph velocity loss)

---

## 4. Turn State Machine & Illegal Move Validation

Each pitch is a strict two-turn cycle stored in `game_state`:

1. **`AWAITING_PITCH`:**
   - Active actor: Defending player (`homeUserId` during `TOP`, `awayUserId` during `BOTTOM`).
   - Legal payload: `pitchCardId` (must exist in pitcher's active arsenal) + `playCardId` (must be a `DEFENSE` Basic Play or a `DEFENSE` Tactical Play currently in the player's hand).
   - Special rule `MOUND_VISIT`: If played, restores `+15` pitcher stamina (capped at `maxStamina`) before executing the pitch.
   - Transition: Saves resolved `PendingPitch`, discards tactical play if used, flips `currentTurnUserId` to the batting player, sets `turnPhase = AWAITING_SWING`.
2. **`AWAITING_SWING`:**
   - Active actor: Batting player (`awayUserId` during `TOP`, `homeUserId` during `BOTTOM`).
   - Legal payload: `playCardId` (must be an `OFFENSE` Basic Play or an `OFFENSE` Tactical Play currently in the player's hand).
   - Transition: Resolves Stages 2–5, clears `PendingPitch`, records `GameEvent`, updates count/outs/bases/score/inning, and sets the next `currentTurnUserId` and `turnPhase = AWAITING_PITCH` (or `FINISHED` on game end).

### Typed Domain Exceptions (Illegal Moves)

- `GameFinishedException` (HTTP 400): Game status is `FINISHED` or `CONCEDED`.
- `NotYourTurnException` (HTTP 403): `actorUserId != state.currentTurnUserId`.
- `InvalidPhaseActionException` (HTTP 400): Wrong action payload for current `turnPhase` (e.g., submitting a swing during `AWAITING_PITCH`).
- `IllegalCardUsageException` (HTTP 400): `pitchCardId` not in pitcher's arsenal, or `playCardId` wrong side (`OFFENSE`/`DEFENSE`) or not in player's hand/basic set.

---

## 5. Five-Stage Simulation Pipeline

### Stage 1: Pitch Generation & 5×5 Zone Command (`AWAITING_PITCH`)

1. **Pitch Kinematics:**
   - `PitchVelo = pitch.baseVeloMph + (1.5 × Mod(STR)) + equipVelo - fatigueVeloDrop + U(-1.5, +1.5)`
   - `PitchSpin = pitch.baseSpinRpm + (80 × Mod(DEX)) + equipSpin + U(-75, +75)`
   - `EffectiveBreak = sqrt(hBreak² + vBreak²) × stadium.airDensityFactor`
   - Air-density stuff modifier: `+1` if `airDensityFactor >= 1.05` and breaking pitch; `-1` if `airDensityFactor <= 0.88` and breaking pitch.
2. **Command Roll:**
   - `CommandRoll = d20 + Mod(WIS) + pitch.commandMod + play.commandMod + equipCommand - fatiguePenalty`
   - Zone Band outcomes on the **5×5 Grid** (rows 0–4 top-to-bottom, cols 0–4 left-to-right; inner 3×3 = rows 1–3, cols 1–3):
     - **Nat 20 or Roll >= 18:** `DOTTED` (lands on intended Shadow/Edge cell; `+3` Stuff bonus).
     - **12–17:** `TARGET` (lands in intended band: `ATTACK_ZONE` -> `HEART` or `SHADOW`; `PAINT_CORNERS` -> `SHADOW`; `CHASE_PITCH` -> `CHASE`).
     - **6–11:** `MISTAKE` (`ATTACK_ZONE` drifts to `HEART` with `-2` Stuff; `PAINT_CORNERS` drifts to `CHASE` or `HEART` 50/50 unless `PAINT_THE_BLACK`; `CHASE_PITCH` drifts to `CHASE`).
     - **2–5:** `MISSED_SPOT` (`ATTACK_ZONE` becomes `HEART` "Meatball" with `-4` Stuff; `PAINT_CORNERS`/`CHASE_PITCH` becomes `BALL` outside zone).
     - **Nat 1:** `WILD_PITCH` (automatic Ball; if runners on base, all runners advance 1 base immediately when resolved).

### Stage 2: Passive Scouting & Take Pitch (`AWAITING_SWING`)

- **Passive Scouting Hint** (computed for batter's `GameStateViewDTO` without exposing exact card):
  - Batter Perception: `10 + Mod(INT) + Mod(WIS) + stadium.pitchRecognitionMod`.
  - Pitcher Deception: `12 + pitch.stuffMod`.
  - If Perception >= Deception, DTO includes a hint string: `"High velocity read"` (`FASTBALL`), `"Sharp breaking spin"` (`BREAKING`), or `"Offspeed deceleration"` (`OFFSPEED`). Otherwise `null`.
- **Steal / Pitchout Resolution (Pre-Contact):**
  - If offense played `STEAL` or `HIT_AND_RUN` with a runner on 1B or 2B:
    - If defense played `PITCHOUT`: Runner is automatically **Caught Stealing** (1 out).
    - Otherwise: Runner rolls `d20 + Mod(DEX)` vs. Pitcher/Catcher `d20 + Mod(WIS) + floor((PitchVelo - 85) / 5)`. Runner wins -> advances 1 base; Defense wins -> **Caught Stealing**.
- **If Batter Plays `TAKE_PITCH`:**
  - `HEART`: Called Strike.
  - `SHADOW` / `DOTTED`: Contested check — Batter `d20 + Mod(WIS)` vs. Pitcher `d20 + Mod(WIS) + (DOTTED ? 2 : 0)`. Batter wins -> Ball; Pitcher wins -> Called Strike.
  - `CHASE` / `BALL` / `WILD_PITCH`: Ball.
  - Update count: 4 Balls = **Walk** (force-advance runners); 3 Strikes = **Strikeout Looking**. End cycle.

### Stage 3: Contact Resolution (On Swing)

1. **Pitcher Stuff Score:** `StuffScore = d20 + Mod(pitch.primaryStat) + pitch.stuffMod + zoneStuffMod + airDensityStuffMod + tunnelBonus + moundPresence - fatiguePenalty`.
2. **Batter Swing Score:** `SwingScore = d20 + Mod(DEX) + play.contactMod + equipContact + recognitionBonus + twoStrikeDurability + rallyPresence - chasePenalty`.
3. **Contact Margin (`Δ = SwingScore - StuffScore`):**
   - **Nat 1 on Swing** or `Δ <= -4`: **Swinging Strike** (3rd strike = Strikeout Swinging).
   - `-3 <= Δ <= -1`: **Foul Ball** (adds strike if `strikes < 2`; if `strikes == 2` and `Δ == -3`, Foul Tip Strikeout).
   - `Δ >= 0` (or **Nat 20 on Swing**, which clamps `Δ = max(Δ, 8)`): **Ball in Play** -> proceed to Stage 4.

### Stage 4: Batted-Ball Kinematics (`BattedBallPhysics`)

1. **Exit Velocity:** `EV = clamp(68.0 + 0.18 × PitchVelo + 2.4 × Mod(STR) + 1.4 × Δ + play.evModMph + equipEvBonus + U(-3.0, +3.0), 50.0, 118.0)`. If `BUNT`, clamp to `[30.0, 48.0]` mph.
2. **Launch Angle:** Base bias is `POWER_SWING = +24°`, `CONTACT_SWING = +13°`, `BUNT = -8°`; apply zone height, vertical break, and precision spread, then clamp to `[-25.0, 75.0]`.
3. **Spray Angle:** `-45°` is LF line, `0°` dead CF, `+45°` RF line; apply handedness pull bias and Gaussian spread, clamped to `[-45°, +45°]`.
4. **Backspin:** `backspinRpm = clamp(1200 + 35 × LA + 0.15 × PitchSpin, -1500, 3500)`.
5. **Stepped Aerodynamic Integrator:** Use `Δt = 0.02 s`, initial position `(0,0,3.0 ft)`, wind-relative drag, Magnus lift, gravity, semi-implicit Euler updates, and at most 500 steps. Record carry distance, hang time, apex, wall height, and landing coordinates.

### Stage 5: Stadium Wall, Fielding & Baserunning (`FieldingResolver`)

1. **Parametric Wall Check:** Piecewise-linearly interpolate the five control angles (`-45°`, `-22.5°`, `0°`, `+22.5°`, `+45°`) for wall distance and height. Clear the wall for **HOME RUN**; otherwise classify as **DOUBLE**, **TRIPLE**, or `WALL_CAROM` **SINGLE**.
2. **In-Play Classification:** Groundballs use effective ground speed and double-play checks; line drives use outfield coverage; fly balls use anchor coverage and sacrifice-fly rules; pop-ups are automatic **POPOUT**.
3. **Baserunner Advancement:** Walks force consecutive bases; singles, doubles, triples, home runs, and sacrifice flies advance or score runners according to the specified speed, outs, and defense conditions.
4. **Half-Inning & Win Transitions:** At three outs, clear bases, reset count, switch halves, and draw one tactical card per player up to a three-card hand. Apply regulation, extra-inning, and walk-off termination rules.

