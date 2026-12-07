package io.github.adiyaTakhell.auth.dto;

import io.github.adiyaTakhell.common.Utf8ByteSize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "Email must not be blank")
        String email,

        @NotBlank(message = "Password must not be blank")
        @Size(max = 72, message = "Password cannot be longer than 72 bytes")
        @Utf8ByteSize(max = 72, message = "Password cannot be longer than 72 bytes")
        String password
) {}
