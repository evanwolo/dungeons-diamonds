package com.dugoutsanddragons.service;

import static com.dugoutsanddragons.exception.LobbyException.Reason.*;

import com.dugoutsanddragons.dto.CardDtos.Slot;
import com.dugoutsanddragons.dto.CardDtos.SlotType;
import com.dugoutsanddragons.dto.LobbyDtos.*;
import com.dugoutsanddragons.engine.GameEngine;
import com.dugoutsanddragons.engine.MatchupResolver.Player;
import com.dugoutsanddragons.engine.SecureDiceRoller;
import com.dugoutsanddragons.exception.LobbyException;
import com.dugoutsanddragons.exception.LobbyException.Reason;
import com.dugoutsanddragons.model.Card;
import com.dugoutsanddragons.model.CardOrigin;
import com.dugoutsanddragons.model.GameState.TeamState;
import com.dugoutsanddragons.model.PlayPayload;
import com.dugoutsanddragons.repository.CardRepository;
import com.dugoutsanddragons.repository.ChallengeRepository;
import com.dugoutsanddragons.repository.ChallengeRepository.ChallengeRow;
import com.dugoutsanddragons.repository.GameRepository;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Service
public class LobbyService {
    private static final int MATCH_INNINGS = 3;

    public interface LobbyPresence {
        List<OnlinePlayer> onlinePlayers();

        boolean containsPlayer(long userId);
    }

    public record ChallengeOpened(long recipient, ChallengeReceived payload) {}

    public record ChallengeRejected(long recipient, ChallengeDeclined payload) {}

    public record MatchStarted(long homeUserId, long awayUserId, GameStarted payload) {}

    private final ChallengeRepository challenges;
    private final GameRepository games;
    private final CardRepository cards;
    private final LoadoutService loadouts;
    private final ChatService chat;
    private final LobbyPresence presence;
    private final ApplicationEventPublisher events;
    private final GameEngine engine = new GameEngine(new SecureDiceRoller());

    public LobbyService(
            ChallengeRepository challenges,
            GameRepository games,
            CardRepository cards,
            LoadoutService loadouts,
            ChatService chat,
            LobbyPresence presence,
            ApplicationEventPublisher events) {
        this.challenges = challenges;
        this.games = games;
        this.cards = cards;
        this.loadouts = loadouts;
        this.chat = chat;
        this.presence = presence;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public LobbyState getState(long userId) {
        var pending =
                challenges.pendingFor(userId).stream()
                        .map(
                                row ->
                                        new ChallengeView(
                                                row.id(),
                                                row.challengerId(),
                                                row.challengerUsername(),
                                                row.challengedId(),
                                                row.challengedUsername(),
                                                row.createdAt()))
                        .toList();
        return new LobbyState(presence.onlinePlayers(), pending, chat.recentLobbyChat());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChallengeCreated createChallenge(long actor, ChallengeRequest request) {
        if (request.challengedUserId() == null || request.challengedUserId() <= 0) {
            throw failure(VALIDATION_ERROR, "Select a valid player to challenge.");
        }
        long target = request.challengedUserId();
        if (actor == target) throw failure(SELF_CHALLENGE, "You cannot challenge yourself.");
        lockPlayers(actor, target);
        requireAvailable(actor, target);
        if (challenges.hasPendingBetween(actor, target)) {
            throw failure(
                    DUPLICATE_CHALLENGE, "A challenge between these players is already pending.");
        }
        long id = challenges.insert(actor, target);
        ChallengeRow row = challenges.find(id).orElseThrow();
        events.publishEvent(
                new ChallengeOpened(
                        target,
                        new ChallengeReceived(
                                id, actor, row.challengerUsername(), row.createdAt())));
        return new ChallengeCreated(id, "PENDING");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChallengeResponse respondToChallenge(
            long actor, long challengeId, ResponseRequest request) {
        if (request.action() == null) throw failure(VALIDATION_ERROR, "Choose ACCEPT or DECLINE.");
        ChallengeRow original = authorizedChallenge(actor, challengeId);
        long challenger = original.challengerId();
        lockPlayers(actor, challenger);
        ChallengeRow row = authorizedChallenge(actor, challengeId);
        if (!"PENDING".equals(row.status())) throw notPending();
        if (request.action() == Action.DECLINE) {
            if (!challenges.respond(row.id(), "DECLINED")) throw notPending();
            events.publishEvent(
                    new ChallengeRejected(
                            challenger, new ChallengeDeclined(row.id(), row.challengedUsername())));
            return new ChallengeResponse("DECLINED", null);
        }

        requireAvailable(actor, challenger);
        var home = loadouts.validatedLoadout(actor);
        var away = loadouts.validatedLoadout(challenger);
        Card stadium = cardsIn(home, SlotType.STADIUM).getFirst();
        var basic =
                cards.findSeedCards("BASIC_CORE", CardOrigin.CURATED).stream()
                        .filter(
                                card ->
                                        card.payload() instanceof PlayPayload play
                                                && play.tier() == PlayPayload.Tier.BASIC)
                        .toList();
        var match = new GameEngine.Match(team(actor, home), team(challenger, away), stadium, basic);
        long gameId = games.insertMatch(actor, challenger, stadium.id(), MATCH_INNINGS);
        var state = engine.initialize(gameId, MATCH_INNINGS, match);
        games.insertInitialState(state);
        saveSnapshot(gameId, actor, home, state.home());
        saveSnapshot(gameId, challenger, away, state.away());
        if (!challenges.respond(row.id(), "ACCEPTED")) throw notPending();
        challenges.cancelOtherPending(row.id(), actor, challenger);
        events.publishEvent(new MatchStarted(actor, challenger, new GameStarted(gameId)));
        return new ChallengeResponse("ACCEPTED", gameId);
    }

    private ChallengeRow authorizedChallenge(long actor, long id) {
        return challenges
                .find(id)
                .filter(row -> row.challengedId() == actor)
                .orElseThrow(() -> failure(FORBIDDEN, "Only the challenged player can respond."));
    }

    private void lockPlayers(long first, long second) {
        if (!loadouts.lockPlayer(Math.min(first, second))
                || !loadouts.lockPlayer(Math.max(first, second))) {
            throw unavailable();
        }
    }

    private void requireAvailable(long first, long second) {
        if (!presence.containsPlayer(first)
                || !presence.containsPlayer(second)
                || games.hasActiveGame(first)
                || games.hasActiveGame(second)) {
            throw unavailable();
        }
    }

    private GameEngine.Team team(long userId, LoadoutService.LockedLoadout loadout) {
        var lineup =
                cardsIn(loadout, SlotType.BATTER).stream()
                        .map(card -> player(card, loadout))
                        .toList();
        var pitcher = player(cardsIn(loadout, SlotType.PITCHER).getFirst(), loadout);
        return new GameEngine.Team(
                userId,
                lineup,
                pitcher,
                cardsIn(loadout, SlotType.PITCH),
                cardsIn(loadout, SlotType.TACTICAL_DECK));
    }

    private List<Card> cardsIn(LoadoutService.LockedLoadout loadout, SlotType type) {
        return loadout.slots().stream()
                .filter(slot -> slot.slotType() == type)
                .sorted(Comparator.comparingInt(Slot::slotIndex))
                .map(slot -> loadout.cards().get(slot.cardId()))
                .toList();
    }

    private Player player(Card card, LoadoutService.LockedLoadout loadout) {
        var equipment =
                loadout.slots().stream()
                        .filter(
                                slot ->
                                        slot.slotType() == SlotType.EQUIPMENT
                                                && Objects.equals(
                                                        slot.attachedToCardId(), card.id()))
                        .map(slot -> loadout.cards().get(slot.cardId()))
                        .toList();
        return new Player(card, equipment);
    }

    private void saveSnapshot(
            long gameId, long userId, LoadoutService.LockedLoadout loadout, TeamState state) {
        for (Slot slot : loadout.slots()) {
            if (slot.slotType() == SlotType.STADIUM || slot.slotType() == SlotType.TACTICAL_DECK)
                continue;
            games.insertRosterSlot(
                    gameId,
                    userId,
                    slot.slotType().name(),
                    slot.slotIndex(),
                    slot.cardId(),
                    slot.attachedToCardId());
        }
        int position = 0;
        for (Card card : state.hand())
            games.insertTacticalCard(gameId, userId, card.id(), "HAND", position++);
        for (Card card : state.deck())
            games.insertTacticalCard(gameId, userId, card.id(), "DECK", position++);
    }

    private static LobbyException failure(Reason reason, String message) {
        return new LobbyException(reason, message);
    }

    private static LobbyException unavailable() {
        return failure(TARGET_UNAVAILABLE, "Both players must be available in the lobby.");
    }

    private static LobbyException notPending() {
        return failure(CHALLENGE_NOT_PENDING, "That challenge is no longer pending.");
    }
}
