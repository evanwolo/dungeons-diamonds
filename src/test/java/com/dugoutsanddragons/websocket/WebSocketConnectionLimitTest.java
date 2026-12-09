package com.dugoutsanddragons.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:ws_cap;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql",
            "dugouts.ws.max-connections=2",
            "dugouts.ws.max-per-account=1"
        })
class WebSocketConnectionLimitTest {
    @LocalServerPort private int port;
    @Autowired private UserRepository users;
    @Autowired private SessionRepository sessions;

    private final HttpClient client = HttpClient.newHttpClient();
    private final List<WebSocket> sockets = new ArrayList<>();

    @AfterEach
    void closeSockets() {
        sockets.forEach(WebSocket::abort);
        client.close();
    }

    @Test
    void capsConcurrentWebSocketConnectionsAndFreesSlotOnClose() {
        WebSocket first = connect("cap_one");
        WebSocket second = connect("cap_two");

        assertThatThrownBy(() -> connect("cap_three"))
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((WebSocketHandshakeException) error.getCause())
                                                        .getResponse()
                                                        .statusCode())
                                        .isEqualTo(503));

        first.sendClose(WebSocket.NORMAL_CLOSURE, "").join();
        // Wait briefly for server-side afterConnectionClosed cleanup.
        WebSocket third = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                third = connect("cap_four_" + attempt);
                break;
            } catch (CompletionException retry) {
                try {
                    Thread.sleep(25);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
            }
        }
        assertThat(third).isNotNull();
        second.abort();
    }

    @Test
    void accountLimitAndLogoutPreserveCapacityForOtherPlayers() throws Exception {
        String token = createSession("cap_logout");
        var closed = new CompletableFuture<Integer>();
        connect(
                token,
                new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
                        closed.complete(status);
                        return null;
                    }
                });
        assertThatThrownBy(() -> connect(token, new WebSocket.Listener() {}))
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((WebSocketHandshakeException) error.getCause())
                                                        .getResponse()
                                                        .statusCode())
                                        .isEqualTo(429));
        var otherPlayer = connect("cap_other");
        var logout =
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/logout"))
                        .header("Cookie", "DD_SESSION=" + token)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build();
        assertThat(client.send(logout, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(204);
        assertThat(closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        assertThat(sessions.findValid(token, Instant.now())).isEmpty();
        assertThat(connect("cap_replacement")).isNotNull();
        assertThat(otherPlayer.isInputClosed()).isFalse();
    }

    private String createSession(String username) {
        long userId = users.insert(username, "unused");
        String token = "%064x".formatted(userId);
        sessions.insert(
                new Session(token, userId, "127.0.0.1", "test", Instant.now().plusSeconds(300)));
        return token;
    }

    private WebSocket connect(String username) {
        return connect(createSession(username), new WebSocket.Listener() {});
    }

    private WebSocket connect(String token, WebSocket.Listener listener) {
        WebSocket socket =
                client.newWebSocketBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .header("Cookie", "DD_SESSION=" + token)
                        .buildAsync(URI.create("ws://localhost:" + port + "/ws"), listener)
                        .orTimeout(5, TimeUnit.SECONDS)
                        .join();
        sockets.add(socket);
        return socket;
    }
}
