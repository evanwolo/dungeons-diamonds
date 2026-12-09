package com.dugoutsanddragons.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.autoconfigure.exclude=",
        "spring.datasource.url=jdbc:h2:mem:ws_cap;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.data-locations=classpath:seed.sql",
        "dugouts.ws.max-connections=2"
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
                .satisfies(error -> assertThat(((WebSocketHandshakeException) error.getCause())
                        .getResponse().statusCode()).isEqualTo(503));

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

    private WebSocket connect(String username) {
        long userId = users.insert(username, "unused");
        String token = "%064x".formatted(userId);
        sessions.insert(new Session(token, userId, "127.0.0.1", "test", Instant.now().plusSeconds(300)));
        WebSocket socket = client.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .header("Cookie", "DD_SESSION=" + token)
                .buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {})
                .orTimeout(5, TimeUnit.SECONDS)
                .join();
        sockets.add(socket);
        return socket;
    }
}
