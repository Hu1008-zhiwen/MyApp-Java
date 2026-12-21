package com.linkchat.service;

import com.linkchat.common.ApiException;
import com.linkchat.dto.GroupDto;
import com.linkchat.dto.UserDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class GroupService {

    private final JdbcTemplate jdbc;
    private final FriendService friendService;

    public GroupService(JdbcTemplate jdbc, FriendService friendService) {
        this.jdbc = jdbc;
        this.friendService = friendService;
    }

    public List<GroupDto> getGroups(Long meId) {
        List<Long> groupIds = jdbc.queryForList(
                "SELECT group_id FROM group_members WHERE user_id = ? ORDER BY group_id", Long.class, meId);
        List<GroupDto> result = new ArrayList<>();
        for (Long groupId : groupIds) {
            result.add(getGroup(groupId));
        }
        return result;
    }

    public GroupDto getGroup(Long groupId) {
        List<Object[]> rows = jdbc.query(
                "SELECT id, name, owner_id FROM chat_groups WHERE id = ?",
                (rs, i) -> new Object[]{rs.getLong("id"), rs.getString("name"), rs.getLong("owner_id")},
                groupId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("群聊不存在");
        }
        List<UserDto> members = jdbc.query("""
                SELECT u.id, u.username, u.nickname
                FROM group_members gm
                JOIN users u ON u.id = gm.user_id
                WHERE gm.group_id = ?
                ORDER BY gm.joined_at, u.id
                """, (rs, i) -> new UserDto(rs.getLong("id"), rs.getString("username"), rs.getString("nickname")),
                groupId);
        Object[] row = rows.get(0);
        return new GroupDto((Long) row[0], (String) row[1], (Long) row[2], members);
    }

    /**
     * 创建群聊：创建者自动入群，memberIds 中只保留创建者的好友。
     */
    @Transactional
    public GroupDto createGroup(Long ownerId, String name, List<Long> memberIds) {
        name = name == null ? "" : name.trim();
        if (name.isEmpty() || name.length() > 20) {
            throw ApiException.badRequest("群名称长度需为 1-20 个字符");
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        final String finalName = name;
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO chat_groups (name, owner_id) VALUES (?, ?)", new String[]{"id"});
            ps.setString(1, finalName);
            ps.setLong(2, ownerId);
            return ps;
        }, keyHolder);
        Long groupId = keyHolder.getKey().longValue();
        addMember(groupId, ownerId);
        if (memberIds != null) {
            Set<Long> unique = new LinkedHashSet<>(memberIds);
            for (Long userId : unique) {
                if (userId == null || userId.equals(ownerId)) {
                    continue;
                }
                if (friendService.areFriends(ownerId, userId)) {
                    addMember(groupId, userId);
                }
            }
        }
        return getGroup(groupId);
    }

    /**
     * 邀请好友入群：只有群成员可以邀请，且只能邀请自己的好友。
     */
    @Transactional
    public GroupDto addMembers(Long meId, Long groupId, List<Long> userIds) {
        requireMember(groupId, meId);
        if (userIds != null) {
            for (Long userId : new LinkedHashSet<>(userIds)) {
                if (userId == null || isMember(groupId, userId)) {
                    continue;
                }
                if (friendService.areFriends(meId, userId)) {
                    addMember(groupId, userId);
                }
            }
        }
        return getGroup(groupId);
    }

    /**
     * 退出群聊：群主退出时自动转让给最早加入的成员；最后一人退出则解散群聊。
     */
    @Transactional
    public void leaveGroup(Long meId, Long groupId) {
        requireMember(groupId, meId);
        jdbc.update("DELETE FROM group_members WHERE group_id = ? AND user_id = ?", groupId, meId);
        List<Long> remaining = jdbc.queryForList(
                "SELECT user_id FROM group_members WHERE group_id = ? ORDER BY joined_at, user_id",
                Long.class, groupId);
        if (remaining.isEmpty()) {
            jdbc.update("DELETE FROM messages WHERE msg_type = 'GROUP' AND target_id = ?", groupId);
            jdbc.update("DELETE FROM chat_groups WHERE id = ?", groupId);
            return;
        }
        Long ownerId = jdbc.queryForObject("SELECT owner_id FROM chat_groups WHERE id = ?", Long.class, groupId);
        if (ownerId != null && ownerId.equals(meId)) {
            jdbc.update("UPDATE chat_groups SET owner_id = ? WHERE id = ?", remaining.get(0), groupId);
        }
    }

    public boolean isMember(Long groupId, Long userId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM group_members WHERE group_id = ? AND user_id = ?",
                Integer.class, groupId, userId);
        return count != null && count > 0;
    }

    public void requireMember(Long groupId, Long userId) {
        if (!isMember(groupId, userId)) {
            throw new ApiException(403, "你不在该群聊中");
        }
    }

    public List<Long> getMemberIds(Long groupId) {
        return jdbc.queryForList("SELECT user_id FROM group_members WHERE group_id = ?", Long.class, groupId);
    }

    private void addMember(Long groupId, Long userId) {
        jdbc.update("INSERT INTO group_members (group_id, user_id) VALUES (?, ?)", groupId, userId);
    }
}