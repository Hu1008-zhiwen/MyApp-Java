package com.linkchat.dto;

/**
 * 用户搜索结果。relation 取值：none / friend / pending_out（我已申请）/ pending_in（对方申请了我）
 */
public record SearchUserDto(Long id, String username, String nickname, String relation) {
}