package com.dugoutsanddragons.model;

import java.time.Instant;

public record Session(
        String token, long userId, String ipAddress, String userAgent, Instant expiresAt) {}
