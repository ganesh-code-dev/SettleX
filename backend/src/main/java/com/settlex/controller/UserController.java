package com.settlex.controller;

import com.settlex.dto.UserDtos;
import com.settlex.security.SecurityUser;
import com.settlex.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@Tag(name = "Users", description = "Current user profile")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    @Operation(summary = "Get the profile of the authenticated user")
    public UserDtos.UserResponse getProfile(@AuthenticationPrincipal SecurityUser user) {
        return userService.getProfile(user.getId());
    }

    @PutMapping("/me")
    @Operation(summary = "Update name and preferred currency of the authenticated user")
    public UserDtos.UserResponse updateProfile(@AuthenticationPrincipal SecurityUser user,
                                               @Valid @RequestBody UserDtos.UpdateProfileRequest request) {
        return userService.updateProfile(user.getId(), request);
    }
}
