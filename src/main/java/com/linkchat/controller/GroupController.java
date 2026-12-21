package com.linkchat.controller;

import com.linkchat.dto.GroupDto;
import com.linkchat.dto.Requests;
import com.linkchat.dto.UserDto;
import com.linkchat.service.AuthService;
import com.linkchat.service.GroupService;
import com.linkchat.service.PresenceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/groups")
public class GroupController {

    private final AuthService authService;
    private final GroupService groupService;
    private final PresenceService presenceService;

    public GroupController(AuthService authService, GroupService groupService, PresenceService presenceService) {
        this.authService = authService;
        this.groupService = groupService;
        this.presenceService = presenceService;
    }

    @GetMapping
    public List<GroupDto> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        return groupService.getGroups(authService.requireUserId(auth));
    }

    @GetMapping("/{id}")
    public GroupDto get(@PathVariable("id") Long id,
                        @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        groupService.requireMember(id, meId);
        return groupService.getGroup(id);
    }

    @PostMapping
    public GroupDto create(@RequestBody Requests.CreateGroup req,
                           @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        GroupDto group = groupService.createGroup(meId, req.name(), req.memberIds());
        List<Long> memberIds = group.members().stream().map(UserDto::id).toList();
        presenceService.sendToUsers(memberIds, Map.of("type", "groups_changed"));
        return group;
    }

    @PostMapping("/{id}/members")
    public GroupDto addMembers(@PathVariable("id") Long id, @RequestBody Requests.AddMembers req,
                               @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        groupService.requireMember(id, meId);
        Set<Long> beforeIds = groupService.getGroup(id).members().stream()
                .map(UserDto::id).collect(Collectors.toSet());
        GroupDto after = groupService.addMembers(meId, id, req.userIds());
        if (after.members().size() > beforeIds.size()) {
            List<Long> memberIds = after.members().stream().map(UserDto::id).toList();
            presenceService.sendToUsers(memberIds, Map.of("type", "groups_changed"));
        }
        return after;
    }

    @PostMapping("/{id}/leave")
    public void leave(@PathVariable("id") Long id,
                      @RequestHeader(value = "Authorization", required = false) String auth) {
        Long meId = authService.requireUserId(auth);
        List<Long> memberIds = groupService.getMemberIds(id);
        groupService.leaveGroup(meId, id);
        presenceService.sendToUsers(memberIds, Map.of("type", "groups_changed"));
    }
}