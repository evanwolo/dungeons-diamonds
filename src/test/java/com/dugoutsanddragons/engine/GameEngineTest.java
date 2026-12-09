package com.dugoutsanddragons.engine;

import static com.dugoutsanddragons.model.GameState.Half.*;
import static com.dugoutsanddragons.model.GameState.Phase.*;

import static org.assertj.core.api.Assertions.*;

import com.dugoutsanddragons.exception.*;
import com.dugoutsanddragons.model.*;

import org.junit.jupiter.api.Test;

import java.util.List;

class GameEngineTest {
    @Test
    void enforcesAuthorityAndAlternatesPitchAndSwing() {
        var engine = new GameEngine(new FixedDiceRoller().uniforms(.5, .5).integers(0, 0));
        var match = fixture();
        var state = engine.initialize(42, 3, match);
        assertThatThrownBy(
                        () -> engine.applyMove(state, match, 2, new GameEngine.PitchMove(20, 30)))
                .isInstanceOf(NotYourTurnException.class);
        assertThatThrownBy(() -> engine.applyMove(state, match, 1, new GameEngine.BatterAction(31)))
                .isInstanceOf(InvalidPhaseActionException.class);
        assertThatThrownBy(
                        () -> engine.applyMove(state, match, 1, new GameEngine.PitchMove(999, 30)))
                .isInstanceOf(IllegalCardUsageException.class);
        var pitched = engine.applyMove(state, match, 1, new GameEngine.PitchMove(20, 30)).state();
        assertThat(pitched.phase()).isEqualTo(AWAITING_SWING);
        assertThat(pitched.currentTurnUserId()).isEqualTo(2);
        var result = engine.applyMove(pitched, match, 2, new GameEngine.BatterAction(31));
        assertThat(result.state().phase()).isEqualTo(AWAITING_PITCH);
        assertThat(result.state().balls()).isEqualTo(1);
        assertThat(result.state().lastPitchCardId()).isEqualTo(20);
        assertThat(result.event().outcomeCode()).isEqualTo("WILD_PITCH");
    }

    @Test
    void tiedFinalInningGoesToExtrasAndWalkoffEndsMatch() {
        var engine = new GameEngine(new FixedDiceRoller());
        var match = fixture();
        var initial = engine.initialize(42, 3, match);
        var thirdStrike = pending(PendingPitch.Zone.HEART);
        var late = state(initial, BOTTOM, 3, 2, 0, 2, GameState.Bases.EMPTY, thirdStrike);
        var extended = engine.applyMove(late, match, 1, new GameEngine.BatterAction(31)).state();
        assertThat(extended.inning()).isEqualTo(4);
        assertThat(extended.half()).isEqualTo(TOP);
        assertThat(extended.status()).isEqualTo(GameState.Status.ACTIVE);
        var runnerOnThird = new GameState.Bases(null, null, 101L);
        var walkoff =
                state(
                        initial,
                        BOTTOM,
                        4,
                        0,
                        0,
                        0,
                        runnerOnThird,
                        pending(PendingPitch.Zone.WILD_PITCH));
        var ended = engine.applyMove(walkoff, match, 1, new GameEngine.BatterAction(31)).state();
        assertThat(ended.phase()).isEqualTo(FINISHED);
        assertThat(ended.winnerUserId()).isEqualTo(1);
        assertThat(ended.homeScore()).isEqualTo(1);
        assertThatThrownBy(() -> engine.applyMove(ended, match, 1, new GameEngine.BatterAction(31)))
                .isInstanceOf(GameFinishedException.class);
    }

    @Test
    void basesLoadedWalkForcesEachRunnerAndAdvancesLineup() {
        var engine = new GameEngine(new FixedDiceRoller());
        var match = fixture();
        var initial = engine.initialize(42, 3, match);
        var loaded = new GameState.Bases(102L, 103L, 104L);
        var late = state(initial, BOTTOM, 1, 1, 3, 1, loaded, pending(PendingPitch.Zone.BALL));
        var result = engine.applyMove(late, match, 1, new GameEngine.BatterAction(31));
        assertThat(result.event().outcomeCode()).isEqualTo("WALK");
        assertThat(result.state().bases()).isEqualTo(new GameState.Bases(101L, 102L, 103L));
        assertThat(result.state().homeScore()).isEqualTo(1);
        assertThat(result.state().home().batterIndex()).isEqualTo(1);
        assertThat(result.state().balls()).isZero();
        assertThat(late.bases()).isEqualTo(loaded);
    }

    @Test
    void stealsWithLeadRunnerOnlyAndDiscardsTacticalPlay() {
        var engine = new GameEngine(new FixedDiceRoller().integers(19, 0));
        var match = fixture();
        var initial = engine.initialize(42, 3, match);
        var steal =
                card(
                        32,
                        CardType.PLAY,
                        new PlayPayload(
                                PlayPayload.Side.OFFENSE,
                                PlayPayload.Tier.TACTICAL,
                                "STEAL",
                                0,
                                0,
                                13,
                                0,
                                0,
                                PlayPayload.SpecialRule.STEAL));
        var before =
                new GameState(
                        42,
                        12,
                        1,
                        BOTTOM,
                        3,
                        0,
                        0,
                        0,
                        0,
                        0,
                        new GameState.Bases(102L, 103L, null),
                        1,
                        AWAITING_SWING,
                        pending(PendingPitch.Zone.BALL),
                        null,
                        null,
                        new GameState.TeamState(
                                0, 100, false, List.of(), List.of(steal), List.of()),
                        initial.away(),
                        initial.status(),
                        null);
        var result = engine.applyMove(before, match, 1, new GameEngine.BatterAction(32));
        assertThat(result.event().outcomeCode()).isEqualTo("STOLEN_BASE");
        assertThat(result.state().bases()).isEqualTo(new GameState.Bases(102L, null, 103L));
        assertThat(result.state().home().hand()).isEmpty();
        assertThat(result.state().home().discard()).containsExactly(steal);
        assertThat(result.state().balls()).isEqualTo(1);
    }

    @Test
    void pitcherBatsNinthInFullNinePlayerLineupAndWrapsToLeadoff() {
        var engine = new GameEngine(new FixedDiceRoller().integers(19, 1));
        var ballpark = card(40, CardType.STADIUM, BattedBallPhysicsTest.stadium(0, 0));
        var attack =
                card(
                        30,
                        CardType.PLAY,
                        new PlayPayload(
                                PlayPayload.Side.DEFENSE,
                                PlayPayload.Tier.BASIC,
                                "ATTACK_ZONE",
                                0,
                                0,
                                0,
                                30,
                                0,
                                null));
        var swing =
                card(
                        31,
                        CardType.PLAY,
                        new PlayPayload(
                                PlayPayload.Side.OFFENSE,
                                PlayPayload.Tier.BASIC,
                                "CONTACT_SWING",
                                2,
                                0,
                                13,
                                0,
                                0,
                                null));
        var home = fullTeam(1, 101);
        var away = fullTeam(2, 201);
        var match = new GameEngine.Match(home, away, ballpark, List.of(attack, swing));
        var initial = engine.initialize(42, 3, match);
        var ninthUp =
                new GameState(
                        42,
                        12,
                        1,
                        BOTTOM,
                        3,
                        0,
                        0,
                        2,
                        0,
                        0,
                        GameState.Bases.EMPTY,
                        1,
                        AWAITING_SWING,
                        pending(PendingPitch.Zone.HEART),
                        null,
                        null,
                        new GameState.TeamState(8, 100, false, List.of(), List.of(), List.of()),
                        initial.away(),
                        initial.status(),
                        null);
        var result = engine.applyMove(ninthUp, match, 1, new GameEngine.BatterAction(31));
        assertThat(result.event().outcomeCode()).isEqualTo("STRIKEOUT_SWINGING");
        assertThat(result.state().home().batterIndex()).isZero();
    }

    private static GameEngine.Team fullTeam(long userId, long batterId) {
        var pitch =
                card(
                        20,
                        CardType.PITCH,
                        new PitchPayload(
                                PitchPayload.PitchClass.FASTBALL,
                                95,
                                2300,
                                3,
                                6,
                                4,
                                PitchPayload.PrimaryStat.STR,
                                1,
                                0,
                                List.of()));
        var pitcher =
                new MatchupResolver.Player(
                        card(
                                batterId + 8,
                                CardType.PITCHER,
                                new PitcherPayload(
                                        10,
                                        10,
                                        10,
                                        10,
                                        10,
                                        10,
                                        BatterPayload.Handedness.R,
                                        100,
                                        4,
                                        2,
                                        List.of())),
                        List.of());
        var batters =
                java.util.stream.LongStream.range(batterId, batterId + 8)
                        .mapToObj(
                                id ->
                                        new MatchupResolver.Player(
                                                card(
                                                        id,
                                                        CardType.BATTER,
                                                        new BatterPayload(
                                                                10,
                                                                10,
                                                                10,
                                                                10,
                                                                10,
                                                                10,
                                                                BatterPayload.Handedness.R,
                                                                25,
                                                                2,
                                                                List.of())),
                                                List.of()))
                        .toList();
        var lineup = new java.util.ArrayList<MatchupResolver.Player>(9);
        lineup.addAll(batters);
        lineup.add(pitcher);
        return new GameEngine.Team(userId, lineup, pitcher, List.of(pitch), List.of());
    }

    private static GameState state(
            GameState initial,
            GameState.Half half,
            int inning,
            int outs,
            int balls,
            int strikes,
            GameState.Bases bases,
            PendingPitch pitch) {
        return new GameState(
                initial.gameId(),
                12,
                inning,
                half,
                initial.totalInnings(),
                outs,
                balls,
                strikes,
                0,
                0,
                bases,
                1,
                AWAITING_SWING,
                pitch,
                null,
                null,
                initial.home(),
                initial.away(),
                initial.status(),
                null);
    }

    private static PendingPitch pending(PendingPitch.Zone zone) {
        return new PendingPitch(
                20, 30, PitchPayload.PitchClass.FASTBALL, 95, 2300, 8, zone, 2, 2, 10, 10, 0, 0);
    }

    static GameEngine.Match fixture() {
        var ballpark = card(40, CardType.STADIUM, BattedBallPhysicsTest.stadium(0, 0));
        var attack =
                card(
                        30,
                        CardType.PLAY,
                        new PlayPayload(
                                PlayPayload.Side.DEFENSE,
                                PlayPayload.Tier.BASIC,
                                "ATTACK_ZONE",
                                0,
                                0,
                                0,
                                30,
                                0,
                                null));
        var take =
                card(
                        31,
                        CardType.PLAY,
                        new PlayPayload(
                                PlayPayload.Side.OFFENSE,
                                PlayPayload.Tier.BASIC,
                                "TAKE_PITCH",
                                0,
                                0,
                                0,
                                0,
                                0,
                                null));
        return new GameEngine.Match(team(1, 101), team(2, 201), ballpark, List.of(attack, take));
    }

    private static GameEngine.Team team(long userId, long batterId) {
        var pitch =
                card(
                        20,
                        CardType.PITCH,
                        new PitchPayload(
                                PitchPayload.PitchClass.FASTBALL,
                                95,
                                2300,
                                3,
                                6,
                                4,
                                PitchPayload.PrimaryStat.STR,
                                1,
                                0,
                                List.of()));
        var pitcher =
                card(
                        21,
                        CardType.PITCHER,
                        new PitcherPayload(
                                10,
                                10,
                                10,
                                10,
                                10,
                                10,
                                BatterPayload.Handedness.R,
                                100,
                                4,
                                2,
                                List.of()));
        var lineup =
                java.util.stream.LongStream.range(batterId, batterId + 4)
                        .mapToObj(
                                id ->
                                        new MatchupResolver.Player(
                                                card(
                                                        id,
                                                        CardType.BATTER,
                                                        new BatterPayload(
                                                                10,
                                                                10,
                                                                10,
                                                                10,
                                                                10,
                                                                10,
                                                                BatterPayload.Handedness.R,
                                                                25,
                                                                2,
                                                                List.of())),
                                                List.of()))
                        .toList();
        return new GameEngine.Team(
                userId,
                lineup,
                new MatchupResolver.Player(pitcher, List.of()),
                List.of(pitch),
                List.of());
    }

    private static Card card(long id, CardType type, Card.Payload payload) {
        return new Card(
                id,
                type,
                CardRarity.COMMON,
                CardOrigin.CURATED,
                null,
                null,
                type.name(),
                1,
                null,
                payload);
    }
}
