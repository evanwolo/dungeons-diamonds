package com.dugoutsanddragons.websocket;

import com.dugoutsanddragons.dto.LobbyDtos.OnlinePlayer;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.LobbyService.LobbyPresence;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PresenceRegistry implements LobbyPresence {
    private final ConcurrentHashMap<Long, PlayerPresence> connected = new ConcurrentHashMap<>();

    public WebSocketSession joinLobby(User user, WebSocketSession session) {
        return join(user, session, null);
    }

    public WebSocketSession joinGame(User user, WebSocketSession session, long gameId) {
        return join(user, session, gameId);
    }

    private WebSocketSession join(User user, WebSocketSession session, Long gameId) {
        var previous =
                connected.put(
                        user.id(),
                        new PlayerPresence(
                                new OnlinePlayer(user.id(), user.username()), session, gameId));
        return previous == null || previous.session() == session ? null : previous.session();
    }

    public boolean remove(long userId, WebSocketSession session) {
        var current = connected.get(userId);
        return current != null
                && current.session() == session
                && connected.remove(userId, current)
                && current.gameId() == null;
    }

    public boolean isInLobby(long userId, WebSocketSession session) {
        var current = connected.get(userId);
        return current != null && current.session() == session && current.gameId() == null;
    }

    public List<PlayerPresence> snapshot() {
        return connected.values().stream()
                .filter(entry -> entry.gameId() == null && entry.session().isOpen())
                .sorted(Comparator.comparingLong(presence -> presence.player().userId()))
                .toList();
    }

    @Override
    public List<OnlinePlayer> onlinePlayers() {
        return snapshot().stream().map(PlayerPresence::player).toList();
    }

    @Override
    public boolean containsPlayer(long userId) {
        PlayerPresence current = connected.get(userId);
        return current != null && current.gameId() == null && current.session().isOpen();
    }

    public PlayerPresence connectedPlayer(long userId) {
        return connected.get(userId);
    }

    public PlayerPresence moveToGame(long userId, long gameId) {
        return connected.computeIfPresent(
                userId,
                (ignored, current) ->
                        new PlayerPresence(current.player(), current.session(), gameId));
    }

    public List<PlayerPresence> gameMembers(long gameId) {
        return connected.values().stream()
                .filter(
                        entry ->
                                entry.gameId() != null
                                        && entry.gameId() == gameId
                                        && entry.session().isOpen())
                .toList();
    }

    public record PlayerPresence(OnlinePlayer player, WebSocketSession session, Long gameId) {}
}
