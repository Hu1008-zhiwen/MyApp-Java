package com.linkchat.dto;

import java.time.LocalDateTime;

public record MessageDto(Long id, String type, Long senderId, String senderNickname,
                         Long targetId, String content, LocalDateTime createdAt) {
}