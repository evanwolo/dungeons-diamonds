package com.dugoutsanddragons.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dugoutsanddragons.config.AppProperties;
import com.dugoutsanddragons.exception.InvalidNonceException;
import com.dugoutsanddragons.repository.NonceRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

@ExtendWith(MockitoExtension.class)
class NonceServiceTest {
    @Mock private NonceRepository nonceRepository;
    private NonceService nonceService;

    @BeforeEach
    void setUp() {
        nonceService = new NonceService(nonceRepository, new AppProperties("DD_SESSION", 24, 10));
    }

    @Test
    void rejectsExpiredNonce() {
        when(nonceRepository.findForUpdate("n".repeat(64)))
                .thenReturn(
                        Optional.of(
                                new NonceRepository.NonceRecord(
                                        "n".repeat(64),
                                        "ip",
                                        "agent",
                                        Instant.now().minusSeconds(1),
                                        false)));

        assertThatThrownBy(() -> nonceService.consume("n".repeat(64), "ip", "agent"))
                .isInstanceOf(InvalidNonceException.class);
        verify(nonceRepository, never()).markUsed("n".repeat(64));
    }

    @Test
    void rejectsReplayedNonce() {
        when(nonceRepository.findForUpdate("n".repeat(64)))
                .thenReturn(
                        Optional.of(
                                new NonceRepository.NonceRecord(
                                        "n".repeat(64),
                                        "ip",
                                        "agent",
                                        Instant.now().plusSeconds(60),
                                        true)));

        assertThatThrownBy(() -> nonceService.consume("n".repeat(64), "ip", "agent"))
                .isInstanceOf(InvalidNonceException.class);
        verify(nonceRepository, never()).markUsed("n".repeat(64));
    }

    @Test
    void rejectsMismatchedBinding() {
        when(nonceRepository.findForUpdate("n".repeat(64)))
                .thenReturn(
                        Optional.of(
                                new NonceRepository.NonceRecord(
                                        "n".repeat(64),
                                        "ip",
                                        "agent",
                                        Instant.now().plusSeconds(60),
                                        false)));

        assertThatThrownBy(() -> nonceService.consume("n".repeat(64), "other-ip", "agent"))
                .isInstanceOf(InvalidNonceException.class);
        verify(nonceRepository, never()).markUsed("n".repeat(64));
    }

    @Test
    void consumesValidNonce() {
        when(nonceRepository.findForUpdate("n".repeat(64)))
                .thenReturn(
                        Optional.of(
                                new NonceRepository.NonceRecord(
                                        "n".repeat(64),
                                        "ip",
                                        "agent",
                                        Instant.now().plusSeconds(60),
                                        false)));

        nonceService.consume("n".repeat(64), "ip", "agent");

        verify(nonceRepository).markUsed("n".repeat(64));
    }

    @Test
    void rejectsUnknownNonce() {
        when(nonceRepository.findForUpdate("n".repeat(64))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> nonceService.consume("n".repeat(64), "ip", "agent"))
                .isInstanceOf(InvalidNonceException.class);
        verify(nonceRepository, never()).markUsed("n".repeat(64));
    }

    @Test
    void rejectsMismatchedUserAgent() {
        when(nonceRepository.findForUpdate("n".repeat(64)))
                .thenReturn(
                        Optional.of(
                                new NonceRepository.NonceRecord(
                                        "n".repeat(64),
                                        "ip",
                                        "agent",
                                        Instant.now().plusSeconds(60),
                                        false)));

        assertThatThrownBy(() -> nonceService.consume("n".repeat(64), "ip", "other-agent"))
                .isInstanceOf(InvalidNonceException.class);
        verify(nonceRepository, never()).markUsed("n".repeat(64));
    }
}
