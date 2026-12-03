package com.dugoutsanddragons.service;

import com.dugoutsanddragons.model.ChatMessage;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.repository.ChatRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChatService {
    private final ChatRepository chat;

    public ChatService(ChatRepository chat) {
        this.chat = chat;
    }

    @Transactional
    public ChatMessage sendLobbyMessage(User author, String message) {
        if (author.activeGameId() != null) {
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
