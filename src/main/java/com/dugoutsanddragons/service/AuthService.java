package com.dugoutsanddragons.service;

import com.dugoutsanddragons.config.AppProperties;
import com.dugoutsanddragons.dto.AuthDtos;
import com.dugoutsanddragons.exception.InvalidCredentialsException;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.exception.UsernameTakenException;
import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Map;

@Service
public class AuthService {
    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final NonceService nonceService;
    private final AppProperties properties;
    private final LoadoutService loadouts;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final String dummyPasswordHash = passwordEncoder.encode("unused-login-placeholder");
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(
            UserRepository userRepository,
            SessionRepository sessionRepository,
            NonceService nonceService,
            AppProperties properties,
            LoadoutService loadouts) {
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.nonceService = nonceService;
        this.properties = properties;
        this.loadouts = loadouts;
    }

    public NonceService.NonceIssue issueNonce(String ipAddress, String userAgent) {
        return nonceService.issue(ipAddress, userAgent);
    }

    @Transactional
    public User register(AuthDtos.RegisterRequest request, String ipAddress, String userAgent) {
        nonceService.consume(request.nonce(), ipAddress, userAgent);
        if (userRepository.findByUsername(request.username()).isPresent()) {
            throw new UsernameTakenException();
        }
        long userId;
        try {
            userId =
                    userRepository.insert(
                            request.username(), passwordEncoder.encode(request.password()));
        } catch (DuplicateKeyException exception) {
            throw new UsernameTakenException();
        }
        loadouts.provisionStarterIfEmpty(userId);
        return new User(userId, request.username(), null);
    }

    @Transactional
    public LoginResult login(AuthDtos.LoginRequest request, String ipAddress, String userAgent) {
        UserRepository.StoredUser stored =
                userRepository.findByUsername(request.username()).orElse(null);
        if (!passwordEncoder.matches(
                        request.password(),
                        stored == null ? dummyPasswordHash : stored.passwordHash())
                || stored == null) {
            throw new InvalidCredentialsException();
        }
        loadouts.provisionStarterIfEmpty(stored.user().id());
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        Instant expiresAt = Instant.now().plus(properties.sessionTtlHours(), ChronoUnit.HOURS);
        sessionRepository.insert(
                new Session(
                        token,
                        stored.user().id(),
                        bounded(ipAddress, 64),
                        bounded(userAgent, 512),
                        expiresAt));
        return new LoginResult(stored.user(), token, expiresAt);
    }

    public User resolve(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException();
        }
        Session session =
                sessionRepository
                        .findValid(token, Instant.now())
                        .orElseThrow(UnauthorizedException::new);
        return userRepository.findById(session.userId()).orElseThrow(UnauthorizedException::new);
    }

    public Map<String, Long> resolveValidUserIds(Collection<String> tokens) {
        return sessionRepository.findValidUserIds(tokens, Instant.now());
    }

    public User restore(User user) {
        loadouts.provisionStarterIfEmpty(user.id());
        return user;
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessionRepository.delete(token);
        }
    }

    private String bounded(String value, int maxLength) {
        return value == null ? "" : value.substring(0, Math.min(value.length(), maxLength));
    }

    public record LoginResult(User user, String token, Instant expiresAt) {}
}
