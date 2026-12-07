package io.github.adiyaTakhell.auth.dto;

public record CurrentUserResponse(
        String email,
        String role
) {}
