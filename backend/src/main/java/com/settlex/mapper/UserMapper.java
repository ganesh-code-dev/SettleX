package com.settlex.mapper;

import com.settlex.dto.UserDtos;
import com.settlex.entity.User;

/** Maps user entities to API DTOs. Entities are never returned by controllers. */
public final class UserMapper {

    private UserMapper() {
    }

    public static UserDtos.UserResponse toResponse(User user) {
        return new UserDtos.UserResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole().name(),
                user.getCurrency(),
                user.getCreatedAt());
    }
}
