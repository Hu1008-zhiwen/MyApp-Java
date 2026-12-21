package com.linkchat.dto;

import java.time.LocalDateTime;

public record FriendRequestDto(Long id, UserDto from, LocalDateTime createdAt) {
}