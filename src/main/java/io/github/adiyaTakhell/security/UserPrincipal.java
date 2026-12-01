package io.github.adiyaTakhell.security;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

public class UserPrincipal implements UserDetails {

    private final Long id;
    private final String email;
    @JsonIgnore
    private final String password;
    private final Role role;
    private final Collection<? extends GrantedAuthority> authorities;

    public UserPrincipal(Long id, String email, String password, Role role) {
        this.id = id;
        this.email = email;
        this.password = password;
        this.role = role;
        this.authorities = role != null
                ? List.of(new SimpleGrantedAuthority("ROLE_" + role.name()))
                : List.of();
    }

    public UserPrincipal(Long id, String email, Role role) {
        this(id, email, null, role);
    }

    public UserPrincipal(User user) {
        this(
                Objects.requireNonNull(user, "user must not be null").getId(),
                user.getEmail(),
                user.getPasswordHash(),
                user.getRole()
        );
    }

    public static UserPrincipal create(User user) {
        return new UserPrincipal(user);
    }

    public static UserPrincipal create(Long id, String email, Role role) {
        return new UserPrincipal(id, email, null, role);
    }

    public User toUser() {
        if (id == null) {
            return null;
        }
        return User.fromPrincipal(this.id, this.email, this.role);
    }

    public Long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public Role getRole() {
        return role;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserPrincipal that)) return false;
        return email != null && email.equalsIgnoreCase(that.email);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(email == null ? null : email.toLowerCase());
    }
}
