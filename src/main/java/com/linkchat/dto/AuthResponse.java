package com.linkchat.dto;

public record AuthResponse(String token, UserDto user) {
}