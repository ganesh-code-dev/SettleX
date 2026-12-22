package com.settlex.service;

import com.settlex.dto.UserDtos;
import com.settlex.entity.User;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.mapper.UserMapper;
import com.settlex.repository.GroupMemberRepository;
import com.settlex.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/** Profile read and update use cases. */
@Service
public class UserService {

    private final UserRepository userRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final CacheInvalidationService cacheInvalidationService;

    public UserService(UserRepository userRepository,
                       GroupMemberRepository groupMemberRepository,
                       CacheInvalidationService cacheInvalidationService) {
        this.userRepository = userRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.cacheInvalidationService = cacheInvalidationService;
    }

    @Transactional(readOnly = true)
    public User requireUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    @Transactional(readOnly = true)
    public UserDtos.UserResponse getProfile(Long userId) {
        return UserMapper.toResponse(requireUser(userId));
    }

    @Transactional
    public UserDtos.UserResponse updateProfile(Long userId, UserDtos.UpdateProfileRequest request) {
        User user = requireUser(userId);
        user.setName(request.name().trim());
        if (request.currency() != null) {
            user.setCurrency(request.currency().toUpperCase(Locale.ROOT));
        }
        userRepository.saveAndFlush(user);

        // Cached balance and dashboard DTOs contain user names, so evict affected groups.
        for (Long groupId : groupMemberRepository.findGroupIdsByUserId(userId)) {
            cacheInvalidationService.evictGroupAfterCommit(groupId);
        }
        cacheInvalidationService.evictDashboardAfterCommit(userId);
        return UserMapper.toResponse(user);
    }
}
