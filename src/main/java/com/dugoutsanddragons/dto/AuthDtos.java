package com.dugoutsanddragons.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.AssertTrue;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.nio.charset.StandardCharsets;

public final class AuthDtos {
    private AuthDtos() {
    }

    public record NonceResponse(String nonce, String expiresAt) {
    }

    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,24}") String username,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Pattern(regexp = "[0-9a-fA-F]{64}") String nonce) {
        @JsonIgnore
        @AssertTrue
        public boolean isPasswordWithinBcryptLimit() {
            return fitsBcrypt(password);
        }
    }

    public record LoginRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,24}") String username,
                               @NotBlank @Size(max = 72) String password) {
        @JsonIgnore
        @AssertTrue
        public boolean isPasswordWithinBcryptLimit() {
            return fitsBcrypt(password);
        }
    }

    private static boolean fitsBcrypt(String password) {
        return password == null || password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    public record AuthResponse(long userId, String username, Long activeGameId) {
    }
}
