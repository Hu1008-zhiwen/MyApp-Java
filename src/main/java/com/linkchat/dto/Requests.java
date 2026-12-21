package com.linkchat.dto;

import java.util.List;

/**
 * 前端 REST 请求体集中定义。
 */
public final class Requests {

    private Requests() {
    }

    public record Register(String username, String nickname, String password) {
    }

    public record Login(String username, String password) {
    }

    public record FriendRequest(Long userId) {
    }

    public record CreateGroup(String name, List<Long> memberIds) {
    }

    public record AddMembers(List<Long> userIds) {
    }
}