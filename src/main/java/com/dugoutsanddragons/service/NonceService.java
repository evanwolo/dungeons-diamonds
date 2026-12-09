package com.dugoutsanddragons.service;

import com.dugoutsanddragons.config.AppProperties;
import com.dugoutsanddragons.exception.InvalidNonceException;
import com.dugoutsanddragons.repository.NonceRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;

@Service
public class NonceService {
    private final NonceRepository nonceRepository;
    private final AppProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();

    public NonceService(NonceRepository nonceRepository, AppProperties properties) {
        this.nonceRepository = nonceRepository;
        this.properties = properties;
    }

    @Transactional
    public NonceIssue issue(String ipAddress, String userAgent) {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String nonce = HexFormat.of().formatHex(bytes);
        Instant expiresAt =
                Instant.now().plus(properties.registrationNonceTtlMinutes(), ChronoUnit.MINUTES);
        nonceRepository.insert(nonce, bounded(ipAddress, 64), bounded(userAgent, 512), expiresAt);
        return new NonceIssue(nonce, expiresAt);
    }

    @Transactional
    public void consume(String nonce, String ipAddress, String userAgent) {
        NonceRepository.NonceRecord record =
                nonceRepository.findForUpdate(nonce).orElseThrow(InvalidNonceException::new);
        if (!record.nonce().equals(nonce)
                || record.used()
                || !record.expiresAt().isAfter(Instant.now())
                || !record.ipAddress().equals(bounded(ipAddress, 64))
                || !record.userAgent().equals(bounded(userAgent, 512))) {
            throw new InvalidNonceException();
        }
        nonceRepository.markUsed(nonce);
    }

    private String bounded(String value, int maxLength) {
        return value == null ? "" : value.substring(0, Math.min(value.length(), maxLength));
    }

    public record NonceIssue(String nonce, Instant expiresAt) {}
}
