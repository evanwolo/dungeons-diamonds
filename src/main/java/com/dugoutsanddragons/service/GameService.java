package com.dugoutsanddragons.service;

import com.dugoutsanddragons.dto.CardDtos.OwnedCard;
import com.dugoutsanddragons.dto.GameDtos.*;
import com.dugoutsanddragons.engine.CardGenerator;
import com.dugoutsanddragons.engine.CardStatsCalculator;
import com.dugoutsanddragons.engine.DiceRoller;
import com.dugoutsanddragons.engine.GameEngine;
import com.dugoutsanddragons.engine.MatchupResolver;
import com.dugoutsanddragons.engine.SecureDiceRoller;
import com.dugoutsanddragons.exception.GameAccessException;
import com.dugoutsanddragons.exception.GameFinishedException;
import com.dugoutsanddragons.exception.InvalidPhaseActionException;
import com.dugoutsanddragons.model.*;
import com.dugoutsanddragons.model.GameState.TeamState;
import com.dugoutsanddragons.repository.CardRepository;
import com.dugoutsanddragons.repository.GameEventRepository;
import com.dugoutsanddragons.repository.GameRepository;
import com.dugoutsanddragons.repository.GameRepository.GameRow;
import com.dugoutsanddragons.repository.GameRepository.RosterSlot;
import com.dugoutsanddragons.repository.GameRepository.TacticalCard;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class GameService {
    private static final int[] WINNER_CUTOFFS = {40, 70, 90};
    private static final int[] RUNNER_UP_CUTOFFS = {55, 80, 93};

    private final GameRepository games;
    private final CardRepository cards;
    private final GameEventRepository gameEvents;
    private final ApplicationEventPublisher notifications;
    private final DiceRoller dice = new SecureDiceRoller();
    private final SecureRandom rewardSeeds = new SecureRandom();
    private final GameEngine engine = new GameEngine(dice);
    private final MatchupResolver matchup = new MatchupResolver(dice);
    private final CardStatsCalculator stats = new CardStatsCalculator();
    private final CardGenerator generator = new CardGenerator();

    public record MoveCommitted(StateUpdated payload) {}

    public record GameEnded(GameOver payload) {}

    private record MatchSnapshot(GameEngine.Match match, GameState state, Map<Long, Card> cards) {}

    public GameService(
            GameRepository games,
            CardRepository cards,
            GameEventRepository gameEvents,
            ApplicationEventPublisher notifications) {
        this.games = games;
        this.cards = cards;
        this.gameEvents = gameEvents;
        this.notifications = notifications;
    }

    public void requireParticipant(long gameId, long viewerId) {
        authorized(gameId, viewerId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StateView getState(long gameId, long viewerId) {
        GameRow game = authorized(gameId, viewerId);
        var snapshot = readSnapshot(game);
        var state = snapshot.state();
        var match = snapshot.match();
        boolean home = game.homeUserId() == viewerId;
        boolean homePitching = state.half() == GameState.Half.TOP;
        boolean defending = home == homePitching;
        boolean active = state.status() == GameState.Status.ACTIVE;
        var offense = homePitching ? match.away() : match.home();
        var defense = homePitching ? match.home() : match.away();
        TeamState battingState = homePitching ? state.away() : state.home();
        TeamState pitchingState = homePitching ? state.home() : state.away();
        var batter = offense.lineup().get(battingState.batterIndex());
        var pitcher = defense.pitcher();
        var basicSide = defending ? PlayPayload.Side.DEFENSE : PlayPayload.Side.OFFENSE;
        var basics =
                match.basicPlays().stream()
                        .filter(card -> ((PlayPayload) card.payload()).side() == basicSide)
                        .map(OwnedCard::from)
                        .toList();
        var arsenal =
                defending
                        ? defense.arsenal().stream()
                                .map(
                                        card ->
                                                new ArsenalCard(
                                                        card.id(),
                                                        card.name(),
                                                        card.rarity(),
                                                        card.traitCode(),
                                                        card.payload()))
                                .toList()
                        : List.<ArsenalCard>of();
        var hand =
                (home ? state.home() : state.away()).hand().stream().map(OwnedCard::from).toList();
        String hint = null;
        if (active
                && !defending
                && state.phase() == GameState.Phase.AWAITING_SWING
                && state.pendingPitch() != null) {
            var pitch =
                    (PitchPayload)
                            snapshot.cards().get(state.pendingPitch().pitchCardId()).payload();
            hint = matchup.scoutingHint(batter, pitch, (StadiumPayload) match.stadium().payload());
        }
        var recent = gameEvents.recent(gameId, 200);
        LatestEvent latest = recent.isEmpty() ? null : latest(recent.getFirst());
        var history =
                recent.stream()
                        .map(
                                event ->
                                        new EventSummary(
                                                event.turnNumber(),
                                                event.inning(),
                                                event.half(),
                                                event.outcomeCode(),
                                                event.outcomeText()))
                        .toList();
        var rewards =
                active
                        ? List.<OwnedCard>of()
                        : cards.findRewards(gameId, viewerId).stream()
                                .map(OwnedCard::from)
                                .toList();
        var runners =
                new BaseRunners(
                        runnerCard(offense, state.bases().first()),
                        runnerCard(offense, state.bases().second()),
                        runnerCard(offense, state.bases().third()));
        var fielders = defense.lineup().stream().limit(8).map(this::activeCard).toList();
        var battingLineup = offense.lineup().stream().map(this::activeCard).toList();
        return new StateView(
                gameId,
                state.status(),
                state.winnerUserId(),
                game.homeUserId(),
                game.awayUserId(),
                state.totalInnings(),
                state.turnNumber(),
                state.inning(),
                state.half(),
                state.currentTurnUserId(),
                active ? state.phase() : null,
                state.outs(),
                state.balls(),
                state.strikes(),
                state.homeScore(),
                state.awayScore(),
                state.bases(),
                runners,
                OwnedCard.from(match.stadium()),
                activeCard(batter),
                activeCard(pitcher),
                fielders,
                battingLineup,
                battingState.batterIndex(),
                new Stamina(pitchingState.pitcherStamina(), pitcher.maxStamina()),
                home ? ViewerSide.HOME : ViewerSide.AWAY,
                active && state.currentTurnUserId() == viewerId,
                arsenal,
                basics,
                hand,
                hint,
                latest,
                history,
                rewards);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MoveResponse submitMove(long gameId, long actor, MoveRequest request) {
        GameRow game = lockActive(gameId, actor);
        var snapshot = readSnapshot(game);
        var result = engine.applyMove(snapshot.state(), snapshot.match(), actor, toMove(request));
        var next = result.state();
        games.saveState(next);
        if (!next.home().equals(snapshot.state().home()))
            saveTactics(gameId, game.homeUserId(), next.home());
        if (!next.away().equals(snapshot.state().away()))
            saveTactics(gameId, game.awayUserId(), next.away());
        if (result.event() != null) gameEvents.append(result.event());
        if (next.status() == GameState.Status.FINISHED) {
            complete(game, next.status(), next.winnerUserId(), true);
        } else {
            notifications.publishEvent(
                    new MoveCommitted(new StateUpdated(gameId, next.turnNumber())));
        }
        return new MoveResponse(true, next.turnNumber(), next.status());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ConcedeResponse concede(long gameId, long actor) {
        GameRow game = lockActive(gameId, actor);
        GameState old = games.findState(game);
        long winner = game.homeUserId() == actor ? game.awayUserId() : game.homeUserId();
        GameState.Status status = GameState.Status.CONCEDED;
        games.saveState(
                new GameState(
                        gameId,
                        old.turnNumber(),
                        old.inning(),
                        old.half(),
                        old.totalInnings(),
                        old.outs(),
                        old.balls(),
                        old.strikes(),
                        old.homeScore(),
                        old.awayScore(),
                        old.bases(),
                        old.currentTurnUserId(),
                        GameState.Phase.FINISHED,
                        null,
                        old.lastPitchCardId(),
                        old.lastPitchClass(),
                        old.home(),
                        old.away(),
                        status,
                        winner));
        complete(game, status, winner, old.inning() >= 2);
        return new ConcedeResponse(gameId, status, winner);
    }

    private GameRow lockActive(long gameId, long actor) {
        authorized(gameId, actor);
        games.lockState(gameId);
        GameRow current = authorized(gameId, actor);
        if (current.status() != GameState.Status.ACTIVE) throw new GameFinishedException();
        return current;
    }

    private GameRow authorized(long gameId, long viewer) {
        var game =
                games.findGame(gameId)
                        .orElseThrow(
                                () ->
                                        new GameAccessException(
                                                GameAccessException.Reason.NOT_FOUND,
                                                "Game not found."));
        if (game.homeUserId() != viewer && game.awayUserId() != viewer) {
            throw new GameAccessException(
                    GameAccessException.Reason.FORBIDDEN,
                    "Only game participants can access this game.");
        }
        return game;
    }

    private void complete(GameRow game, GameState.Status status, long winner, boolean eligible) {
        if (!games.finishActiveGame(game.id(), status, winner)) throw new GameFinishedException();
        if (eligible
                && !games.hasRecentRewardedMatch(game, Instant.now().minus(1, ChronoUnit.DAYS))) {
            long runnerUp = winner == game.homeUserId() ? game.awayUserId() : game.homeUserId();
            grantPack(game.id(), winner, 3, WINNER_CUTOFFS);
            grantPack(game.id(), runnerUp, 1, RUNNER_UP_CUTOFFS);
        }
        notifications.publishEvent(new GameEnded(new GameOver(game.id(), status, winner)));
    }

    private void grantPack(long gameId, long userId, int size, int[] cutoffs) {
        var types = CardType.values();
        for (int index = 0; index < size; index++) {
            CardType type = types[dice.nextInt(types.length)];
            int roll = dice.nextInt(100);
            CardRarity rarity =
                    roll < cutoffs[0]
                            ? CardRarity.COMMON
                            : roll < cutoffs[1]
                                    ? CardRarity.UNCOMMON
                                    : roll < cutoffs[2] ? CardRarity.RARE : CardRarity.EPIC;
            long id = cards.insert(generator.generate(type, rarity, rewardSeeds.nextLong()));
            cards.grantReward(userId, id, gameId);
        }
    }

    private GameEngine.Move toMove(MoveRequest request) {
        if (request.actionType() == null || request.playCardId() == null)
            throw new InvalidPhaseActionException();
        return switch (request.actionType()) {
            case PITCH -> {
                if (request.pitchCardId() == null || request.predictedPitch() != null) {
                    throw new InvalidPhaseActionException();
                }
                Integer row = request.targetRow();
                Integer col = request.targetCol();
                if ((row == null) != (col == null)) throw new InvalidPhaseActionException();
                if (row != null && (row < 1 || row > 3 || col < 1 || col > 3)) {
                    throw new InvalidPhaseActionException();
                }
                yield new GameEngine.PitchMove(
                        request.pitchCardId(), request.playCardId(), row, col);
            }
            case BATTER_ACTION -> {
                if (request.pitchCardId() != null) {
                    throw new InvalidPhaseActionException();
                }
                Integer row = request.targetRow();
                Integer col = request.targetCol();
                if ((row == null) != (col == null)) throw new InvalidPhaseActionException();
                if (row != null && (row < 1 || row > 3 || col < 1 || col > 3)) {
                    throw new InvalidPhaseActionException();
                }
                yield new GameEngine.BatterAction(
                        request.playCardId(), request.predictedPitch(), row, col);
            }
        };
    }

    private MatchSnapshot readSnapshot(GameRow game) {
        var ownCards =
                cards.findMatchCards(game.id()).stream()
                        .collect(Collectors.toMap(Card::id, card -> card));
        var basics =
                cards.findSeedCards("BASIC_CORE", CardOrigin.CURATED).stream()
                        .filter(
                                card ->
                                        card.payload() instanceof PlayPayload play
                                                && play.tier() == PlayPayload.Tier.BASIC)
                        .toList();
        var roster = games.findRoster(game.id());
        var tactical = games.findTactics(game.id());
        var old = games.findState(game);
        var home = teamState(old.home(), game.homeUserId(), tactical, ownCards);
        var away = teamState(old.away(), game.awayUserId(), tactical, ownCards);
        var state =
                new GameState(
                        old.gameId(),
                        old.turnNumber(),
                        old.inning(),
                        old.half(),
                        old.totalInnings(),
                        old.outs(),
                        old.balls(),
                        old.strikes(),
                        old.homeScore(),
                        old.awayScore(),
                        old.bases(),
                        old.currentTurnUserId(),
                        old.phase(),
                        old.pendingPitch(),
                        old.lastPitchCardId(),
                        old.lastPitchClass(),
                        home,
                        away,
                        old.status(),
                        old.winnerUserId());
        var match =
                new GameEngine.Match(
                        team(game.homeUserId(), roster, ownCards),
                        team(game.awayUserId(), roster, ownCards),
                        ownCards.get(game.stadiumCardId()),
                        basics);
        return new MatchSnapshot(match, state, ownCards);
    }

    private GameEngine.Team team(long userId, List<RosterSlot> roster, Map<Long, Card> cardsById) {
        var slots = roster.stream().filter(slot -> slot.userId() == userId).toList();
        var batters =
                slots.stream()
                        .filter(slot -> "BATTER".equals(slot.slotType()))
                        .sorted(java.util.Comparator.comparingInt(RosterSlot::slotIndex))
                        .map(slot -> player(slot.cardId(), slots, cardsById))
                        .toList();
        long pitcherId =
                slots.stream()
                        .filter(slot -> "PITCHER".equals(slot.slotType()))
                        .findFirst()
                        .orElseThrow()
                        .cardId();
        var pitcher = player(pitcherId, slots, cardsById);
        var lineup = new java.util.ArrayList<MatchupResolver.Player>(batters.size() + 1);
        lineup.addAll(batters);
        lineup.add(pitcher);
        var arsenal =
                slots.stream()
                        .filter(slot -> "PITCH".equals(slot.slotType()))
                        .map(slot -> cardsById.get(slot.cardId()))
                        .toList();
        return new GameEngine.Team(userId, lineup, pitcher, arsenal, List.of());
    }

    private MatchupResolver.Player player(
            long id, List<RosterSlot> slots, Map<Long, Card> cardsById) {
        var gear =
                slots.stream()
                        .filter(
                                slot ->
                                        "EQUIPMENT".equals(slot.slotType())
                                                && Objects.equals(slot.attachedToCardId(), id))
                        .map(slot -> cardsById.get(slot.cardId()))
                        .toList();
        return new MatchupResolver.Player(cardsById.get(id), gear);
    }

    private TeamState teamState(
            TeamState base, long id, List<TacticalCard> cards, Map<Long, Card> byId) {
        var owned = cards.stream().filter(card -> card.userId() == id).toList();
        return new TeamState(
                base.batterIndex(),
                base.pitcherStamina(),
                base.calledShotUsed(),
                zone(owned, byId, "DECK"),
                zone(owned, byId, "HAND"),
                zone(owned, byId, "DISCARD"));
    }

    private List<Card> zone(List<TacticalCard> cards, Map<Long, Card> byId, String zone) {
        return cards.stream()
                .filter(card -> zone.equals(card.zone()))
                .map(card -> byId.get(card.cardId()))
                .toList();
    }

    private void saveTactics(long gameId, long userId, TeamState state) {
        int index = 0;
        for (Card card : state.hand())
            games.saveTacticalCard(gameId, userId, card.id(), "HAND", index++);
        for (Card card : state.deck())
            games.saveTacticalCard(gameId, userId, card.id(), "DECK", index++);
        for (Card card : state.discard())
            games.saveTacticalCard(gameId, userId, card.id(), "DISCARD", index++);
    }

    private ActiveCard runnerCard(GameEngine.Team offense, Long cardId) {
        if (cardId == null) return null;
        return offense.lineup().stream()
                .filter(player -> player.card().id() == cardId)
                .findFirst()
                .map(this::activeCard)
                .orElse(null);
    }

    private ActiveCard activeCard(MatchupResolver.Player player) {
        var equipment =
                player.equipment().stream().map(card -> (EquipmentPayload) card.payload()).toList();
        var effective =
                player.card().payload() instanceof BatterPayload batter
                        ? stats.effectiveStats(batter, equipment)
                        : stats.effectiveStats((PitcherPayload) player.card().payload(), equipment);
        return new ActiveCard(
                OwnedCard.from(player.card()),
                new EffectiveStats(
                        effective.str(),
                        effective.dex(),
                        effective.con(),
                        effective.intStat(),
                        effective.wis(),
                        effective.cha()));
    }

    private LatestEvent latest(GameEvent event) {
        return new LatestEvent(
                event.turnNumber(),
                event.inning(),
                event.half(),
                event.outcomeCode(),
                event.outcomeText(),
                event.diceLog(),
                event.telemetry());
    }
}
