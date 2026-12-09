package com.dugoutsanddragons.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

public record ChatMessage(
        long id,
        String roomType,
        @JsonInclude(JsonInclude.Include.ALWAYS) Long gameId,
        long userId,
        String username,
        String message,
        Instant createdAt) {}
