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

| Rarity      | Origin                         |      Loadout Cost      | Player Stat Total (6 stats) | Procedural Affixes | Reward Pack Weight |
| :---------- | :----------------------------- | :--------------------: | :-------------------------: | :----------------: | :----------------: |
| `COMMON`    | `PROCEDURAL` _(or Basic Play)_ | 1 _(0 for Basic Play)_ |            64–68            |         0          |        55%         |
| `UNCOMMON`  | `PROCEDURAL`                   |           2            |            69–73            |        0–1         |        25%         |
| `RARE`      | `PROCEDURAL`                   |           3            |            74–78            |         1          |        13%         |
| `EPIC`      | `PROCEDURAL`                   |           4            |            79–83            |        1–2         |         5%         |
| `LEGENDARY` | `CURATED` _(Set Cards Only)_   |           6            |            84–88            | 1 Signature Trait  |         2%         |

### 2.2 Card Type Payloads (`payload_json`)

1. **`BATTER`:** `{ str, dex, con, intStat, wis, cha, handedness ("L"|"R"|"S"), baseSpeedFtPerSec (24.0–30.0), equipmentSlots (2), affixes[] }`
2. **`PITCHER`:** `{ str, dex, con, intStat, wis, cha, handedness ("L"|"R"), maxStamina (65–100), arsenalSlots (4), equipmentSlots (2), affixes[] }`
3. **`PITCH`:** `{ pitchClass ("FASTBALL"|"BREAKING"|"OFFSPEED"), baseVeloMph (72.0–99.0), baseSpinRpm (1200–3100), hBreakIn (-20.0..20.0), vBreakIn (-20.0..20.0), staminaCost (3–6), primaryStat ("STR"|"DEX"|"INT"), stuffMod (-2..5), commandMod (-2..5), affixes[] }`
4. **`EQUIPMENT`:** `{ slotTarget ("BATTER"|"PITCHER"|"ANY"), statBonuses: { str, dex, con, intStat, wis, cha }, evBonusMph, spinBonusRpm, contactBonus, commandBonus, staminaCostDelta, affixes[] }`
5. **`PLAY`:** `{ side ("OFFENSE"|"DEFENSE"), tier ("BASIC"|"TACTICAL"), playCode, contactMod, evModMph, laBiasDeg, commandMod, stuffMod, specialRule (nullable: "STEAL"|"HIT_AND_RUN"|"BUNT"|"INFIELD_IN"|"PITCHOUT"|"MOUND_VISIT") }`
6. **`STADIUM`:** `{ lfLineDistFt, lfAlleyDistFt, cfDistFt, rfAlleyDistFt, rfLineDistFt, lfWallHeightFt, cfWallHeightFt, rfWallHeightFt, airDensityFactor (0.80–1.10), windSpeedMph (0.0–15.0), windDirectionDeg (0–359, 0 = out to CF, 180 = in from CF), surfaceType ("NATURAL_GRASS"|"FAST_TURF"|"HARDPACK_DIRT"), groundballSpeedMod (0.90–1.15), outfieldRangeMod (0.90–1.10), homeCrowdChaMod (0–2), pitchRecognitionMod (-2..1), svgThemeKey }`

### 2.3 Procedural Generator (`CardGenerator`)

- Takes `(CardType, Rarity, long seed)` and rejects `Rarity.LEGENDARY` (`IllegalArgumentException` — Legendaries are strictly curated).
- Selects an archetype for the `CardType` (e.g., `POWER_HITTER`, `FLAMETHROWER`, `LAUNCHPAD_STADIUM`), distributes the rarity's stat budget by archetype weights, applies bounded variance, clamps all values to legal physical ranges, rolls affixes from the `CardAffix` enum, and synthesizes a deterministic display name.

### 2.4 Curated Legendary Signature Traits (`trait_code`)

Implemented as explicit enum hooks in `MatchupResolver`, `BattedBallPhysics`, and `FieldingResolver`:

- `CALLED_SHOT` _(Batter)_: Once per match, `POWER_SWING` gains `+3` Contact and `+5.0 mph` EV if the pitch lands in the Heart of the Zone.
- `PAINT_THE_BLACK` _(Pitcher)_: Shadow/Edge zone pitches gain `+2` Stuff and never drift into Heart on a Mistake command roll.
- `BOTTOM_FALLS_OUT` _(Pitch)_: Forces `-10.0°` Launch Angle shift and doubles Chase penalty (`-8` instead of `-4`) if swung at outside the zone.
- `CRUSH_MISTAKES` _(Equipment)_: Pitches landing in the Heart of the Zone suffer `-2` Stuff against the equipped batter.
- `WALL_CAROM` _(Stadium)_: Balls striking the LF wall without clearing it hold runners with `DEX < 14` to a Single instead of a Double.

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
     - **5 or below, except Nat 1:** `MISSED_SPOT` (`ATTACK_ZONE` becomes `HEART` "Meatball" with `-4` Stuff; `PAINT_CORNERS`/`CHASE_PITCH` becomes `BALL` outside zone).
     - **Nat 1:** `WILD_PITCH` (automatic Ball; if runners on base, all runners advance 1 base immediately when resolved).

### Stage 2: Passive Scouting & Take Pitch (`AWAITING_SWING`)

- **Passive Scouting Hint** (computed for batter's `GameStateViewDTO` without exposing exact card):
  - Batter Perception: `10 + Mod(INT) + Mod(WIS) + stadium.pitchRecognitionMod`.
  - Pitcher Deception: `12 + pitch.stuffMod`.
  - If Perception >= Deception, DTO includes a hint string: `"High velocity read"` (`FASTBALL`), `"Sharp breaking spin"` (`BREAKING`), or `"Offspeed deceleration"` (`OFFSPEED`). Otherwise `null`.
- **Steal / Pitchout Resolution (Pre-Contact):**
  - If offense played `STEAL` or `HIT_AND_RUN` with a runner on 1B or 2B:
    - If both bases are occupied, only the runner on 2B attempts the steal.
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

---

## 7. Deterministic Tables, Constants & Edge-Case Rules (Commit 5 Lock)

### 7.1 Procedural Generator Archetype Weights & Ranges (`CardGenerator`)

All procedural rolls go through a seeded `DiceRoller` in a fixed field order. Its seeded random source preserves the sequence of `java.util.Random(seed)` for equivalent draws; `CardGenerator` never calls `java.util.Random` directly.

**Stat Budgets (`BATTER` & `PITCHER`):**

- Base stat floor before allocation: `8` in every stat (`48` baseline points).
- Target total by rarity (clamped to tier range, each individual stat clamped to `[8, 18]`):
  - `COMMON`: `66` (range `64..68`, `+16..20` bonus points over baseline)
  - `UNCOMMON`: `71` (range `69..73`, `+21..25` bonus points)
  - `RARE`: `76` (range `74..78`, `+26..30` bonus points)
  - `EPIC`: `81` (range `79..83`, `+31..35` bonus points)
- Distribute bonus points one point at a time using weighted random selection over the archetype's 6-stat weights (skipping any stat already at `18`):

| Type      | Archetype             | STR | DEX | CON | INT | WIS | CHA | Derived Fields                                                     |
| :-------- | :-------------------- | :-: | :-: | :-: | :-: | :-: | :-: | :----------------------------------------------------------------- |
| `BATTER`  | `POWER_HITTER`        | 32  | 14  | 16  | 10  | 12  | 16  | `baseSpeed = 24.0 + 0.35 * (dex - 8)`                              |
| `BATTER`  | `CONTACT_HITTER`      | 12  | 30  | 14  | 20  | 14  | 10  | `baseSpeed = 24.5 + 0.35 * (dex - 8)`                              |
| `BATTER`  | `SPEEDSTER`           | 10  | 32  | 20  | 12  | 14  | 12  | `baseSpeed = 26.0 + 0.40 * (dex - 8)`                              |
| `BATTER`  | `PATIENT_EYE`         | 14  | 16  | 14  | 22  | 24  | 10  | `baseSpeed = 24.5 + 0.30 * (dex - 8)`                              |
| `BATTER`  | `BALANCED`            | 17  | 17  | 17  | 17  | 16  | 16  | `baseSpeed = 25.0 + 0.35 * (dex - 8)`                              |
| `PITCHER` | `FLAMETHROWER`        | 32  | 16  | 20  | 10  | 10  | 12  | `maxStamina = clamp(65 + 2 * (con - 8) + rarityTier * 3, 65, 100)` |
| `PITCHER` | `COMMAND_ARTIST`      | 12  | 16  | 14  | 22  | 26  | 10  | `maxStamina = clamp(65 + 2 * (con - 8) + rarityTier * 3, 65, 100)` |
| `PITCHER` | `BREAKING_SPECIALIST` | 12  | 30  | 14  | 16  | 18  | 10  | `maxStamina = clamp(65 + 2 * (con - 8) + rarityTier * 3, 65, 100)` |
| `PITCHER` | `WORKHORSE`           | 16  | 14  | 28  | 12  | 14  | 16  | `maxStamina = clamp(72 + 2 * (con - 8) + rarityTier * 3, 65, 100)` |

_(Where `rarityTier`: `COMMON=0, UNCOMMON=1, RARE=2, EPIC=3`; `baseSpeed` clamped to `[24.0, 30.0]`.)_

**`PITCH` Archetype Baselines (rarity adds `+0.8 * rarityTier` to `baseVeloMph`, `+60 * rarityTier` to `baseSpinRpm`, and `+1` to `stuffMod` at `RARE`/`EPIC`):**

| Archetype   | `pitchClass` | `primaryStat` | `baseVeloMph` | `baseSpinRpm` | `hBreakIn` | `vBreakIn` | `staminaCost` | `stuffMod` | `commandMod` |
| :---------- | :----------- | :-----------: | :-----------: | :-----------: | :--------: | :--------: | :-----------: | :--------: | :----------: |
| `FOUR_SEAM` | `FASTBALL`   |     `STR`     |   `91..96`    | `2150..2450`  |  `-6..6`   | `+12..+18` |      `4`      |    `1`     |     `1`      |
| `SINKER`    | `FASTBALL`   |     `STR`     |   `90..95`    | `1950..2250`  | `+10..+16` |  `+4..+9`  |      `4`      |    `1`     |     `1`      |
| `CUTTER`    | `FASTBALL`   |     `STR`     |   `86..91`    | `2250..2550`  |  `-8..-3`  | `+6..+11`  |      `4`      |    `2`     |     `1`      |
| `CURVEBALL` | `BREAKING`   |     `DEX`     |   `75..81`    | `2500..2950`  | `-10..-4`  | `-16..-10` |      `5`      |    `2`     |     `0`      |
| `SLIDER`    | `BREAKING`   |     `DEX`     |   `81..87`    | `2400..2800`  | `-16..-8`  |  `-4..+2`  |      `5`      |    `2`     |     `0`      |
| `CHANGEUP`  | `OFFSPEED`   |     `INT`     |   `80..86`    | `1500..1850`  | `+10..+15` |  `+2..+7`  |      `3`      |    `1`     |     `2`      |
| `SPLITTER`  | `OFFSPEED`   |     `INT`     |   `82..87`    | `1250..1600`  |  `+2..+6`  | `-12..-6`  |      `5`      |    `3`     |     `-1`     |

**`EQUIPMENT` Archetypes (stat bonus magnitude = `1` for `COMMON`/`UNCOMMON`, `2` for `RARE`, `3` for `EPIC`, clamped to payload ranges):**

- `BAT` (`BATTER`): `+STR`, `evBonusMph = 0.5 + 0.75 * rarityTier`
- `BATTING_GLOVES` (`BATTER`): `+DEX`, `contactBonus = min(3, 1 + rarityTier / 2)`
- `CLEATS` (`BATTER`): `+DEX` and `+CON` (split at `RARE+`)
- `EYE_BLACK` (`ANY`): `+WIS` or `+INT`, `contactBonus = (rarityTier >= 2 ? 1 : 0)`
- `PINE_TAR` (`PITCHER`): `+DEX`, `spinBonusRpm = 60 + 50 * rarityTier`
- `PITCHING_GRIP` (`PITCHER`): `+WIS`, `commandBonus = min(3, 1 + rarityTier / 2)`, `staminaCostDelta = (rarityTier >= 2 ? -1 : 0)`

**Tactical `PLAY` Archetypes:**

- `STEAL` (`OFFENSE`): `contactMod=0, evModMph=0, laBiasDeg=13, specialRule="STEAL"`
- `HIT_AND_RUN` (`OFFENSE`): `contactMod=1+rarityTier/2, evModMph=0, laBiasDeg=8, specialRule="HIT_AND_RUN"`
- `BUNT` (`OFFENSE`): `contactMod=3, evModMph=-3.0, laBiasDeg=-8.0, specialRule="BUNT"`
- `INFIELD_IN` (`DEFENSE`): `commandMod=0, stuffMod=0, specialRule="INFIELD_IN"`
- `PITCHOUT` (`DEFENSE`): `commandMod=2, stuffMod=-2, specialRule="PITCHOUT"`
- `MOUND_VISIT` (`DEFENSE`): `commandMod=1, stuffMod=0, specialRule="MOUND_VISIT"`

**`STADIUM` Archetypes:**

- `BALANCED_PARK`: fences `325..335 / 370..380 / 400..410 / 370..380 / 325..335`, walls `9..12`, `airDensity 0.98..1.02`, `wind 0..5`, `NATURAL_GRASS`, `svgThemeKey="ironworks"`
- `LAUNCHPAD`: fences `310..325 / 360..375 / 390..405 / 360..375 / 310..325`, walls `6..10`, `airDensity 0.82..0.90`, `wind 4..10` (dir `330..30`), `NATURAL_GRASS`, `svgThemeKey="cloudspire"`
- `PITCHERS_PARK`: fences `335..350 / 385..400 / 410..425 / 385..400 / 335..350`, walls `12..18`, `airDensity 1.04..1.10`, `wind 5..12` (dir `150..210`), `NATURAL_GRASS`, `svgThemeKey="harbor"`
- `ASYMMETRIC_WALL`: LF `305..320` (wall `24..34`), CF `390..405` (wall `10..14`), RF `305..325` (wall `5..10`), `airDensity 0.98..1.04`, `NATURAL_GRASS`, `svgThemeKey="bastion"`
- `TURF_DOME`: fences `325..335 / 365..380 / 395..405 / 365..380 / 325..335`, walls `10..12`, `airDensity 1.00`, `wind 0.0`, `FAST_TURF`, `groundballSpeedMod 1.08..1.14`, `outfieldRangeMod 1.02..1.06`, `homeCrowdChaMod 1`, `svgThemeKey="clockwork"`

### 7.2 Affix Roll Counts, Eligibility & Exact Effects (`CardAffix`)

- **Affix Count by Rarity:** `COMMON = 0`, `UNCOMMON = (nextDouble() < 0.5 ? 1 : 0)`, `RARE = 1`, `EPIC = 2` (distinct).
- **Eligibility & Effects:**
  - `BATTER`: `CLUTCH_TWO_OUTS` (`+1` SwingScore when `outs == 2`), `FASTBALL_HUNTER` (`+1` SwingScore vs `FASTBALL`), `GAP_POWER` (`+1.5 mph` EV when `10° <= LA < 25°`).
  - `PITCHER`: `HIGH_STAMINA` (`+10` `maxStamina`, capped at `100`), `RUNNER_PRESSURE` (`+1` StuffScore when runner on 2B or 3B).
  - `PITCH`: `HEAVY_RIDE` (`+150` RPM spin), `LATE_BITE` (`+1` StuffScore when `strikes == 2`), `EFFICIENT_GRIP` (`-1` `staminaCost`, min `1`).
  - `EQUIPMENT`: `BARREL_SWEET_SPOT` (`BATTER`/`ANY`: `+2.0 mph` EV when `contactMargin >= 5`), `STEAL_BURST` (`BATTER`/`ANY`: `+2` to steal check roll), `HEAVY_RIDE` (`PITCHER`), `EFFICIENT_GRIP` (`PITCHER`).
  - `PLAY` / `STADIUM`: `affixes = []` (modifiers live directly in payload fields).

### 7.3 Deterministic 5×5 Strike Zone Grid Mapping

Rows `0..4` (top to bottom), cols `0..4` (left to right). When a pitch resolves in Stage 1:

- `HEART`: `row = 2, col = 2` (middle-middle).
- `DOTTED` / `SHADOW`: pick uniformly via `DiceRoller` from the 8 inner-edge cells `{(1,1),(1,2),(1,3),(2,1),(2,3),(3,1),(3,2),(3,3)}`.
- `CHASE`: pick uniformly from the 12 outer-chase cells (rows `0` or `4` with cols `1..3`, or cols `0` or `4` with rows `1..3`).
- `BALL` / `WILD_PITCH`: pick uniformly from the 4 corner cells `{(0,0),(0,4),(4,0),(4,4)}`.

### 7.4 Aerodynamic & Groundball Physics Edge Cases (`BattedBallPhysics`)

- **Constants:** `G = 32.174`, `DT = 0.02`, `MAX_STEPS = 500`, `Z0 = 3.0`, `MPH_TO_FPS = 1.4666667`, `K_DRAG = 0.0012`, `K_LIFT = 4.2e-5`.
- **Wind Vector:** `rad = toRadians(windDirectionDeg)`; `wx = windFps * sin(rad)`, `wy = windFps * cos(rad)`, `wz = 0.0` (`0°` = straight out to CF `+y`, `90°` = toward RF `+x`, `180°` = straight in from CF `-y`).
- **Wall Crossing Interpolation:** Let `wallDist = stadium.getWallDistance(sprayAngleDeg)`. If horizontal distance `r = hypot(x, y)` crosses `wallDist` between step `t-1` (`rPrev < wallDist`) and step `t` (`rCurr >= wallDist`), compute `frac = (wallDist - rPrev) / (rCurr - rPrev)` and set `heightAtWallFt = max(0.0, zPrev + frac * (zCurr - zPrev))`. If `r` never reaches `wallDist` before `z <= 0`, `heightAtWallFt = 0.0`.
- **Groundball Landing Coordinates (`LA < 10°`):** Because steep downward angles hit `z <= 0` near home plate, set SVG display landing distance `rollDist = clamp(EV * 1.6 * stadium.groundballSpeedMod, 60.0, 210.0)` and `landingXFt = rollDist * sin(theta)`, `landingYFt = rollDist * cos(theta)` (preserving true `carryDistanceFt` and `hangTimeSec` from the integrator).

### 7.5 Fielding & Baserunner Advancement Rules (`FieldingResolver`)

- **Defense Average DEX Mod (`defenseAvgDexMod`):** Mean `effectiveDex` of the defending team's 4 lineup batters (integer floor), converted via `floor((avgDex - 10) / 2)`.
- **Outfielder Coordinates:** Convert polar anchors `LF (-28°, 285 ft)`, `CF (0°, 315 ft)`, `RF (+28°, 285 ft)` via `x = r * sin(toRadians(angle))`, `y = r * cos(toRadians(angle))`. Measure Euclidean distance from `(landingXFt, landingYFt)` to the nearest outfielder.
- **`BUNT` In-Play Resolution:**
  - If batter has `batterDexMod >= 3` and `d20 + batterDexMod >= 16` -> **SINGLE** (bunt hit; runners advance 1 base).
  - Otherwise -> **SACRIFICE_BUNT** (batter out at 1B; if `outs < 2` before the play, all existing runners advance 1 base, scoring from 3B).
- **`HIT_AND_RUN` In-Play Bonus:** If batter puts the ball in play on a `HIT_AND_RUN`, double plays are disabled (`GROUNDOUT` instead of `DOUBLE_PLAY`) and on any `SINGLE` existing runners advance 2 bases instead of 1.
- **Runner Advancement Order:** Always process runners in strict `3B -> 2B -> 1B -> Batter` order so no runner overwrites another base.
  - **WALK:** Advance 1B only if occupied; advance 2B only if 1B and 2B occupied; score 3B only if 1B, 2B, and 3B occupied; place batter on 1B.
  - **WILD_PITCH:** Move `3B -> score`, `2B -> 3B`, `1B -> 2B`.
  - **SINGLE:** `3B -> score`; `2B -> score` if `runnerDexMod >= 2` or (`carryDistanceFt >= 200.0` and defense did not play `INFIELD_IN`), else `2B -> 3B`; `1B -> 2B` (or `3B` if `2B` scored and `runnerDexMod >= 3`); `Batter -> 1B`.
  - **DOUBLE:** `3B -> score`; `2B -> score`; `1B -> score` if `runnerDexMod >= 3` or `outs == 2`, else `1B -> 3B`; `Batter -> 2B`.
  - **TRIPLE:** All runners score; `Batter -> 3B`.
  - **HOME_RUN:** All runners + batter score.
  - **DOUBLE_PLAY:** Requires runner on 1B, `outs < 2`, `EV >= 75.0`, not `BUNT`, not `HIT_AND_RUN`, and `d20 + defenseAvgDexMod >= 11 + batterDexMod`. Removes runner on 1B and batter (`outs += 2`). If `outs < 3` after the play, any runner on 3B scores and any runner on 2B advances to 3B.
  - **SACRIFICE_FLY:** Triggers on `FLYOUT` when runner on 3B, `outs < 2`, and `carryDistanceFt >= 230.0`. `outs += 1`, runner on 3B scores, other runners hold.

---

## 8. Closed-Form Matchup, Kinematics & Fielding Lock (Commit 5)

### 8.1 Exact Named Matchup Bonuses (Stages 1–3)

All modifiers are integers unless noted and use `Mod(s) = Math.floorDiv(effectiveStat - 10, 2)`:

- **`zoneStuffMod` (from Stage 1 Command Roll):**
  - `DOTTED`: `+3`
  - `TARGET` on `SHADOW` or `CHASE`: `+1`
  - `TARGET` on `HEART`: `0`
  - `MISTAKE` on `HEART`: `-2` (`0` on `SHADOW` or `CHASE`)
  - `MISSED_SPOT` on `HEART`: `-4` (`0` on `BALL`)
  - `WILD_PITCH`: `0`
- **`airDensityStuffMod`:**
  - `+1` if `pitch.pitchClass == BREAKING && stadium.airDensityFactor >= 1.05`
  - `-1` if `pitch.pitchClass == BREAKING && stadium.airDensityFactor <= 0.88`
  - `0` otherwise
- **`tunnelBonus` (Pitcher Stuff):**
  - `Math.max(0, pitcherIntMod)` if `state.lastPitchClass != null && !state.lastPitchClass.equals(pitch.pitchClass)`; else `0`.
- **`moundPresence` (Pitcher Stuff):**
  - If `runner2b != null || runner3b != null`: `pitcherChaMod + (isHomePitching ? stadium.homeCrowdChaMod : 0) + (pitcherHasAffix(RUNNER_PRESSURE) ? 1 : 0)`; else `0`.
- **`recognitionBonus` (Batter Swing):**
  - `Math.max(1, batterIntMod)` if `state.lastPitchCardId != null && state.lastPitchCardId.equals(pitchCard.id)`; else `0`.
- **`twoStrikeDurability` (Batter Swing):**
  - `Math.max(0, batterConMod)` if `state.strikes == 2`; else `0`.
- **`rallyPresence` (Batter Swing):**
  - If `state.outs == 2 || runner2b != null || runner3b != null`: `batterChaMod + (isHomeBatting ? stadium.homeCrowdChaMod : 0)`; else `0`.
- **`chasePenalty` (subtracted from Batter Swing):**
  - `0` for `HEART`, `SHADOW`, `DOTTED`
  - `4` for `CHASE` (`8` if pitch has `SignatureTrait.BOTTOM_FALLS_OUT`)
  - `8` for `BALL`, `WILD_PITCH`
- **Pitch & Zone Prediction (`OFFENSE`, optional on swings):**
  - **Pitch Prediction (`FASTBALL` | `OFFSPEED`):** `FASTBALL` matches `FASTBALL`; `OFFSPEED` matches `BREAKING` or `OFFSPEED`. Correct prediction grants `+3` SwingScore and `+2.0 mph` EV; incorrect prediction applies `-2` SwingScore.
  - **Zone Prediction (`targetRow`, `targetCol` in `1..3`):** Exact match with the resolved pitch cell grants `+3` SwingScore and `+2.0 mph` EV; mismatch applies `-1` SwingScore.
  - `CALLED_SHOT` (`BATTER` trait): if `!calledShotUsed && playCode == POWER_SWING && zoneBand == HEART`, mark `calledShotUsed = true`, add `+3` SwingScore and `+5.0 mph` EV.
  - `PAINT_THE_BLACK` (`PITCHER` trait): `+2` StuffScore on `SHADOW` or `DOTTED`; converts `MISTAKE` on `PAINT_CORNERS` to `SHADOW` (`zoneStuffMod = 0`).
  - `CRUSH_MISTAKES` (`EQUIPMENT` trait on batter): `-2` StuffScore when `zoneBand == HEART`.
  - Affixes on Swing/Stuff: `CLUTCH_TWO_OUTS` (`+1` SwingScore if `outs == 2`), `FASTBALL_HUNTER` (`+1` SwingScore if `FASTBALL`), `LATE_BITE` (`+1` StuffScore if `strikes == 2`).

### 8.2 Exact Launch Angle, Spray Angle & Exit Velocity Adjustments (Stage 4)

All Gaussian draws use `diceRoller.nextGaussian()` (mean `0.0`, std dev `1.0`); uniform draws use `diceRoller.nextDouble()` in `[0.0, 1.0)`.

1. **Exit Velocity (`EV`, mph):**
   - `rawEv = 68.0 + (0.18 * pitchVeloMph) + (2.4 * batterStrMod) + (1.4 * contactMargin) + play.evModMph + equipEvBonus + traitEvBonus + ((diceRoller.nextDouble() * 6.0) - 3.0)`
   - Add `+2.0` if batter or equipped gear has `BARREL_SWEET_SPOT` and `contactMargin >= 5`.
   - If `play.specialRule == BUNT`: `EV = clamp(rawEv * 0.45, 30.0, 48.0)`.
   - Else: `EV = clamp(rawEv, 50.0, 118.0)`.
2. **Launch Angle (`LA`, degrees):**
   - `heightShift`: `+6.0` if `zoneRow <= 1`, `-7.0` if `zoneRow >= 3`, `0.0` if `zoneRow == 2`.
   - `breakShift`: `(pitch.vBreakIn * 0.25) + (pitchTrait == BOTTOM_FALLS_OUT ? -10.0 : 0.0)`.
   - `sigma = Math.max(5.0, 16.0 - (1.3 * contactMargin))`.
   - `LA = clamp(play.laBiasDeg + heightShift + breakShift + (diceRoller.nextGaussian() * sigma), -25.0, 75.0)`.
   - After `LA` is computed: if `10.0 <= LA && LA < 25.0` and batter has `GAP_POWER`, `EV = clamp(EV + 1.5, 50.0, 118.0)`.
3. **Spray Angle (`theta`, degrees in `[-45.0, +45.0]`):**
   - `pullBias`: `-10.0` if batter `handedness == "R"`, `+10.0` if `"L"`, `0.0` if `"S"`.
   - `theta = clamp(pullBias + (diceRoller.nextGaussian() * 18.0), -45.0, 45.0)`.
4. **Backspin (`backspinRpm`):**
   - `backspinRpm = (int) Math.round(clamp(1200.0 + (35.0 * LA) + (0.15 * pitchSpinRpm), -1500.0, 3500.0))`.

### 8.3 Full Stepped Aerodynamic Equations (`BattedBallPhysics`)

- Constants: `DT = 0.02` s, `MAX_STEPS = 500`, `G = 32.174` ft/s^2, `MPH_TO_FPS = 1.4666667`, `K_DRAG = 0.0012` ft^-1, `K_LIFT = 4.2e-5` (ft/s^2 per RPM per ft/s), `rho = stadium.airDensityFactor`.
- Initial state: `x = 0.0`, `y = 0.0`, `z = 3.0` ft, `t = 0.0` s.
- Initial velocity (`ft/s`):
  - `v0 = EV * MPH_TO_FPS`
  - `laRad = Math.toRadians(LA)`, `thetaRad = Math.toRadians(theta)`
  - `vh = v0 * Math.cos(laRad)`
  - `vx = vh * Math.sin(thetaRad)`, `vy = vh * Math.cos(thetaRad)`, `vz = v0 * Math.sin(laRad)`
- Wind velocity (`ft/s`):
  - `wFps = stadium.windSpeedMph * MPH_TO_FPS`, `wRad = Math.toRadians(stadium.windDirectionDeg)`
  - `wx = wFps * Math.sin(wRad)`, `wy = wFps * Math.cos(wRad)`, `wz = 0.0`
- Loop for `step = 1..MAX_STEPS` while `z > 0.0`:
  - `xPrev = x; yPrev = y; zPrev = z; rPrev = Math.hypot(x, y)`
  - `vrx = vx - wx; vry = vy - wy; vrz = vz - wz`
  - `speed = Math.sqrt(vrx * vrx + vry * vry + vrz * vrz)`
  - `ax = -K_DRAG * rho * speed * vrx`
  - `ay = -K_DRAG * rho * speed * vry`
  - `az = -G - (K_DRAG * rho * speed * vrz) + (K_LIFT * rho * backspinRpm * speed)`
  - `vx += ax * DT; vy += ay * DT; vz += az * DT`
  - `x += vx * DT; y += vy * DT; z += vz * DT; t += DT`
  - `apexHeightFt = Math.max(apexHeightFt, z)`
  - `rCurr = Math.hypot(x, y)`
  - If `!crossedWall && rCurr >= wallDist`: `frac = (wallDist - rPrev) / Math.max(1e-9, rCurr - rPrev)`; `heightAtWallFt = Math.max(0.0, zPrev + frac * (z - zPrev))`; `crossedWall = true`.
- Groundball display coordinates: if `LA < 10.0`, compute `rollDist = clamp(EV * 1.6 * stadium.groundballSpeedMod, 60.0, 210.0)` and set `landingXFt = rollDist * Math.sin(thetaRad)`, `landingYFt = rollDist * Math.cos(thetaRad)`. Otherwise `landingXFt = x`, `landingYFt = y`. `carryDistanceFt = Math.hypot(x, y)` and `hangTimeSec = t`.

### 8.4 Approved Fielding Resolution Table (`FieldingResolver`)

Evaluate in this exact order:

1. **Over-the-Wall Check:** If `carryDistanceFt >= wallDist && heightAtWallFt > wallHeight` -> **`HOME_RUN`**.
2. **Off-the-Wall Check:** If `carryDistanceFt >= wallDist && heightAtWallFt <= wallHeight`:
   - If `stadium.traitCode == WALL_CAROM && theta <= -15.0 && batterEffectiveDex < 14` -> **`SINGLE`**.
   - Else if `batterDexMod >= 3 && nearestOutfielderDistFt >= 70.0` -> **`TRIPLE`**.
   - Else -> **`DOUBLE`**.
3. **Groundball (`LA < 10.0°`):**
   - If `play.specialRule == BUNT`: apply Section 7.5 bunt rule (`SINGLE` vs `SACRIFICE_BUNT`).
   - Else check Hit vs. Fielded: `d20 + batterDexMod + Math.floorDiv((int) Math.floor(EV * stadium.groundballSpeedMod) - 75, 10) > 13 + defenseAvgDexMod + (defensePlay == INFIELD_IN ? 2 : 0)` -> **`SINGLE`**.
   - Else (ball fielded): if `runner1b != null && outs < 2 && EV >= 75.0 && play.specialRule != HIT_AND_RUN` and `d20 + defenseAvgDexMod >= 11 + batterDexMod` -> **`DOUBLE_PLAY`**; else -> **`GROUNDOUT`**.
4. **Line Drive (`10.0° <= LA < 25.0°`):**
   - Catch radius = `Math.max(0.0, 35.0 + 3.0 * defenseAvgDexMod) * stadium.outfieldRangeMod`.
   - If `nearestOutfielderDistFt <= catchRadius` -> **`LINEOUT`**.
   - Else if `carryDistanceFt >= 260.0` -> **`DOUBLE`**; else -> **`SINGLE`**.
5. **Fly Ball (`25.0° <= LA < 55.0°`):**
   - Catch radius = `Math.max(0.0, 65.0 + 5.0 * defenseAvgDexMod) * stadium.outfieldRangeMod`.
   - If `nearestOutfielderDistFt <= catchRadius`: if `runner3b != null && outs < 2 && carryDistanceFt >= 230.0` -> **`SACRIFICE_FLY`**; else -> **`FLYOUT`**.
   - Else if `carryDistanceFt >= 325.0 && batterDexMod >= 2` -> **`TRIPLE`**; else if `carryDistanceFt >= 260.0` -> **`DOUBLE`**; else -> **`SINGLE`**.
6. **Pop-Up (`LA >= 55.0°`):**
   - **`POPOUT`** (unless it already cleared the wall in Step 1).

## 9. Resolution Defaults

- A natural 1 on command always resolves as a wild pitch: award a ball and advance all existing runners once before applying a possible walk; skip steal and contact rolls. A natural 20 on the swing overrides a negative contact margin.
- At TARGET, ATTACK_ZONE chooses HEART or SHADOW with equal probability. Defensive tactical plays without a target band use ATTACK_ZONE.
- On contested rolls, the defense wins ties. A runner cannot attempt a steal into an occupied base. STEAL takes the pitch after the attempt; HIT_AND_RUN swings unless the attempt ended the half-inning. On a single, a runner from first may take third only if it is vacant after lead runners advance.
- ASYMMETRIC_WALL alley distances are the midpoints between the respective foul line and center-field distances. Unspecified stadium weather is calm, unspecified multipliers are 1.0, and unspecified crowd and recognition modifiers are zero.
