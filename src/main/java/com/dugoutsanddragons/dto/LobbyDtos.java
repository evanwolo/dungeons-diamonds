package com.dugoutsanddragons.dto;

import com.dugoutsanddragons.model.ChatMessage;

import java.time.Instant;
import java.util.List;

public final class LobbyDtos {
    private LobbyDtos() {}

    public record OnlinePlayer(long userId, String username) {}

    public record ChallengeView(
            long challengeId,
            long challengerId,
            String challengerUsername,
            long challengedId,
            String challengedUsername,
            Instant createdAt) {}

    public record LobbyState(
            List<OnlinePlayer> onlinePlayers,
            List<ChallengeView> pendingChallenges,
            List<ChatMessage> recentChat) {}

    public record ChallengeRequest(Long challengedUserId) {}

    public record ChallengeCreated(long challengeId, String status) {}

    public enum Action {
        ACCEPT,
        DECLINE
    }

    public record ResponseRequest(Action action) {}

    public record ChallengeResponse(String status, Long gameId) {}

    public record ChallengeReceived(
            long challengeId, long challengerId, String challengerUsername, Instant createdAt) {}

    public record ChallengeDeclined(long challengeId, String challengedUsername) {}

    public record GameStarted(long gameId) {}
}
