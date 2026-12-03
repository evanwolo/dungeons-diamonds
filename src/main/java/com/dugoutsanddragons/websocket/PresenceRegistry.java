package com.dugoutsanddragons.websocket;

import com.dugoutsanddragons.model.User;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

@Component
public class PresenceRegistry {
    private final ConcurrentHashMap<Long, PlayerPresence> lobby = new ConcurrentHashMap<>();

    public WebSocketSession joinLobby(User user, WebSocketSession session) {
        var previous = lobby.put(user.id(),
                new PlayerPresence(new OnlinePlayer(user.id(), user.username()), session));
        return previous == null || previous.session() == session ? null : previous.session();
    }

    public boolean remove(long userId, WebSocketSession session) {
        var current = lobby.get(userId);
        return current != null && current.session() == session && lobby.remove(userId, current);
    }

    public boolean isInLobby(long userId, WebSocketSession session) {
        var current = lobby.get(userId);
        return current != null && current.session() == session;
    }

    public List<PlayerPresence> snapshot() {
        return lobby.values().stream()
                .sorted(Comparator.comparingLong(presence -> presence.player().userId()))
                .toList();
    }

    public record OnlinePlayer(long userId, String username) {
    }

    public record PlayerPresence(OnlinePlayer player, WebSocketSession session) {
    }
}
