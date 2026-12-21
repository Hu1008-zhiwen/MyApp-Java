package com.linkchat.controller;

import com.linkchat.dto.AuthResponse;
import com.linkchat.dto.Requests;
import com.linkchat.dto.UserDto;
import com.linkchat.service.AuthService;
import com.linkchat.service.UserService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserService userService;

    public AuthController(AuthService authService, UserService userService) {
        this.authService = authService;
        this.userService = userService;
    }

    @PostMapping("/register")
    public AuthResponse register(@RequestBody Requests.Register req) {
        return authService.register(req.username(), req.nickname(), req.password());
    }

    @PostMapping("/login")
    public AuthResponse login(@RequestBody Requests.Login req) {
        return authService.login(req.username(), req.password());
    }

    @PostMapping("/logout")
    public void logout(@RequestHeader(value = "Authorization", required = false) String auth) {
        authService.logout(auth);
    }

    @GetMapping("/me")
    public UserDto me(@RequestHeader(value = "Authorization", required = false) String auth) {
        return userService.findById(authService.requireUserId(auth));
    }
}