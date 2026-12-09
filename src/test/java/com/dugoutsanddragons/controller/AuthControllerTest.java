package com.dugoutsanddragons.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.SessionRepository;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:auth;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql"
        })
@AutoConfigureMockMvc
class AuthControllerTest {
    private static final String USER_AGENT = "AuthControllerTest";
    private static final String PASSWORD = "correct horse";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionRepository sessions;

    @BeforeEach
    void clearAccounts() {
        jdbc.update("DELETE FROM sessions");
        jdbc.update("DELETE FROM registration_nonces");
        jdbc.update("DELETE FROM users");
    }

    @Test
    void registersLogsInResolvesSessionAndLogsOut() throws Exception {
        String nonce = nonce();
        JsonNode registered =
                mapper.readTree(
                        register("alice", nonce)
                                .andExpect(
                                        result ->
                                                assertThat(result.getResolvedException()).isNull())
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("username").value("alice"))
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        long userId = registered.get("userId").asLong();
        String hash =
                jdbc.queryForObject(
                        "SELECT password_hash FROM users WHERE id = ?", String.class, userId);
        assertThat(new BCryptPasswordEncoder().matches(PASSWORD, hash)).isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT used FROM registration_nonces WHERE nonce_token = ?",
                                Boolean.class,
                                nonce))
                .isTrue();

        Cookie session =
                Objects.requireNonNull(
                        request(
                                        "/api/auth/login",
                                        Map.of("username", "alice", "password", PASSWORD))
                                .andExpect(status().isOk())
                                .andExpect(cookie().httpOnly("DD_SESSION", true))
                                .andExpect(cookie().path("DD_SESSION", "/"))
                                .andExpect(cookie().maxAge("DD_SESSION", 86400))
                                .andExpect(cookie().attribute("DD_SESSION", "SameSite", "Lax"))
                                .andReturn()
                                .getResponse()
                                .getCookie("DD_SESSION"));
        assertThat(session.getValue()).matches("[0-9a-f]{64}");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT token FROM sessions WHERE user_id = ?",
                                String.class,
                                userId))
                .startsWith("!")
                .isNotEqualTo(session.getValue());
        mvc.perform(get("/api/auth/me").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("userId").value(userId))
                .andExpect(jsonPath("username").value("alice"))
                .andExpect(jsonPath("activeGameId").isEmpty());

        mvc.perform(post("/api/auth/logout").cookie(session))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge("DD_SESSION", 0));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM sessions WHERE user_id = ?",
                                Integer.class,
                                userId))
                .isZero();
        mvc.perform(get("/api/auth/me").cookie(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("code").value("UNAUTHORIZED"));
    }

    @Test
    void rejectsDuplicateUsername() throws Exception {
        register("alice", nonce()).andExpect(status().isCreated());

        register("alice", nonce())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("code").value("USERNAME_TAKEN"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsReplayedNonce() throws Exception {
        String nonce = nonce();
        register("alice", nonce).andExpect(status().isCreated());

        register("bob", nonce)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("code").value("INVALID_NONCE"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsExpiredNonce() throws Exception {
        String nonce = nonce();
        jdbc.update(
                "UPDATE registration_nonces SET expires_at = ? WHERE nonce_token = ?",
                Timestamp.from(Instant.now().minusSeconds(1)),
                nonce);

        register("alice", nonce)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("code").value("INVALID_NONCE"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT used FROM registration_nonces WHERE nonce_token = ?",
                                Boolean.class,
                                nonce))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ip", "user-agent"})
    void rejectsNonceWithDifferentBinding(String binding) throws Exception {
        String nonce = nonce();
        mvc.perform(
                        post("/api/auth/register")
                                .header(
                                        "User-Agent",
                                        binding.equals("user-agent")
                                                ? "another browser"
                                                : USER_AGENT)
                                .with(
                                        request -> {
                                            request.setRemoteAddr(
                                                    binding.equals("ip")
                                                            ? "192.0.2.1"
                                                            : "127.0.0.1");
                                            return request;
                                        })
                                .contentType("application/json")
                                .content(
                                        Objects.requireNonNull(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "username",
                                                                "alice",
                                                                "password",
                                                                PASSWORD,
                                                                "nonce",
                                                                nonce)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("code").value("INVALID_NONCE"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "unknown", "expired"})
    void rejectsUnauthenticatedMe(String sessionState) throws Exception {
        var request = get("/api/auth/me");
        if (!sessionState.equals("missing")) {
            String token = "a".repeat(64);
            request.cookie(new Cookie("DD_SESSION", token));
            if (sessionState.equals("expired")) {
                register("alice", nonce()).andExpect(status().isCreated());
                Long userId =
                        jdbc.queryForObject(
                                "SELECT id FROM users WHERE username = ?", Long.class, "alice");
                sessions.insert(
                        new Session(
                                token,
                                userId,
                                "127.0.0.1",
                                USER_AGENT,
                                Instant.now().minusSeconds(1)));
            }
        }

        mvc.perform(request)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("message").value("Authentication required."));
    }

    @Test
    void migratesActiveSessionWithoutRequiringAnotherLogin() throws Exception {
        register("legacy", nonce()).andExpect(status().isCreated());
        Long userId =
                jdbc.queryForObject(
                        "SELECT id FROM users WHERE username = ?", Long.class, "legacy");
        String token = "a".repeat(64);
        jdbc.update(
                "INSERT INTO sessions (token, user_id, ip_address, user_agent, expires_at) VALUES (?, ?, ?, ?, ?)",
                token,
                userId,
                "127.0.0.1",
                USER_AGENT,
                Timestamp.from(Instant.now().plusSeconds(60)));
        sessions.migrateLegacyTokens();
        sessions.migrateLegacyTokens();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT token FROM sessions WHERE user_id = ?",
                                String.class,
                                userId))
                .startsWith("!")
                .isNotEqualTo(token);
        mvc.perform(get("/api/auth/me").cookie(new Cookie("DD_SESSION", token)))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsPasswordsPastBcryptByteLimitBeforeConsumingNonce() throws Exception {
        String nonce = nonce();
        request(
                        "/api/auth/register",
                        Map.of("username", "unicode", "password", "é".repeat(37), "nonce", nonce))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("code").value("VALIDATION_ERROR"));
        register("unicode", nonce).andExpect(status().isCreated());
    }

    @Test
    void providesSecurityHeadersAndBoundsApiWrites() throws Exception {
        mvc.perform(get("/api/auth/nonce"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().exists("Content-Security-Policy"));
        mvc.perform(
                        post("/api/auth/login")
                                .contentType("application/json")
                                .content(" ".repeat(65_537)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(
                        post("/api/auth/login")
                                .header("Origin", "https://example.invalid")
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("code").value("ORIGIN_DENIED"));
    }

    @Test
    void rejectsInvalidCredentialsWithoutIssuingSession() throws Exception {
        request("/api/auth/login", Map.of("username", "alice", "password", PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("code").value("INVALID_CREDENTIALS"));
        register("alice", nonce()).andExpect(status().isCreated());
        request("/api/auth/login", Map.of("username", "alice", "password", "wrong password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("code").value("INVALID_CREDENTIALS"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Integer.class)).isZero();
    }

    @Test
    void validatesRegistrationBeforeConsumingNonce() throws Exception {
        String nonce = nonce();
        request("/api/auth/register", Map.of("username", "!", "password", "short", "nonce", nonce))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("code").value("VALIDATION_ERROR"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT used FROM registration_nonces WHERE nonce_token = ?",
                                Boolean.class,
                                nonce))
                .isFalse();
        register("alice", nonce).andExpect(status().isCreated());
    }

    private String nonce() throws Exception {
        JsonNode response =
                mapper.readTree(
                        mvc.perform(get("/api/auth/nonce").header("User-Agent", USER_AGENT))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String nonce = response.get("nonce").asText();
        assertThat(nonce).matches("[0-9a-f]{64}");
        assertThat(Instant.parse(response.get("expiresAt").asText())).isAfter(Instant.now());
        return nonce;
    }

    private ResultActions register(String username, String nonce) throws Exception {
        return request(
                "/api/auth/register",
                Map.of("username", username, "password", PASSWORD, "nonce", nonce));
    }

    private ResultActions request(String path, Map<String, String> body) throws Exception {
        return mvc.perform(
                post(Objects.requireNonNull(path))
                        .header("User-Agent", USER_AGENT)
                        .contentType("application/json")
                        .content(Objects.requireNonNull(mapper.writeValueAsString(body))));
    }
}
