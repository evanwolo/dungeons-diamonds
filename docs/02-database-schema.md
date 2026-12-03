# 02 — Database Schema & Entity-Relationship Design

This document defines the authoritative MySQL 8.x relational schema (`src/main/resources/schema.sql`), indexing strategy, and concurrency locking rules for **Dugouts & Dragons**. All queries against these tables must use parameterized `?` prepared statements via Spring `JdbcTemplate`.

## 1. Entity-Relationship Diagram

```mermaid
erDiagram
    users ||--o{ sessions : "has"
    users ||--o{ user_cards : "owns"
    cards ||--o{ user_cards : "granted_as"
    users ||--o{ user_loadout_slots : "configures"
    cards ||--o{ user_loadout_slots : "slotted_in"
    users ||--o{ challenges : "sends_or_receives"
    users ||--o{ games : "plays_in"
    cards ||--o{ games : "stadium_for"
    games ||--|| game_state : "tracks"
    games ||--o{ game_rosters : "snapshots"
    cards ||--o{ game_rosters : "used_in"
    games ||--o{ game_tactical_cards : "deals"
    cards ||--o{ game_tactical_cards : "tactical_card"
    games ||--o{ game_events : "logs"
    games ||--o{ chat_messages : "hosts_game_chat"
    games o|--o{ user_cards : "awards"
    users ||--o{ chat_messages : "authors"
```

## 2. Authoritative MySQL DDL (`schema.sql`)

```sql
CREATE TABLE IF NOT EXISTS users (id BIGINT AUTO_INCREMENT PRIMARY KEY, username VARCHAR(32) NOT NULL UNIQUE, password_hash VARCHAR(100) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS sessions (token CHAR(64) PRIMARY KEY, user_id BIGINT NOT NULL, ip_address VARCHAR(64) NOT NULL, user_agent VARCHAR(512) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, expires_at TIMESTAMP NOT NULL, CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE, INDEX idx_sessions_user (user_id), INDEX idx_sessions_expires (expires_at)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS registration_nonces (nonce_token CHAR(64) PRIMARY KEY, ip_address VARCHAR(64) NOT NULL, user_agent VARCHAR(512) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, expires_at TIMESTAMP NOT NULL, used BOOLEAN NOT NULL DEFAULT FALSE, INDEX idx_nonces_expires (expires_at)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cards (id BIGINT AUTO_INCREMENT PRIMARY KEY, card_type ENUM('BATTER','PITCHER','PITCH','EQUIPMENT','PLAY','STADIUM') NOT NULL, rarity ENUM('COMMON','UNCOMMON','RARE','EPIC','LEGENDARY') NOT NULL, origin ENUM('CURATED','PROCEDURAL') NOT NULL, set_code VARCHAR(32) NULL, generation_seed BIGINT NULL, name VARCHAR(80) NOT NULL, loadout_cost INT NOT NULL DEFAULT 1, trait_code VARCHAR(48) NULL, payload_json JSON NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, INDEX idx_cards_type_rarity (card_type, rarity), INDEX idx_cards_origin_set (origin, set_code)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS user_loadout_slots (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, slot_type ENUM('BATTER','PITCHER','PITCH','EQUIPMENT','STADIUM','TACTICAL_DECK') NOT NULL, slot_index INT NOT NULL, card_id BIGINT NOT NULL, attached_to_card_id BIGINT NULL, CONSTRAINT fk_loadout_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE, CONSTRAINT fk_loadout_card FOREIGN KEY (card_id) REFERENCES cards(id), CONSTRAINT fk_loadout_attached FOREIGN KEY (attached_to_card_id) REFERENCES cards(id), UNIQUE KEY uk_user_slot (user_id, slot_type, slot_index), INDEX idx_loadout_user (user_id)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS challenges (id BIGINT AUTO_INCREMENT PRIMARY KEY, challenger_id BIGINT NOT NULL, challenged_id BIGINT NOT NULL, status ENUM('PENDING','ACCEPTED','DECLINED','CANCELLED') NOT NULL DEFAULT 'PENDING', created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, responded_at TIMESTAMP NULL, CONSTRAINT fk_challenges_challenger FOREIGN KEY (challenger_id) REFERENCES users(id) ON DELETE CASCADE, CONSTRAINT fk_challenges_challenged FOREIGN KEY (challenged_id) REFERENCES users(id) ON DELETE CASCADE, INDEX idx_challenges_challenged_status (challenged_id, status), INDEX idx_challenges_challenger_status (challenger_id, status)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS games (id BIGINT AUTO_INCREMENT PRIMARY KEY, home_user_id BIGINT NOT NULL, away_user_id BIGINT NOT NULL, stadium_card_id BIGINT NOT NULL, total_innings INT NOT NULL DEFAULT 3, status ENUM('ACTIVE','FINISHED','CONCEDED') NOT NULL DEFAULT 'ACTIVE', winner_user_id BIGINT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, CONSTRAINT fk_games_home FOREIGN KEY (home_user_id) REFERENCES users(id), CONSTRAINT fk_games_away FOREIGN KEY (away_user_id) REFERENCES users(id), CONSTRAINT fk_games_stadium FOREIGN KEY (stadium_card_id) REFERENCES cards(id), CONSTRAINT fk_games_winner FOREIGN KEY (winner_user_id) REFERENCES users(id), INDEX idx_games_status_home (status, home_user_id), INDEX idx_games_status_away (status, away_user_id)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS user_cards (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, card_id BIGINT NOT NULL, source ENUM('BASIC_GRANT','STARTER','MATCH_REWARD') NOT NULL, reward_game_id BIGINT NULL, acquired_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, CONSTRAINT fk_user_cards_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE, CONSTRAINT fk_user_cards_card FOREIGN KEY (card_id) REFERENCES cards(id) ON DELETE CASCADE, CONSTRAINT fk_user_cards_reward_game FOREIGN KEY (reward_game_id) REFERENCES games(id) ON DELETE SET NULL, INDEX idx_user_cards_reward_game (reward_game_id, user_id), INDEX idx_user_cards_user (user_id)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS game_state (game_id BIGINT PRIMARY KEY, turn_number INT NOT NULL DEFAULT 1, inning INT NOT NULL DEFAULT 1, half ENUM('TOP','BOTTOM') NOT NULL DEFAULT 'TOP', outs INT NOT NULL DEFAULT 0, balls INT NOT NULL DEFAULT 0, strikes INT NOT NULL DEFAULT 0, home_score INT NOT NULL DEFAULT 0, away_score INT NOT NULL DEFAULT 0, runner_1b_card_id BIGINT NULL, runner_2b_card_id BIGINT NULL, runner_3b_card_id BIGINT NULL, current_turn_user_id BIGINT NOT NULL, turn_phase ENUM('AWAITING_PITCH','AWAITING_SWING') NOT NULL DEFAULT 'AWAITING_PITCH', pending_pitch_json JSON NULL, last_pitch_card_id BIGINT NULL, last_pitch_class VARCHAR(16) NULL, home_batter_idx INT NOT NULL DEFAULT 0, away_batter_idx INT NOT NULL DEFAULT 0, home_pitcher_stamina INT NOT NULL, away_pitcher_stamina INT NOT NULL, home_called_shot_used BOOLEAN NOT NULL DEFAULT FALSE, away_called_shot_used BOOLEAN NOT NULL DEFAULT FALSE, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, CONSTRAINT fk_state_game FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE, CONSTRAINT fk_state_turn_user FOREIGN KEY (current_turn_user_id) REFERENCES users(id), CONSTRAINT fk_state_r1 FOREIGN KEY (runner_1b_card_id) REFERENCES cards(id), CONSTRAINT fk_state_r2 FOREIGN KEY (runner_2b_card_id) REFERENCES cards(id), CONSTRAINT fk_state_r3 FOREIGN KEY (runner_3b_card_id) REFERENCES cards(id), CONSTRAINT fk_state_last_pitch FOREIGN KEY (last_pitch_card_id) REFERENCES cards(id)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS game_rosters (id BIGINT AUTO_INCREMENT PRIMARY KEY, game_id BIGINT NOT NULL, user_id BIGINT NOT NULL, slot_type ENUM('BATTER','PITCHER','PITCH','EQUIPMENT') NOT NULL, slot_index INT NOT NULL, card_id BIGINT NOT NULL, attached_to_card_id BIGINT NULL, CONSTRAINT fk_roster_game FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE, CONSTRAINT fk_roster_user FOREIGN KEY (user_id) REFERENCES users(id), CONSTRAINT fk_roster_card FOREIGN KEY (card_id) REFERENCES cards(id), CONSTRAINT fk_roster_attached FOREIGN KEY (attached_to_card_id) REFERENCES cards(id), INDEX idx_roster_game_user (game_id, user_id)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS game_tactical_cards (id BIGINT AUTO_INCREMENT PRIMARY KEY, game_id BIGINT NOT NULL, user_id BIGINT NOT NULL, card_id BIGINT NOT NULL, zone ENUM('DECK','HAND','DISCARD') NOT NULL DEFAULT 'DECK', draw_order INT NOT NULL, CONSTRAINT fk_tactical_game FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE, CONSTRAINT fk_tactical_user FOREIGN KEY (user_id) REFERENCES users(id), CONSTRAINT fk_tactical_card FOREIGN KEY (card_id) REFERENCES cards(id), INDEX idx_tactical_game_user_zone (game_id, user_id, zone)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS game_events (id BIGINT AUTO_INCREMENT PRIMARY KEY, game_id BIGINT NOT NULL, turn_number INT NOT NULL, inning INT NOT NULL, half ENUM('TOP','BOTTOM') NOT NULL, actor_user_id BIGINT NOT NULL, outcome_code VARCHAR(32) NOT NULL, outcome_text VARCHAR(255) NOT NULL, dice_log_json JSON NULL, telemetry_json JSON NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, CONSTRAINT fk_events_game FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE, CONSTRAINT fk_events_actor FOREIGN KEY (actor_user_id) REFERENCES users(id), INDEX idx_events_game_turn (game_id, turn_number)) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS chat_messages (id BIGINT AUTO_INCREMENT PRIMARY KEY, room_type ENUM('LOBBY','GAME') NOT NULL, game_id BIGINT NULL, user_id BIGINT NOT NULL, message VARCHAR(500) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, CONSTRAINT fk_chat_game FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE, CONSTRAINT fk_chat_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE, INDEX idx_chat_lobby (room_type, created_at), INDEX idx_chat_game (game_id, created_at)) ENGINE=InnoDB;
```

## 3. Seed Data Contract (`seed.sql`)

`seed.sql` runs idempotently on startup and seeds six Basic Play cards (`Attack Zone`, `Paint Corners`, `Chase Pitch`, `Contact Swing`, `Power Swing`, `Take Pitch`), the `Ironworks Field` starter stadium, and at least one Curated Legendary Set card per card type matching `docs/04-game-rules.md`.

## 4. Concurrency & Locking Rules

* Every write to `game_state` (`submitMove`, `concedeGame`) is `@Transactional` and first executes `SELECT * FROM game_state WHERE game_id = ? FOR UPDATE`.
* Registration locks `SELECT * FROM registration_nonces WHERE nonce_token = ? FOR UPDATE` before validating and setting `used = TRUE`.
* When a challenge is accepted, both loadouts are copied into immutable `game_rosters` and `game_tactical_cards` snapshots, and the home stadium is written to `games.stadium_card_id`.
* Award match rewards only in the transaction that locks the `game_state` row and transitions the game from `ACTIVE` to `FINISHED` or `CONCEDED`. Store each grant as `source = 'MATCH_REWARD'` with its `reward_game_id`; existing `BASIC_GRANT` and `STARTER` grants keep a null reward game ID.

### Upgrade Existing Databases

Before deploying Commit 8 to a database initialized by an earlier commit, run this once if `user_cards.reward_game_id` is absent. The startup `CREATE TABLE IF NOT EXISTS` does not alter existing tables. Fresh installations do not need this step.

```sql
ALTER TABLE user_cards
    ADD COLUMN reward_game_id BIGINT NULL,
    ADD CONSTRAINT fk_user_cards_reward_game FOREIGN KEY (reward_game_id)
        REFERENCES games(id) ON DELETE SET NULL,
    ADD INDEX idx_user_cards_reward_game (reward_game_id, user_id);
```

