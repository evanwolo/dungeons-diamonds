package com.dugoutsanddragons.service;

import com.dugoutsanddragons.model.ChatMessage;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.repository.ChatRepository;
import com.dugoutsanddragons.repository.GameRepository;
import com.dugoutsanddragons.repository.LoadoutRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChatService {
    private final ChatRepository chat;
    private final GameRepository games;
    private final LoadoutRepository users;

    public ChatService(ChatRepository chat, GameRepository games, LoadoutRepository users) {
        this.chat = chat;
        this.games = games;
        this.users = users;
    }

    public List<ChatMessage> recentLobbyChat() {
        return chat.findRecentLobby(50);
    }

    @Transactional
    public ChatMessage sendLobbyMessage(User author, String message) {
        if (author.activeGameId() != null || !users.lockUser(author.id()) || games.hasActiveGame(author.id())) {
            throw new LobbyAccessDeniedException();
        }
        if (message == null || message.isBlank() || message.codePointCount(0, message.length()) > 500) {
            throw new IllegalArgumentException("Enter a message of 1–500 characters.");
        }
        return chat.insertLobbyMessage(author, message);
    }

    public static class LobbyAccessDeniedException extends RuntimeException {
        public LobbyAccessDeniedException() {
            super("Players in an active game cannot use lobby chat.");
        }
    }
}
