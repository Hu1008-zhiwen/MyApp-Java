package com.linkchat.controller;

import com.linkchat.common.ApiException;
import com.linkchat.dto.MessageDto;
import com.linkchat.service.AuthService;
import com.linkchat.service.FriendService;
import com.linkchat.service.MessageService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/messages")
public class MessageController {

    private final AuthService authService;
    private final MessageService messageService;
    private final FriendService friendService;

    public MessageController(AuthService authService, MessageService messageService, FriendService friendService) {
        this.authService = authService;
        this.messageService = messageService;
        this.friendService = friendService;
    }

    /** 查询历史消息：type=PRIVATE&targetId=好友ID 或 type=GROUP&targetId=群ID */
    @GetMapping
    public List<MessageDto> history(@RequestParam("type") String type,
                                    @RequestParam("targetId") Long targetId,
                                    @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        if ("PRIVATE".equalsIgnoreCase(type) && !friendService.areFriends(meId, targetId)) {
            throw new ApiException(403, "对方不是你的好友");
        }
        return messageService.history(type, meId, targetId);
    }
}