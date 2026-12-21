package com.linkchat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 在线状态与 WebSocket 会话管理。
 * 同一个用户可以在多个标签页/设备同时在线（userId -> sessionId -> session）。
 */
@Service
public class PresenceService {

    private static final Logger log = LoggerFactory.getLogger(PresenceService.class);

    private final ObjectMapper objectMapper;
    /** userId -> (sessionId -> 线程安全的 WebSocket 会话) */
    private final Map<Long, Map<String, WebSocketSession>> sessions = new ConcurrentHashMap<>();

    public PresenceService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void register(Long userId, WebSocketSession session) {
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(session, 10_000, 512 * 1024);
        sessions.computeIfAbsent(userId, k -> new ConcurrentHashMap<>()).put(session.getId(), safeSession);
        log.info("用户 {} 上线，当前在线人数：{}", userId, onlineUserIds().size());
    }

    public void unregister(Long userId, String sessionId) {
        Map<String, WebSocketSession> map = sessions.get(userId);
        if (map != null) {
            map.remove(sessionId);
            if (map.isEmpty()) {
                sessions.remove(userId);
                log.info("用户 {} 下线，当前在线人数：{}", userId, onlineUserIds().size());
            }
        }
    }

    public boolean isOnline(Long userId) {
        Map<String, WebSocketSession> map = sessions.get(userId);
        return map != null && !map.isEmpty();
    }

    public List<Long> onlineUserIds() {
        List<Long> ids = new ArrayList<>();
        sessions.forEach((userId, map) -> {
            if (!map.isEmpty()) {
                ids.add(userId);
            }
        });
        Collections.sort(ids);
        return ids;
    }

    /** 向指定用户的所有在线会话推送 JSON 消息 */
    public void sendToUser(Long userId, Object payload) {
        Map<String, WebSocketSession> map = sessions.get(userId);
        if (map == null || map.isEmpty()) {
            return;
        }
        String json = toJson(payload);
        for (WebSocketSession session : map.values()) {
            sendRaw(session, json);
        }
    }

    /** 向指定用户推送消息，但排除某一个会话（用于多端同步时跳过当前会话） */
    public void sendToUserExcept(Long userId, String exceptSessionId, Object payload) {
        Map<String, WebSocketSession> map = sessions.get(userId);
        if (map == null || map.isEmpty()) {
            return;
        }
        String json = toJson(payload);
        map.forEach((sessionId, session) -> {
            if (!sessionId.equals(exceptSessionId)) {
                sendRaw(session, json);
            }
        });
    }

    public void sendToUsers(Collection<Long> userIds, Object payload) {
        for (Long userId : new HashSet<>(userIds)) {
            sendToUser(userId, payload);
        }
    }

    /** 向某个用户的指定会话推送消息 */
    public void sendToSession(Long userId, String sessionId, Object payload) {
        Map<String, WebSocketSession> map = sessions.get(userId);
        if (map == null) {
            return;
        }
        WebSocketSession session = map.get(sessionId);
        if (session != null) {
            sendRaw(session, toJson(payload));
        }
    }

    public void broadcast(Object payload) {
        String json = toJson(payload);
        for (Map<String, WebSocketSession> map : sessions.values()) {
            for (WebSocketSession session : map.values()) {
                sendRaw(session, json);
            }
        }
    }

    /** 把所有在线用户的 ID 列表广播给所有人 */
    public void broadcastPresence() {
        broadcast(Map.of("type", "presence", "online", onlineUserIds()));
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private void sendRaw(WebSocketSession session, String json) {
        try {
            if (session.isOpen()) {
                session.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            log.debug("发送 WebSocket 消息失败: {}", e.getMessage());
        }
    }
}