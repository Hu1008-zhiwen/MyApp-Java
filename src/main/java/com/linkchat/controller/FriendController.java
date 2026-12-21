package com.linkchat.controller;

import com.linkchat.dto.FriendDto;
import com.linkchat.dto.FriendRequestDto;
import com.linkchat.dto.Requests;
import com.linkchat.dto.UserDto;
import com.linkchat.service.AuthService;
import com.linkchat.service.FriendService;
import com.linkchat.service.PresenceService;
import com.linkchat.service.UserService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/friends")
public class FriendController {

    private final AuthService authService;
    private final FriendService friendService;
    private final UserService userService;
    private final PresenceService presenceService;

    public FriendController(AuthService authService, FriendService friendService,
                            UserService userService, PresenceService presenceService) {
        this.authService = authService;
        this.friendService = friendService;
        this.userService = userService;
        this.presenceService = presenceService;
    }

    @GetMapping
    public List<FriendDto> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        return friendService.getFriends(authService.requireUserId(auth));
    }

    @GetMapping("/requests")
    public List<FriendRequestDto> listRequests(@RequestHeader(value = "Authorization", required = false) String auth) {
        return friendService.getPendingRequests(authService.requireUserId(auth));
    }

    @PostMapping("/requests")
    public Map<String, Object> sendRequest(@RequestBody Requests.FriendRequest req,
                                           @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        Long targetId = req.userId();
        UserDto me = userService.findById(meId);
        String status = friendService.sendRequest(meId, targetId);
        if ("ACCEPTED".equals(status)) {
            // 对方此前已向我发过申请，现在直接成为好友：通知双方
            presenceService.sendToUser(targetId, Map.of("type", "friend_accepted", "by", me));
            UserDto target = userService.findById(targetId);
            presenceService.sendToUser(meId, Map.of("type", "friend_accepted", "by", target));
        } else {
            presenceService.sendToUser(targetId, Map.of("type", "friend_request", "from", me));
        }
        return Map.of("status", status);
    }

    @PostMapping("/requests/{id}/accept")
    public void accept(@PathVariable("id") Long id,
                       @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        Long requesterId = friendService.accept(meId, id);
        UserDto me = userService.findById(meId);
        presenceService.sendToUser(requesterId, Map.of("type", "friend_accepted", "by", me));
        presenceService.sendToUser(meId, Map.of("type", "friends_changed"));
    }

    @PostMapping("/requests/{id}/reject")
    public void reject(@PathVariable("id") Long id,
                       @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        friendService.reject(meId, id);
        presenceService.sendToUser(meId, Map.of("type", "friends_changed"));
    }

    @DeleteMapping("/{userId}")
    public void delete(@PathVariable("userId") Long userId,
                       @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        friendService.deleteFriend(meId, userId);
        presenceService.sendToUser(userId, Map.of("type", "friends_changed"));
        presenceService.sendToUser(meId, Map.of("type", "friends_changed"));
    }
}