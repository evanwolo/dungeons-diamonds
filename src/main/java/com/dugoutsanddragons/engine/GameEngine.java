package com.dugoutsanddragons.engine;

import static com.dugoutsanddragons.engine.CardStatsCalculator.modifier;
import static com.dugoutsanddragons.model.GameState.Half.*;
import static com.dugoutsanddragons.model.GameState.Phase.*;

import com.dugoutsanddragons.exception.GameFinishedException;
import com.dugoutsanddragons.exception.IllegalCardUsageException;
import com.dugoutsanddragons.exception.InvalidPhaseActionException;
import com.dugoutsanddragons.exception.NotYourTurnException;
import com.dugoutsanddragons.model.*;
import com.dugoutsanddragons.model.GameState.Bases;
import com.dugoutsanddragons.model.GameState.TeamState;
import com.dugoutsanddragons.model.PlayPayload.SpecialRule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class GameEngine {
    private final DiceRoller dice;
    private final CardStatsCalculator stats = new CardStatsCalculator();
    private final MatchupResolver matchup;
    private final BattedBallPhysics physics;
    private final FieldingResolver fielding;

    public GameEngine(DiceRoller dice) {
        this.dice = dice;
        matchup = new MatchupResolver(dice);
        physics = new BattedBallPhysics(dice);
        fielding = new FieldingResolver(dice);
    }

    public record Team(
            long userId,
            List<MatchupResolver.Player> lineup,
            MatchupResolver.Player pitcher,
            List<Card> arsenal,
            List<Card> tacticalDeck) {
        public Team {
            lineup = List.copyOf(lineup);
            arsenal = List.copyOf(arsenal);
            tacticalDeck = List.copyOf(tacticalDeck);
        }
    }

    public record Match(Team home, Team away, Card stadium, List<Card> basicPlays) {
        public Match {
            basicPlays = List.copyOf(basicPlays);
        }
    }

    public sealed interface Move permits PitchMove, BatterAction {
        long playCardId();
    }

    public record PitchMove(long pitchCardId, long playCardId, Integer targetRow, Integer targetCol)
            implements Move {
        public PitchMove(long pitchCardId, long playCardId) {
            this(pitchCardId, playCardId, null, null);
        }
    }

    public record BatterAction(
            long playCardId, PitchPrediction predictedPitch, Integer targetRow, Integer targetCol)
            implements Move {
        public BatterAction(long playCardId) {
            this(playCardId, null, null, null);
        }
    }

    public record MoveResult(GameState state, GameEvent event) {}

    public GameState initialize(long gameId, int totalInnings, Match match) {
        return new GameState(
                gameId,
                1,
                1,
                TOP,
                totalInnings,
                0,
                0,
                0,
                0,
                0,
                Bases.EMPTY,
                match.home().userId(),
                AWAITING_PITCH,
                null,
                null,
                null,
                initialTeam(match.home()),
                initialTeam(match.away()),
                GameState.Status.ACTIVE,
                null);
    }

    public MoveResult applyMove(GameState state, Match match, long actor, Move move) {
        if (state.status() != GameState.Status.ACTIVE) throw new GameFinishedException();
        if (actor != state.currentTurnUserId()) throw new NotYourTurnException();
        if (move instanceof PitchMove pitch && state.phase() == AWAITING_PITCH) {
            return pitch(state, match, pitch);
        }
        if (move instanceof BatterAction swing && state.phase() == AWAITING_SWING) {
            return swing(state, match, swing);
        }
        throw new InvalidPhaseActionException();
    }

    private MoveResult pitch(GameState state, Match match, PitchMove move) {
        boolean homePitching = state.half() == TOP;
        Team defense = homePitching ? match.home() : match.away();
        Team offense = homePitching ? match.away() : match.home();
        TeamState oldTeam = homePitching ? state.home() : state.away();
        Card pitch = findCard(defense.arsenal(), move.pitchCardId());
        if (!(pitch.payload() instanceof PitchPayload)) throw new IllegalCardUsageException();
        Card play = play(match, oldTeam, move.playCardId(), PlayPayload.Side.DEFENSE);
        var result =
                matchup.resolvePitch(
                        defense.pitcher(),
                        pitch,
                        play,
                        stadium(match),
                        oldTeam.pitcherStamina(),
                        move.targetRow(),
                        move.targetCol());
        TeamState nextTeam = consume(oldTeam, play);
        nextTeam =
                new TeamState(
                        nextTeam.batterIndex(),
                        result.remainingStamina(),
                        nextTeam.calledShotUsed(),
                        nextTeam.deck(),
                        nextTeam.hand(),
                        nextTeam.discard());
        return new MoveResult(
                new GameState(
                        state.gameId(),
                        state.turnNumber() + 1,
                        state.inning(),
                        state.half(),
                        state.totalInnings(),
                        state.outs(),
                        state.balls(),
                        state.strikes(),
                        state.homeScore(),
                        state.awayScore(),
                        state.bases(),
                        offense.userId(),
                        AWAITING_SWING,
                        result.pitch(),
                        state.lastPitchCardId(),
                        state.lastPitchClass(),
                        homePitching ? nextTeam : state.home(),
                        homePitching ? state.away() : nextTeam,
                        state.status(),
                        null),
                null);
    }

    private MoveResult swing(GameState state, Match match, BatterAction move) {
        boolean homeBatting = state.half() == BOTTOM;
        Team batting = homeBatting ? match.home() : match.away();
        Team pitching = homeBatting ? match.away() : match.home();
        TeamState battingState = homeBatting ? state.home() : state.away();
        TeamState pitchingState = homeBatting ? state.away() : state.home();
        Card chosen = play(match, battingState, move.playCardId(), PlayPayload.Side.OFFENSE);
        var offense = (PlayPayload) chosen.payload();
        var batter = batting.lineup().get(battingState.batterIndex());
        long batterId = batter.card().id();
        var pending = state.pendingPitch();
        Card pitch = findCard(pitching.arsenal(), pending.pitchCardId());
        PlayPayload defense = defensivePlay(match, pitchingState, pending.playCardId());
        var inning = new PlateState(state);
        var steal = steal(inning, batting, pitching, offense, defense, pending);
        BattedBallTelemetry telemetry = null;
        MatchupResolver.SwingResult swing = null;
        String outcome;
        if (inning.outs == 3) {
            outcome = "CAUGHT_STEALING";
        } else {
            if (pending.zone() == PendingPitch.Zone.WILD_PITCH) inning.advanceAll(1);
            var context =
                    new MatchupResolver.SwingContext(
                            inning.outs,
                            inning.strikes,
                            inning.runners[1] != null || inning.runners[2] != null,
                            homeBatting,
                            state.lastPitchCardId(),
                            state.lastPitchClass(),
                            battingState.calledShotUsed(),
                            move.predictedPitch(),
                            move.targetRow(),
                            move.targetCol());
            swing =
                    matchup.resolveSwing(
                            batter,
                            pitching.pitcher(),
                            pitch,
                            offense,
                            defense,
                            pending,
                            stadium(match),
                            context);
            if (swing.result() == MatchupResolver.PlateResult.CONTACT) {
                telemetry = physics.simulate(swing.contact(), stadium(match));
                outcome =
                        fieldBall(
                                        inning, batting, pitching, batter, batterId, offense,
                                        defense, telemetry, match)
                                .name();
            } else {
                outcome = applyCount(inning, batterId, swing.result(), pending.zone());
                if (steal.outcome() != null && !inning.completedPlate) outcome = steal.outcome();
            }
        }

        battingState = consume(battingState, chosen);
        battingState =
                new TeamState(
                        inning.completedPlate
                                ? (battingState.batterIndex() + 1) % batting.lineup().size()
                                : battingState.batterIndex(),
                        battingState.pitcherStamina(),
                        battingState.calledShotUsed() || (swing != null && swing.calledShot()),
                        battingState.deck(),
                        battingState.hand(),
                        battingState.discard());
        GameState next =
                advance(
                        state,
                        match,
                        inning,
                        homeBatting ? battingState : pitchingState,
                        homeBatting ? pitchingState : battingState);
        var log =
                new DiceLog(
                        pending.commandDie(),
                        pending.commandTotal(),
                        swing == null ? null : swing.stuffDie(),
                        swing == null ? null : swing.stuffScore(),
                        swing == null ? null : swing.swingDie(),
                        swing == null ? null : swing.swingScore(),
                        swing == null ? null : swing.batterTakeDie(),
                        swing == null ? null : swing.pitcherTakeDie(),
                        steal.runnerDie(),
                        steal.defenseDie());
        String label =
                formatPlayByPlay(
                        outcome,
                        batter.card().name(),
                        pitching.pitcher().card().name(),
                        pitch.name(),
                        inning.balls,
                        inning.strikes,
                        inning.outs,
                        inning.runs,
                        telemetry);
        return new MoveResult(
                next,
                new GameEvent(
                        state.gameId(),
                        state.turnNumber(),
                        state.inning(),
                        state.half(),
                        state.currentTurnUserId(),
                        outcome,
                        label,
                        log,
                        telemetry));
    }

    private String formatPlayByPlay(
            String outcome,
            String batterName,
            String pitcherName,
            String pitchName,
            int balls,
            int strikes,
            int outs,
            int runs,
            BattedBallTelemetry telemetry) {
        String count = balls + "-" + strikes;
        String dist = telemetry != null ? Math.round(telemetry.carryDistanceFt()) + " ft" : null;
        String text =
                switch (outcome) {
                    case "HOME_RUN" -> {
                        String hrType =
                                switch (runs) {
                                    case 4 -> "a grand slam";
                                    case 3 -> "a 3-run home run";
                                    case 2 -> "a 2-run home run";
                                    default -> "a solo home run";
                                };
                        yield batterName
                                + " hits "
                                + hrType
                                + " off "
                                + pitcherName
                                + (dist != null
                                        ? " (" + pitchName + ", " + dist + ")"
                                        : " (" + pitchName + ")");
                    }
                    case "TRIPLE" ->
                            batterName
                                    + " triples off "
                                    + pitcherName
                                    + " ("
                                    + pitchName
                                    + (dist != null ? ", " + dist : "")
                                    + ")";
                    case "DOUBLE" ->
                            batterName
                                    + " doubles off "
                                    + pitcherName
                                    + " ("
                                    + pitchName
                                    + (dist != null ? ", " + dist : "")
                                    + ")";
                    case "SINGLE" ->
                            batterName
                                    + " singles off "
                                    + pitcherName
                                    + " ("
                                    + pitchName
                                    + (dist != null ? ", " + dist : "")
                                    + ")";
                    case "WALK" ->
                            batterName + " walks against " + pitcherName + " (" + pitchName + ")";
                    case "WILD_PITCH" ->
                            "Wild pitch by " + pitcherName + " (" + pitchName + ") — " + count;
                    case "BALL" -> "Ball from " + pitcherName + " (" + pitchName + ") — " + count;
                    case "CALLED_STRIKE" ->
                            "Called strike on " + batterName + " (" + pitchName + ") — " + count;
                    case "SWINGING_STRIKE" ->
                            batterName + " swings and misses at " + pitchName + " — " + count;
                    case "FOUL" -> batterName + " fouls off " + pitchName + " — " + count;
                    case "STRIKEOUT_LOOKING" ->
                            batterName
                                    + " strikes out looking vs. "
                                    + pitcherName
                                    + " ("
                                    + pitchName
                                    + ")";
                    case "STRIKEOUT_SWINGING" ->
                            batterName
                                    + " strikes out swinging vs. "
                                    + pitcherName
                                    + " ("
                                    + pitchName
                                    + ")";
                    case "FOUL_TIP_STRIKEOUT" ->
                            batterName + " strikes out on a foul tip vs. " + pitcherName;
                    case "DOUBLE_PLAY" ->
                            batterName + " grounds into a double play off " + pitcherName;
                    case "SACRIFICE_FLY" ->
                            batterName
                                    + " hits a sacrifice fly off "
                                    + pitcherName
                                    + (dist != null ? " (" + dist + ")" : "");
                    case "SACRIFICE_BUNT" ->
                            batterName + " lays down a sacrifice bunt off " + pitcherName;
                    case "GROUNDOUT" ->
                            batterName + " grounds out vs. " + pitcherName + " (" + pitchName + ")";
                    case "LINEOUT" ->
                            batterName
                                    + " lines out vs. "
                                    + pitcherName
                                    + (dist != null ? " (" + dist + ")" : "");
                    case "FLYOUT" ->
                            batterName
                                    + " flies out vs. "
                                    + pitcherName
                                    + (dist != null ? " (" + dist + ")" : "");
                    case "POPOUT" -> batterName + " pops out vs. " + pitcherName;
                    case "STOLEN_BASE" ->
                            "Runner steals a base vs. " + pitcherName + " (" + count + ")";
                    case "CAUGHT_STEALING" -> "Runner caught stealing vs. " + pitcherName;
                    default ->
                            outcome.charAt(0)
                                    + outcome.substring(1)
                                            .toLowerCase(Locale.ROOT)
                                            .replace('_', ' ');
                };
        if (runs > 0 && !"HOME_RUN".equals(outcome)) {
            text += "; " + runs + (runs == 1 ? " run scores" : " runs score");
        }
        if (outs >= 3) {
            text += " (3 outs)";
        }
        return text.length() <= 255 ? text : text.substring(0, 252) + "...";
    }

    private record Steal(String outcome, Integer runnerDie, Integer defenseDie) {
        private static final Steal NONE = new Steal(null, null, null);
    }

    private Steal steal(
            PlateState inning,
            Team batting,
            Team pitching,
            PlayPayload offense,
            PlayPayload defense,
            PendingPitch pitch) {
        if (pitch.zone() == PendingPitch.Zone.WILD_PITCH
                || (offense.specialRule() != SpecialRule.STEAL
                        && offense.specialRule() != SpecialRule.HIT_AND_RUN)) {
            return Steal.NONE;
        }
        int from = inning.runners[1] != null ? 1 : 0;
        Long runnerId = inning.runners[from];
        if (runnerId == null || inning.runners[from + 1] != null) return Steal.NONE;
        if (defense.specialRule() == SpecialRule.PITCHOUT) {
            inning.runners[from] = null;
            inning.outs++;
            return new Steal("CAUGHT_STEALING", null, null);
        }
        var runner = runner(batting, runnerId);
        int runnerDie = dice.rollD20();
        int defenseDie = dice.rollD20();
        int runnerTotal =
                runnerDie
                        + modifier(runner.effectiveStats(stats).dex())
                        + (runner.gearHasAffix(CardAffix.STEAL_BURST) ? 2 : 0);
        int defenseTotal =
                defenseDie
                        + modifier(pitching.pitcher().effectiveStats(stats).wis())
                        + (int) Math.floor((pitch.velocityMph() - 85) / 5);
        inning.runners[from] = null;
        if (runnerTotal > defenseTotal) {
            inning.runners[from + 1] = runnerId;
            return new Steal("STOLEN_BASE", runnerDie, defenseDie);
        }
        inning.outs++;
        return new Steal("CAUGHT_STEALING", runnerDie, defenseDie);
    }

    private String applyCount(
            PlateState inning,
            long batterId,
            MatchupResolver.PlateResult result,
            PendingPitch.Zone zone) {
        switch (result) {
            case BALL -> {
                if (++inning.balls == 4) {
                    inning.walk(batterId);
                    return "WALK";
                }
                return zone == PendingPitch.Zone.WILD_PITCH ? "WILD_PITCH" : "BALL";
            }
            case CALLED_STRIKE, SWINGING_STRIKE -> {
                if (++inning.strikes == 3) {
                    inning.outs++;
                    inning.completedPlate = true;
                    return result == MatchupResolver.PlateResult.CALLED_STRIKE
                            ? "STRIKEOUT_LOOKING"
                            : "STRIKEOUT_SWINGING";
                }
                return result.name();
            }
            case FOUL -> inning.strikes = Math.min(2, inning.strikes + 1);
            case FOUL_TIP -> {
                inning.outs++;
                inning.completedPlate = true;
                return "FOUL_TIP_STRIKEOUT";
            }
            default -> throw new IllegalStateException("Contact needs a fielding result.");
        }
        return "FOUL";
    }

    private FieldingResolver.Outcome fieldBall(
            PlateState inning,
            Team batting,
            Team pitching,
            MatchupResolver.Player batter,
            long batterId,
            PlayPayload offense,
            PlayPayload defense,
            BattedBallTelemetry ball,
            Match match) {
        int sumDex =
                pitching.lineup().stream()
                        .mapToInt(player -> player.effectiveStats(stats).dex())
                        .sum();
        int defenseDex = modifier(Math.floorDiv(sumDex, pitching.lineup().size()));
        var fieldDefense = fieldDefense(pitching, defenseDex);
        var outcome =
                fielding.resolve(
                        ball,
                        stadium(match),
                        new FieldingResolver.Situation(
                                batter.effectiveStats(stats).dex(),
                                defenseDex,
                                inning.outs,
                                inning.runners[0] != null,
                                inning.runners[2] != null,
                                offense.specialRule(),
                                defense.specialRule(),
                                match.stadium().traitCode(),
                                fieldDefense));
        inning.completedPlate = true;
        switch (outcome) {
            case HOME_RUN -> {
                inning.advanceAll(3);
                inning.runs++;
            }
            case TRIPLE -> {
                inning.advanceAll(3);
                inning.runners[2] = batterId;
            }
            case DOUBLE -> {
                Long first = inning.runners[0];
                inning.advanceAll(2);
                if (first != null && (inning.outs == 2 || runnerDex(batting, first) >= 3))
                    inning.score(2);
                inning.runners[1] = batterId;
            }
            case SINGLE -> {
                if (offense.specialRule() == SpecialRule.HIT_AND_RUN) {
                    inning.advanceAll(2);
                } else if (offense.specialRule() == SpecialRule.BUNT) {
                    inning.advanceAll(1);
                } else {
                    if (inning.runners[2] != null) inning.score(2);
                    Long second = inning.runners[1];
                    Long first = inning.runners[0];
                    boolean secondScored =
                            second != null
                                    && (runnerDex(batting, second) >= 2
                                            || (ball.carryDistanceFt() >= 200
                                                    && defense.specialRule()
                                                            != SpecialRule.INFIELD_IN));
                    inning.runners[2] = secondScored ? null : second;
                    if (secondScored) inning.runs++;
                    if (secondScored && first != null && runnerDex(batting, first) >= 3) {
                        inning.runners[2] = first;
                        inning.runners[1] = null;
                    } else {
                        inning.runners[1] = first;
                    }
                }
                inning.runners[0] = batterId;
            }
            case DOUBLE_PLAY -> {
                inning.outs += 2;
                inning.runners[0] = null;
                if (inning.outs < 3) inning.advanceAll(1);
            }
            case SACRIFICE_FLY -> {
                inning.outs++;
                inning.score(2);
            }
            case SACRIFICE_BUNT -> {
                if (inning.outs < 2) inning.advanceAll(1);
                inning.outs++;
            }
            case GROUNDOUT, LINEOUT, FLYOUT, POPOUT -> inning.outs++;
        }
        return outcome;
    }

    private GameState advance(
            GameState old, Match match, PlateState plate, TeamState home, TeamState away) {
        int homeScore = old.homeScore() + (old.half() == BOTTOM ? plate.runs : 0);
        int awayScore = old.awayScore() + (old.half() == TOP ? plate.runs : 0);
        var half = old.half();
        int inning = old.inning();
        Long winner = null;
        if (inning >= old.totalInnings()) {
            if (homeScore > awayScore && (half == BOTTOM || plate.outs == 3)) {
                winner = match.home().userId();
            } else if (half == BOTTOM && plate.outs == 3 && awayScore > homeScore) {
                winner = match.away().userId();
            }
        }
        if (plate.completedPlate) {
            plate.balls = 0;
            plate.strikes = 0;
        }
        if (winner == null && plate.outs == 3) {
            if (half == BOTTOM) inning++;
            half = half == TOP ? BOTTOM : TOP;
            plate.outs = plate.balls = plate.strikes = 0;
            java.util.Arrays.fill(plate.runners, null);
            home = draw(home);
            away = draw(away);
        }
        return new GameState(
                old.gameId(),
                old.turnNumber() + 1,
                inning,
                half,
                old.totalInnings(),
                plate.outs,
                plate.balls,
                plate.strikes,
                homeScore,
                awayScore,
                plate.bases(),
                half == TOP ? match.home().userId() : match.away().userId(),
                winner == null ? AWAITING_PITCH : FINISHED,
                null,
                old.pendingPitch().pitchCardId(),
                old.pendingPitch().pitchClass(),
                home,
                away,
                winner == null ? GameState.Status.ACTIVE : GameState.Status.FINISHED,
                winner);
    }

    private TeamState initialTeam(Team team) {
        TeamState result =
                new TeamState(
                        0,
                        team.pitcher().maxStamina(),
                        false,
                        shuffled(team.tacticalDeck()),
                        List.of(),
                        List.of());
        for (int count = 0; count < 3; count++) result = draw(result);
        return result;
    }

    private TeamState draw(TeamState state) {
        if (state.hand().size() >= 3) return state;
        List<Card> deck = state.deck();
        List<Card> discard = state.discard();
        if (deck.isEmpty()) {
            if (discard.isEmpty()) return state;
            deck = shuffled(discard);
            discard = List.of();
        }
        var hand = new ArrayList<>(state.hand());
        hand.add(deck.getFirst());
        return new TeamState(
                state.batterIndex(),
                state.pitcherStamina(),
                state.calledShotUsed(),
                deck.subList(1, deck.size()),
                hand,
                discard);
    }

    private List<Card> shuffled(List<Card> cards) {
        var result = new ArrayList<>(cards);
        for (int i = result.size() - 1; i > 0; i--)
            Collections.swap(result, i, dice.nextInt(i + 1));
        return result;
    }

    private TeamState consume(TeamState state, Card card) {
        if (((PlayPayload) card.payload()).tier() == PlayPayload.Tier.BASIC) return state;
        var hand = new ArrayList<>(state.hand());
        hand.remove(card);
        var discard = new ArrayList<>(state.discard());
        discard.add(card);
        return new TeamState(
                state.batterIndex(),
                state.pitcherStamina(),
                state.calledShotUsed(),
                state.deck(),
                hand,
                discard);
    }

    private Card play(Match match, TeamState team, long id, PlayPayload.Side side) {
        return java.util.stream.Stream.concat(match.basicPlays().stream(), team.hand().stream())
                .filter(
                        card ->
                                card.id() != null
                                        && card.id() == id
                                        && card.payload() instanceof PlayPayload play
                                        && play.side() == side)
                .findFirst()
                .orElseThrow(IllegalCardUsageException::new);
    }

    private PlayPayload defensivePlay(Match match, TeamState team, long id) {
        return (PlayPayload)
                java.util.stream.Stream.concat(match.basicPlays().stream(), team.discard().stream())
                        .filter(
                                card ->
                                        card.id() != null
                                                && card.id() == id
                                                && card.payload() instanceof PlayPayload)
                        .findFirst()
                        .orElseThrow(IllegalCardUsageException::new)
                        .payload();
    }

    private Card findCard(List<Card> cards, long id) {
        return cards.stream()
                .filter(card -> card.id() != null && card.id() == id)
                .findFirst()
                .orElseThrow(IllegalCardUsageException::new);
    }

    private MatchupResolver.Player runner(Team team, long id) {
        return team.lineup().stream()
                .filter(player -> player.card().id() == id)
                .findFirst()
                .orElseThrow(IllegalCardUsageException::new);
    }

    private FieldingResolver.FieldDefense fieldDefense(Team pitching, int fallbackDexMod) {
        if (pitching.lineup().size() < 8) {
            return FieldingResolver.FieldDefense.uniform(fallbackDexMod);
        }
        return new FieldingResolver.FieldDefense(
                dexMod(pitching.lineup().get(0)),
                dexMod(pitching.lineup().get(1)),
                dexMod(pitching.lineup().get(2)),
                dexMod(pitching.lineup().get(3)),
                dexMod(pitching.lineup().get(4)),
                dexMod(pitching.lineup().get(5)),
                dexMod(pitching.lineup().get(6)),
                dexMod(pitching.lineup().get(7)),
                dexMod(pitching.pitcher()));
    }

    private int dexMod(MatchupResolver.Player player) {
        return modifier(player.effectiveStats(stats).dex());
    }

    private int runnerDex(Team team, long id) {
        return modifier(runner(team, id).effectiveStats(stats).dex());
    }

    private StadiumPayload stadium(Match match) {
        return (StadiumPayload) match.stadium().payload();
    }

    private static final class PlateState {
        private final Long[] runners;
        private int balls;
        private int strikes;
        private int outs;
        private int runs;
        private boolean completedPlate;

        private PlateState(GameState state) {
            runners =
                    new Long[] {
                        state.bases().first(), state.bases().second(), state.bases().third()
                    };
            balls = state.balls();
            strikes = state.strikes();
            outs = state.outs();
        }

        private Bases bases() {
            return new Bases(runners[0], runners[1], runners[2]);
        }

        private void score(int from) {
            runners[from] = null;
            runs++;
        }

        private void advanceAll(int distance) {
            for (int from = runners.length - 1; from >= 0; from--) {
                if (runners[from] == null) continue;
                int to = from + distance;
                if (to >= runners.length) score(from);
                else {
                    runners[to] = runners[from];
                    runners[from] = null;
                }
            }
        }

        private void walk(long batterId) {
            if (runners[0] != null) {
                if (runners[1] != null) {
                    if (runners[2] != null) score(2);
                    runners[2] = runners[1];
                }
                runners[1] = runners[0];
            }
            runners[0] = batterId;
            completedPlate = true;
        }
    }
}
