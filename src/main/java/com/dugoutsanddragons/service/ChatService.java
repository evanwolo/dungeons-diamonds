package com.dugoutsanddragons.service;

import com.dugoutsanddragons.model.ChatMessage;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.repository.ChatRepository;
import com.dugoutsanddragons.repository.GameRepository;
import com.dugoutsanddragons.repository.LoadoutRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ChatService {
    private final ChatRepository chat;
    private final GameRepository games;
    private final LoadoutRepository users;

    private final GameService matches;

    public ChatService(
            ChatRepository chat,
            GameRepository games,
            LoadoutRepository users,
            GameService matches) {
        this.matches = matches;
        this.chat = chat;
        this.games = games;
        this.users = users;
    }

    public List<ChatMessage> recentLobbyChat() {
        return chat.findRecentLobby(50);
    }

    @Transactional
    public ChatMessage sendLobbyMessage(User author, String message) {
        if (author.activeGameId() != null
                || !users.lockUser(author.id())
                || games.hasActiveGame(author.id())) {
            throw new LobbyAccessDeniedException();
        }
        validate(message);
        return chat.insertMessage("LOBBY", null, author, message);
    }

    public List<ChatMessage> recentGameChat(long gameId, long viewerId) {
        matches.requireParticipant(gameId, viewerId);
        return chat.recent("GAME", gameId, 50);
    }

    @Transactional
    public ChatMessage sendGameMessage(long gameId, User author, String message) {
        matches.requireParticipant(gameId, author.id());
        validate(message);
        return chat.insertMessage("GAME", gameId, author, message);
    }

    private static void validate(String message) {
        if (message == null
                || message.isBlank()
                || message.codePointCount(0, message.length()) > 500) {
            throw new IllegalArgumentException("Enter a message of 1–500 characters.");
        }
    }

    public static class LobbyAccessDeniedException extends RuntimeException {
        public LobbyAccessDeniedException() {
            super("Players in an active game cannot use lobby chat.");
        }
    }
}
