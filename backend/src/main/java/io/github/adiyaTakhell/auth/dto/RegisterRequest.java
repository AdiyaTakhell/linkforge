package io.github.adiyaTakhell.auth.dto;

import io.github.adiyaTakhell.common.Utf8ByteSize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "Email must not be blank")
        @Email(message = "Email must be a valid email address")
        String email,

        @NotBlank(message = "Password must not be blank")
        @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters")
        @Utf8ByteSize(max = 72, message = "Password cannot exceed 72 UTF-8 bytes")
        String password
) {}
