package io.github.adiyaTakhell.dashboard.dto;

import io.github.adiyaTakhell.user.Role;
import jakarta.validation.constraints.NotNull;

public record UpdateUserRoleRequest(
        @NotNull(message = "Role must not be null")
        Role role
) {}
