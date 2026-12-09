package com.dugoutsanddragons.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dugoutsanddragons.config.AppProperties;
import com.dugoutsanddragons.dto.AuthDtos;
import com.dugoutsanddragons.exception.InvalidCredentialsException;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.exception.UsernameTakenException;
import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Instant;
import java.util.Optional;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
    @Mock private UserRepository userRepository;
    @Mock private SessionRepository sessionRepository;
    @Mock private NonceService nonceService;
    @Mock private LoadoutService loadouts;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService =
                new AuthService(
                        userRepository,
                        sessionRepository,
                        nonceService,
                        new AppProperties("DD_SESSION", 24, 10),
                        loadouts);
    }

    @Test
    void registersAfterNonceValidationAndHashesPassword() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.insert(eq("alice"), anyString())).thenReturn(7L);

        User user =
                authService.register(
                        new AuthDtos.RegisterRequest("alice", "correct horse", "a".repeat(64)),
                        "127.0.0.1",
                        "agent");

        assertThat(user).isEqualTo(new User(7L, "alice", null));
        verify(nonceService).consume("a".repeat(64), "127.0.0.1", "agent");
        verify(userRepository)
                .insert(
                        eq("alice"),
                        org.mockito.ArgumentMatchers.argThat(
                                hash ->
                                        new BCryptPasswordEncoder()
                                                .matches("correct horse", hash)));
    }

    @Test
    void rejectsDuplicateUsername() {
        when(userRepository.findByUsername("alice"))
                .thenReturn(
                        Optional.of(
                                new UserRepository.StoredUser(
                                        new User(7L, "alice", null), "hash")));

        assertThatThrownBy(
                        () ->
                                authService.register(
                                        new AuthDtos.RegisterRequest(
                                                "alice", "correct horse", "a".repeat(64)),
                                        "ip",
                                        "agent"))
                .isInstanceOf(UsernameTakenException.class);
    }

    @Test
    void logsInAndCreatesSession() {
        String hash = new BCryptPasswordEncoder().encode("correct horse");
        User user = new User(7L, "alice", null);
        when(userRepository.findByUsername("alice"))
                .thenReturn(Optional.of(new UserRepository.StoredUser(user, hash)));

        AuthService.LoginResult result =
                authService.login(
                        new AuthDtos.LoginRequest("alice", "correct horse"), "ip", "agent");

        assertThat(result.user()).isEqualTo(user);
        assertThat(result.token()).hasSize(64);
        verify(sessionRepository).insert(any());
    }

    @Test
    void rejectsInvalidLogin() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                authService.login(
                                        new AuthDtos.LoginRequest("alice", "wrong"), "ip", "agent"))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void rejectsIncorrectPassword() {
        when(userRepository.findByUsername("alice"))
                .thenReturn(
                        Optional.of(
                                new UserRepository.StoredUser(
                                        new User(7L, "alice", null),
                                        new BCryptPasswordEncoder().encode("correct horse"))));

        assertThatThrownBy(
                        () ->
                                authService.login(
                                        new AuthDtos.LoginRequest("alice", "wrong"), "ip", "agent"))
                .isInstanceOf(InvalidCredentialsException.class);
        org.mockito.Mockito.verifyNoInteractions(sessionRepository);
    }

    @Test
    void resolvesUserFromValidSession() {
        User user = new User(7L, "alice", 42L);
        when(sessionRepository.findValid(eq("token"), any(Instant.class)))
                .thenReturn(
                        Optional.of(
                                new Session(
                                        "token",
                                        7L,
                                        "ip",
                                        "agent",
                                        Instant.now().plusSeconds(60))));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));

        assertThat(authService.resolve("token")).isEqualTo(user);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void rejectsMissingSession(String token) {
        assertThatThrownBy(() -> authService.resolve(token))
                .isInstanceOf(UnauthorizedException.class);
        org.mockito.Mockito.verifyNoInteractions(sessionRepository, userRepository);
    }

    @Test
    void rejectsUnknownOrExpiredSession() {
        when(sessionRepository.findValid(eq("token"), any(Instant.class)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.resolve("token"))
                .isInstanceOf(UnauthorizedException.class);
        org.mockito.Mockito.verifyNoInteractions(userRepository);
    }

    @Test
    void deletesSessionOnLogout() {
        authService.logout("token");

        verify(sessionRepository).delete("token");
    }
}
