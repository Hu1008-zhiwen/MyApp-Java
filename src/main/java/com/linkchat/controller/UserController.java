package com.linkchat.controller;

import com.linkchat.dto.SearchUserDto;
import com.linkchat.dto.UserDto;
import com.linkchat.service.AuthService;
import com.linkchat.service.PresenceService;
import com.linkchat.service.UserService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final AuthService authService;
    private final UserService userService;
    private final PresenceService presenceService;

    public UserController(AuthService authService, UserService userService, PresenceService presenceService) {
        this.authService = authService;
        this.userService = userService;
        this.presenceService = presenceService;
    }

    @GetMapping("/search")
    public List<SearchUserDto> search(@RequestParam("keyword") String keyword,
                                      @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        return userService.search(keyword, meId);
    }

    /** 当前在线用户列表 */
    @GetMapping("/online")
    public List<UserDto> online(@RequestHeader(value = "Authorization", required = false) String auth) {
        authService.requireUserId(auth);
        List<UserDto> result = new ArrayList<>();
        for (Long id : presenceService.onlineUserIds()) {
            UserDto user = userService.findByIdOrNull(id);
            if (user != null) {
                result.add(user);
            }
        }
        return result;
    }
}