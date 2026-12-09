package com.dugoutsanddragons.config;

import com.dugoutsanddragons.repository.ChatRepository;
import com.dugoutsanddragons.repository.NonceRepository;
import com.dugoutsanddragons.repository.SessionRepository;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Configuration
@EnableScheduling
public class SecurityRetention {
    private final SessionRepository sessions;
    private final NonceRepository nonces;
    private final ChatRepository chat;

    public SecurityRetention(
            SessionRepository sessions, NonceRepository nonces, ChatRepository chat) {
        this.sessions = sessions;
        this.nonces = nonces;
        this.chat = chat;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void purgeExpiredCredentials() {
        Instant now = Instant.now();
        sessions.purgeExpired(now);
        nonces.purgeExpired(now);
    }

    @Scheduled(initialDelay = 3_600_000, fixedDelay = 3_600_000)
    public void purgeOldChat() {
        chat.purgeBefore(Instant.now().minus(30, ChronoUnit.DAYS));
    }
}
