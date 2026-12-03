package com.dugoutsanddragons.dto;

public record WsEnvelope<T>(String type, T payload) {
}
