package com.dugoutsanddragons.config;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * Resolves the client IP address, honoring {@code X-Forwarded-For} only when the
 * immediate peer is an explicitly configured trusted proxy.
 */
@Component
public class ClientIpResolver {
    private final List<CidrBlock> trustedProxies;

    public ClientIpResolver(@Value("${dugouts.trusted-proxies:}") String trustedProxies) {
        this.trustedProxies = parseTrustedProxies(trustedProxies);
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (trustedProxies.isEmpty() || !isTrusted(remoteAddr)) {
            return remoteAddr;
        }
        List<String> hops = forwardedHops(request);
        for (int i = hops.size() - 1; i >= 0; i--) {
            String hop = hops.get(i);
            if (!isValidIpLiteral(hop)) {
                return remoteAddr;
            }
            if (!isTrusted(hop)) {
                return hop;
            }
        }
        return remoteAddr;
    }

    private boolean isTrusted(String ip) {
        byte[] address = parseIpBytes(ip);
        if (address == null) {
            return false;
        }
        for (CidrBlock block : trustedProxies) {
            if (block.matches(address)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> forwardedHops(HttpServletRequest request) {
        List<String> hops = new ArrayList<>();
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        if (headers == null) {
            return hops;
        }
        while (headers.hasMoreElements()) {
            String header = headers.nextElement();
            for (String part : header.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    hops.add(trimmed);
                }
            }
        }
        return hops;
    }

    private static List<CidrBlock> parseTrustedProxies(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<CidrBlock> blocks = new ArrayList<>();
        for (String entry : raw.split(",")) {
            String trimmed = entry.trim();
            if (!trimmed.isEmpty()) {
                blocks.add(CidrBlock.parse(trimmed));
            }
        }
        return List.copyOf(blocks);
    }

    private static boolean isValidIpLiteral(String candidate) {
        return candidate != null
                && candidate.length() <= 45
                && candidate.matches("[0-9A-Fa-f.:]+")
                && parseIpBytes(candidate) != null;
    }

    private static byte[] parseIpBytes(String ip) {
        if (ip == null || ip.isBlank()) {
            return null;
        }
        String normalized = ip.strip();
        if (!normalized.matches("[0-9A-Fa-f.:]+")) {
            return null;
        }
        try {
            return InetAddress.getByName(normalized).getAddress();
        } catch (UnknownHostException invalid) {
            return null;
        }
    }

    private record CidrBlock(byte[] network, int prefixBits) {
        static CidrBlock parse(String spec) {
            int slash = spec.indexOf('/');
            String ipPart = slash >= 0 ? spec.substring(0, slash) : spec;
            byte[] address = parseIpBytes(ipPart);
            if (address == null) {
                throw new IllegalArgumentException("Invalid trusted proxy IP: " + spec);
            }
            int maxBits = address.length * 8;
            int prefix = maxBits;
            if (slash >= 0) {
                try {
                    prefix = Integer.parseInt(spec.substring(slash + 1));
                } catch (NumberFormatException invalid) {
                    throw new IllegalArgumentException(
                            "Invalid trusted proxy CIDR: " + spec, invalid);
                }
                if (prefix < 0 || prefix > maxBits) {
                    throw new IllegalArgumentException(
                            "Invalid trusted proxy prefix length: " + spec);
                }
            }
            return new CidrBlock(address, prefix);
        }

        boolean matches(byte[] candidate) {
            if (candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefixBits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candidate[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefixBits % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = 0xFF << (8 - remainingBits);
            return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
