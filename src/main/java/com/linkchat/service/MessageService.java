package com.linkchat.service;

import com.linkchat.common.ApiException;
import com.linkchat.dto.MessageDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.util.List;

/**
 * 消息服务：消息持久化与历史记录查询。
 */
@Service
public class MessageService {

    public static final int MAX_CONTENT_LENGTH = 2000;
    private static final int HISTORY_LIMIT = 200;

    private static final RowMapper<MessageDto> MESSAGE_MAPPER = (rs, i) -> new MessageDto(
            rs.getLong("id"),
            rs.getString("msg_type"),
            rs.getLong("sender_id"),
            rs.getString("nickname"),
            rs.getLong("target_id"),
            rs.getString("content"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private final JdbcTemplate jdbc;
    private final GroupService groupService;

    public MessageService(JdbcTemplate jdbc, GroupService groupService) {
        this.jdbc = jdbc;
        this.groupService = groupService;
    }

    public MessageDto save(String type, Long senderId, Long targetId, String content) {
        if (content == null || content.trim().isEmpty()) {
            throw ApiException.badRequest("消息内容不能为空");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw ApiException.badRequest("消息内容过长（最多 " + MAX_CONTENT_LENGTH + " 字）");
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO messages (msg_type, sender_id, target_id, content) VALUES (?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, type);
            ps.setLong(2, senderId);
            ps.setLong(3, targetId);
            ps.setString(4, content);
            return ps;
        }, keyHolder);
        Long id = keyHolder.getKey().longValue();
        return findById(id);
    }

    public MessageDto findById(Long id) {
        List<MessageDto> list = jdbc.query("""
                SELECT m.id, m.msg_type, m.sender_id, m.target_id, m.content, m.created_at, u.nickname
                FROM messages m
                JOIN users u ON u.id = m.sender_id
                WHERE m.id = ?
                """, MESSAGE_MAPPER, id);
        if (list.isEmpty()) {
            throw ApiException.notFound("消息不存在");
        }
        return list.get(0);
    }

    /**
     * 查询最近 200 条历史消息（按时间正序返回）。
     */
    public List<MessageDto> history(String type, Long meId, Long targetId) {
        if ("PRIVATE".equalsIgnoreCase(type)) {
            return jdbc.query("""
                    SELECT * FROM (
                        SELECT m.id, m.msg_type, m.sender_id, m.target_id, m.content, m.created_at, u.nickname
                        FROM messages m
                        JOIN users u ON u.id = m.sender_id
                        WHERE m.msg_type = 'PRIVATE'
                          AND ((m.sender_id = ? AND m.target_id = ?) OR (m.sender_id = ? AND m.target_id = ?))
                        ORDER BY m.id DESC
                        LIMIT ?
                    ) t ORDER BY t.id ASC
                    """, MESSAGE_MAPPER, meId, targetId, targetId, meId, HISTORY_LIMIT);
        }
        if ("GROUP".equalsIgnoreCase(type)) {
            groupService.requireMember(targetId, meId);
            return jdbc.query("""
                    SELECT * FROM (
                        SELECT m.id, m.msg_type, m.sender_id, m.target_id, m.content, m.created_at, u.nickname
                        FROM messages m
                        JOIN users u ON u.id = m.sender_id
                        WHERE m.msg_type = 'GROUP' AND m.target_id = ?
                        ORDER BY m.id DESC
                        LIMIT ?
                    ) t ORDER BY t.id ASC
                    """, MESSAGE_MAPPER, targetId, HISTORY_LIMIT);
        }
        throw ApiException.badRequest("未知的消息类型");
    }
}