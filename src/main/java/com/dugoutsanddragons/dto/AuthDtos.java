package com.dugoutsanddragons.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthDtos {
    private AuthDtos() {
    }

    public record NonceResponse(String nonce, String expiresAt) {
    }

    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,24}") String username,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Pattern(regexp = "[0-9a-fA-F]{64}") String nonce) {
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record AuthResponse(long userId, String username, Long activeGameId) {
    }
}
