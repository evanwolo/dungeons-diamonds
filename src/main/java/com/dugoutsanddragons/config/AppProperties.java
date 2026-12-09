package com.dugoutsanddragons.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "dugouts")
public record AppProperties(
        String sessionCookieName, int sessionTtlHours, int registrationNonceTtlMinutes) {}
