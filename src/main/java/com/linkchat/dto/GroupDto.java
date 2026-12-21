package com.linkchat.dto;

import java.util.List;

public record GroupDto(Long id, String name, Long ownerId, List<UserDto> members) {
}