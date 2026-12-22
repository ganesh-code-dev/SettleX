package com.settlex.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** Request and response payloads for /api/users. */
public final class UserDtos {

    private UserDtos() {
    }

    public record UserResponse(
            Long id,
            String name,
            String email,
            String role,
            String currency,
            Instant createdAt) {
    }

    public record UpdateProfileRequest(
            @NotBlank @Size(min = 2, max = 100) String name,
            @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter upper-case ISO code such as INR")
            String currency) {
    }
}
