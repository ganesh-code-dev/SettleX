package com.settlex.service;

import com.settlex.dto.AuthDtos;
import com.settlex.entity.Role;
import com.settlex.entity.User;
import com.settlex.exception.ConflictException;
import com.settlex.exception.UnauthorizedException;
import com.settlex.mapper.UserMapper;
import com.settlex.repository.UserRepository;
import com.settlex.security.JwtService;
import com.settlex.security.SecurityUser;
import com.settlex.security.TokenBlacklistService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;

/**
 * Registration, login and logout.
 *
 * <p>Passwords are stored only as BCrypt hashes. Login errors use one generic message
 * so the API does not reveal whether an email exists.</p>
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenBlacklistService tokenBlacklistService;

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       TokenBlacklistService tokenBlacklistService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.tokenBlacklistService = tokenBlacklistService;
    }

    @Transactional
    public AuthDtos.AuthResponse register(AuthDtos.RegisterRequest request) {
        String email = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("An account with this email already exists");
        }
        User user = new User();
        user.setName(request.name().trim());
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(Role.USER);
        user.setCurrency("INR");
        userRepository.saveAndFlush(user);
        return issueToken(user);
    }

    @Transactional(readOnly = true)
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request) {
        String email = normalizeEmail(request.email());
        User user = userRepository.findByEmailIgnoreCase(email).orElse(null);
        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password");
        }
        return issueToken(user);
    }

    public void logout(String jti, Instant tokenExpiresAt) {
        tokenBlacklistService.blacklist(jti, tokenExpiresAt);
    }

    private AuthDtos.AuthResponse issueToken(User user) {
        JwtService.IssuedToken issued = jwtService.issue(SecurityUser.from(user));
        return new AuthDtos.AuthResponse(issued.token(), "Bearer", issued.expiresInSeconds(),
                UserMapper.toResponse(user));
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
