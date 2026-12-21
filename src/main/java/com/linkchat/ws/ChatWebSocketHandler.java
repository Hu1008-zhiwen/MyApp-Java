package com.linkchat.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linkchat.common.ApiException;
import com.linkchat.dto.MessageDto;
import com.linkchat.service.FriendService;
import com.linkchat.service.GroupService;
import com.linkchat.service.MessageService;
import com.linkchat.service.PresenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * WebSocket 消息处理器。
 * 客户端 → 服务端：{ "action": "private", "to": 2, "content": "hi", "tempId": "..." }
 *                  { "action": "group", "groupId": 3, "content": "hi", "tempId": "..." }
 *                  { "action": "ping" }
 * 服务端 → 客户端：{ "type": "message", "message": {...} }  新消息推送
 *                  { "type": "ack", "tempId": "...", "message": {...} }  发送成功回执
 *                  { "type": "presence", "online": [1, 2] }  在线列表变化
 *                  { "type": "error", "message": "...", "tempId": "..." }
 */
@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketHandler.class);

    private final ObjectMapper objectMapper;
    private final PresenceService presenceService;
    private final MessageService messageService;
    private final FriendService friendService;
    private final GroupService groupService;

    public ChatWebSocketHandler(ObjectMapper objectMapper, PresenceService presenceService,
                                MessageService messageService, FriendService friendService,
                                GroupService groupService) {
        this.objectMapper = objectMapper;
        this.presenceService = presenceService;
        this.messageService = messageService;
        this.friendService = friendService;
        this.groupService = groupService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Long userId = userId(session);
        if (userId == null) {
            closeQuietly(session);
            return;
        }
        presenceService.register(userId, session);
        presenceService.broadcastPresence();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Long userId = userId(session);
        if (userId == null) {
            return;
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(message.getPayload());
        } catch (Exception e) {
            sendJson(userId, session, errorPayload("消息格式错误", null));
            return;
        }
        String action = node.path("action").asText("");
        JsonNode tempNode = node.get("tempId");
        String tempId = (tempNode == null || tempNode.isNull()) ? null : tempNode.asText();
        try {
            switch (action) {
                case "private" -> handlePrivate(userId, session, node, tempId);
                case "group" -> handleGroup(userId, session, node, tempId);
                case "ping" -> sendJson(userId, session, Map.of("type", "pong"));
                default -> sendJson(userId, session, errorPayload("未知的操作类型", tempId));
            }
        } catch (ApiException e) {
            sendJson(userId, session, errorPayload(e.getMessage(), tempId));
        } catch (Exception e) {
            log.error("处理 WebSocket 消息失败", e);
            sendJson(userId, session, errorPayload("消息发送失败，请稍后重试", tempId));
        }
    }

    private void handlePrivate(Long userId, WebSocketSession session, JsonNode node, String tempId) {
        long to = node.path("to").asLong(-1);
        String content = node.path("content").asText("");
        if (to <= 0) {
            throw ApiException.badRequest("缺少接收人");
        }
        if (!friendService.areFriends(userId, to)) {
            throw new ApiException(403, "对方不是你的好友，无法发送消息");
        }
        MessageDto dto = messageService.save("PRIVATE", userId, to, content);
        Map<String, Object> payload = messagePayload(dto);
        // 推送给接收方的所有在线会话
        presenceService.sendToUser(to, payload);
        // 同步给发送者的其它标签页/设备（当前会话只回 ack）
        presenceService.sendToUserExcept(userId, session.getId(), payload);
        sendJson(userId, session, ackPayload(dto, tempId));
    }

    private void handleGroup(Long userId, WebSocketSession session, JsonNode node, String tempId) {
        long groupId = node.path("groupId").asLong(-1);
        String content = node.path("content").asText("");
        if (groupId <= 0) {
            throw ApiException.badRequest("缺少群聊 ID");
        }
        groupService.requireMember(groupId, userId);
        MessageDto dto = messageService.save("GROUP", userId, groupId, content);
        Map<String, Object> payload = messagePayload(dto);
        List<Long> memberIds = groupService.getMemberIds(groupId);
        for (Long memberId : memberIds) {
            if (memberId.equals(userId)) {
                presenceService.sendToUserExcept(memberId, session.getId(), payload);
            } else {
                presenceService.sendToUser(memberId, payload);
            }
        }
        sendJson(userId, session, ackPayload(dto, tempId));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long userId = userId(session);
        if (userId != null) {
            presenceService.unregister(userId, session.getId());
            presenceService.broadcastPresence();
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WebSocket 传输异常: {}", exception.getMessage());
        Long userId = userId(session);
        if (userId != null) {
            presenceService.unregister(userId, session.getId());
        }
        closeQuietly(session);
    }

    private Long userId(WebSocketSession session) {
        Object value = session.getAttributes().get("userId");
        return value instanceof Long l ? l : null;
    }

    private void closeQuietly(WebSocketSession session) {
        try {
            session.close(CloseStatus.POLICY_VIOLATION);
        } catch (Exception ignored) {
            // ignore
        }
    }

    private Map<String, Object> messagePayload(MessageDto dto) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "message");
        payload.put("message", dto);
        return payload;
    }

    private Map<String, Object> ackPayload(MessageDto dto, String tempId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "ack");
        payload.put("tempId", tempId);
        payload.put("message", dto);
        return payload;
    }

    private Map<String, Object> errorPayload(String message, String tempId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "error");
        payload.put("message", message);
        payload.put("tempId", tempId);
        return payload;
    }

    /** 所有下行消息统一通过 PresenceService 中包装过的线程安全会话发送 */
    private void sendJson(Long userId, WebSocketSession session, Object payload) {
        presenceService.sendToSession(userId, session.getId(), payload);
    }
}