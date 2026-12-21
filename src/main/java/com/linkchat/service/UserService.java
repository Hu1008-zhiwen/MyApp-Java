package com.linkchat.service;

import com.linkchat.common.ApiException;
import com.linkchat.dto.SearchUserDto;
import com.linkchat.dto.UserDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserService {

    private final JdbcTemplate jdbc;

    public UserService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UserDto findById(Long id) {
        UserDto user = findByIdOrNull(id);
        if (user == null) {
            throw ApiException.notFound("用户不存在");
        }
        return user;
    }

    public UserDto findByIdOrNull(Long id) {
        if (id == null) {
            return null;
        }
        List<UserDto> list = jdbc.query(
                "SELECT id, username, nickname FROM users WHERE id = ?",
                (rs, i) -> new UserDto(rs.getLong("id"), rs.getString("username"), rs.getString("nickname")),
                id);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<SearchUserDto> search(String keyword, Long meId) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return List.of();
        }
        // 用 '!' 作为 LIKE 转义符，避免反斜杠转义在不同数据库中含义不一致
        String escaped = keyword.trim()
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        String like = "%" + escaped + "%";
        return jdbc.query(
                "SELECT id, username, nickname FROM users " +
                        "WHERE id <> ? AND (username LIKE ? ESCAPE '!' OR nickname LIKE ? ESCAPE '!') " +
                        "ORDER BY id LIMIT 20",
                (rs, i) -> {
                    Long id = rs.getLong("id");
                    return new SearchUserDto(id, rs.getString("username"), rs.getString("nickname"),
                            relationOf(meId, id));
                }, meId, like, like);
    }

    private String relationOf(Long meId, Long otherId) {
        List<Object[]> rows = jdbc.query(
                "SELECT requester_id, status FROM friendships " +
                        "WHERE (requester_id = ? AND addressee_id = ?) OR (requester_id = ? AND addressee_id = ?)",
                (rs, i) -> new Object[]{rs.getLong("requester_id"), rs.getString("status")},
                meId, otherId, otherId, meId);
        for (Object[] row : rows) {
            Long requesterId = (Long) row[0];
            String status = (String) row[1];
            if ("ACCEPTED".equals(status)) {
                return "friend";
            }
            if ("PENDING".equals(status)) {
                return meId.equals(requesterId) ? "pending_out" : "pending_in";
            }
        }
        return "none";
    }
}