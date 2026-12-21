package com.linkchat.service;

import com.linkchat.common.ApiException;
import com.linkchat.dto.FriendDto;
import com.linkchat.dto.FriendRequestDto;
import com.linkchat.dto.UserDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 好友关系服务。friendships 表中两人之间最多一条记录：
 * PENDING 表示申请中，ACCEPTED 表示已是好友，拒绝时直接删除记录（允许再次申请）。
 */
@Service
public class FriendService {

    private final JdbcTemplate jdbc;
    private final PresenceService presenceService;

    public FriendService(JdbcTemplate jdbc, PresenceService presenceService) {
        this.jdbc = jdbc;
        this.presenceService = presenceService;
    }

    public List<FriendDto> getFriends(Long meId) {
        return jdbc.query("""
                SELECT u.id, u.username, u.nickname
                FROM friendships f
                JOIN users u ON u.id = CASE WHEN f.requester_id = ? THEN f.addressee_id ELSE f.requester_id END
                WHERE f.status = 'ACCEPTED' AND (f.requester_id = ? OR f.addressee_id = ?)
                ORDER BY u.nickname, u.id
                """, (rs, i) -> {
            Long id = rs.getLong("id");
            return new FriendDto(id, rs.getString("username"), rs.getString("nickname"),
                    presenceService.isOnline(id));
        }, meId, meId, meId);
    }

    public List<FriendRequestDto> getPendingRequests(Long meId) {
        return jdbc.query("""
                SELECT f.id, f.created_at, u.id AS uid, u.username, u.nickname
                FROM friendships f
                JOIN users u ON u.id = f.requester_id
                WHERE f.addressee_id = ? AND f.status = 'PENDING'
                ORDER BY f.created_at DESC, f.id DESC
                """, (rs, i) -> new FriendRequestDto(
                rs.getLong("id"),
                new UserDto(rs.getLong("uid"), rs.getString("username"), rs.getString("nickname")),
                rs.getTimestamp("created_at").toLocalDateTime()
        ), meId);
    }

    /**
     * 发送好友申请。若对方此前已向我发过申请，则直接成为好友。
     *
     * @return "PENDING"（已发送申请）或 "ACCEPTED"（直接成为好友）
     */
    public String sendRequest(Long meId, Long targetId) {
        if (targetId == null) {
            throw ApiException.badRequest("参数错误");
        }
        if (targetId.equals(meId)) {
            throw ApiException.badRequest("不能添加自己为好友");
        }
        if (userExists(targetId) == false) {
            throw ApiException.notFound("用户不存在");
        }
        List<Object[]> rows = jdbc.query(
                "SELECT id, requester_id, status FROM friendships " +
                        "WHERE (requester_id = ? AND addressee_id = ?) OR (requester_id = ? AND addressee_id = ?)",
                (rs, i) -> new Object[]{rs.getLong("id"), rs.getLong("requester_id"), rs.getString("status")},
                meId, targetId, targetId, meId);
        if (!rows.isEmpty()) {
            Object[] row = rows.get(0);
            Long friendshipId = (Long) row[0];
            Long requesterId = (Long) row[1];
            String status = (String) row[2];
            if ("ACCEPTED".equals(status)) {
                throw ApiException.conflict("你们已经是好友了");
            }
            if ("PENDING".equals(status)) {
                if (requesterId.equals(meId)) {
                    throw ApiException.conflict("已发送过好友申请，请等待对方验证");
                }
                // 对方已向我发过申请 → 直接通过
                jdbc.update("UPDATE friendships SET status = 'ACCEPTED' WHERE id = ?", friendshipId);
                return "ACCEPTED";
            }
            // 历史遗留状态：重新以当前用户为申请人发起
            jdbc.update("UPDATE friendships SET requester_id = ?, addressee_id = ?, status = 'PENDING', " +
                    "created_at = CURRENT_TIMESTAMP WHERE id = ?", meId, targetId, friendshipId);
            return "PENDING";
        }
        jdbc.update("INSERT INTO friendships (requester_id, addressee_id, status) VALUES (?, ?, 'PENDING')",
                meId, targetId);
        return "PENDING";
    }

    /**
     * 通过好友申请。
     *
     * @return 申请发起人的用户 ID（用于推送通知）
     */
    public Long accept(Long meId, Long requestId) {
        List<Object[]> rows = jdbc.query(
                "SELECT requester_id, addressee_id, status FROM friendships WHERE id = ?",
                (rs, i) -> new Object[]{rs.getLong("requester_id"), rs.getLong("addressee_id"), rs.getString("status")},
                requestId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("申请不存在");
        }
        Object[] row = rows.get(0);
        Long requesterId = (Long) row[0];
        Long addresseeId = (Long) row[1];
        String status = (String) row[2];
        if (!addresseeId.equals(meId)) {
            throw new ApiException(403, "无权处理该申请");
        }
        if (!"PENDING".equals(status)) {
            throw ApiException.badRequest("该申请已处理");
        }
        jdbc.update("UPDATE friendships SET status = 'ACCEPTED' WHERE id = ?", requestId);
        return requesterId;
    }

    public void reject(Long meId, Long requestId) {
        List<Object[]> rows = jdbc.query(
                "SELECT addressee_id FROM friendships WHERE id = ?",
                (rs, i) -> new Object[]{rs.getLong("addressee_id")}, requestId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("申请不存在");
        }
        if (!((Long) rows.get(0)[0]).equals(meId)) {
            throw new ApiException(403, "无权处理该申请");
        }
        jdbc.update("DELETE FROM friendships WHERE id = ?", requestId);
    }

    public void deleteFriend(Long meId, Long friendId) {
        jdbc.update("DELETE FROM friendships WHERE status = 'ACCEPTED' AND " +
                        "((requester_id = ? AND addressee_id = ?) OR (requester_id = ? AND addressee_id = ?))",
                meId, friendId, friendId, meId);
    }

    public boolean areFriends(Long a, Long b) {
        if (a == null || b == null) {
            return false;
        }
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM friendships WHERE status = 'ACCEPTED' AND " +
                        "((requester_id = ? AND addressee_id = ?) OR (requester_id = ? AND addressee_id = ?))",
                Integer.class, a, b, b, a);
        return count != null && count > 0;
    }

    private boolean userExists(Long userId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, userId);
        return count != null && count > 0;
    }
}