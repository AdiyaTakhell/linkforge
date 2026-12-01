package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

@Entity
@Table(
        name = "short_links",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_short_links_short_code",
                columnNames = "short_code"
        )
)
@SequenceGenerator(name = "short_links_seq_gen", sequenceName = "short_links_seq", allocationSize = 1)
public class ShortUrl implements Persistable<Long> {

    @Id
    private Long id;

    @Column(name = "short_code", nullable = false, length = 16)
    private String shortCode;

    @Column(name = "original_url", nullable = false, columnDefinition = "TEXT")
    private String originalUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "click_count", nullable = false, columnDefinition = "BIGINT DEFAULT 0")
    private Long clickCount = 0L;

    @Transient
    private boolean isNew = true;

    protected ShortUrl() {
        this.clickCount = 0L;
    }

    public ShortUrl(String shortCode, String originalUrl) {
        this(null, shortCode, originalUrl, null, null, 0L);
    }

    public ShortUrl(String shortCode, String originalUrl, User user) {
        this(null, shortCode, originalUrl, user, null, 0L);
    }

    public ShortUrl(Long id, String shortCode, String originalUrl) {
        this(id, shortCode, originalUrl, null, null, 0L);
    }

    public ShortUrl(Long id, String shortCode, String originalUrl, User user) {
        this(id, shortCode, originalUrl, user, null, 0L);
    }

    public ShortUrl(Long id, String shortCode, String originalUrl, User user, Instant expiresAt) {
        this(id, shortCode, originalUrl, user, expiresAt, 0L);
    }

    public ShortUrl(Long id, String shortCode, String originalUrl, User user, Instant expiresAt, Long clickCount) {
        this.id = id;
        this.shortCode = Objects.requireNonNull(shortCode, "shortCode must not be null");
        this.originalUrl = Objects.requireNonNull(originalUrl, "originalUrl must not be null");
        this.user = user;
        this.expiresAt = expiresAt;
        this.clickCount = clickCount != null ? clickCount : 0L;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private Long id;
        private String shortCode;
        private String originalUrl;
        private User user;
        private Instant expiresAt;
        private Instant createdAt;
        private Long clickCount = 0L;

        public Builder id(Long id) {
            this.id = id;
            return this;
        }

        public Builder shortCode(String shortCode) {
            this.shortCode = shortCode;
            return this;
        }

        public Builder originalUrl(String originalUrl) {
            this.originalUrl = originalUrl;
            return this;
        }

        public Builder user(User user) {
            this.user = user;
            return this;
        }

        public Builder expiresAt(Instant expiresAt) {
            this.expiresAt = expiresAt;
            return this;
        }

        public Builder createdAt(Instant createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder clickCount(Long clickCount) {
            this.clickCount = clickCount != null ? clickCount : 0L;
            return this;
        }

        public ShortUrl build() {
            ShortUrl shortUrl = new ShortUrl(id, shortCode, originalUrl, user, expiresAt, clickCount);
            if (createdAt != null) {
                shortUrl.setCreatedAt(createdAt);
            }
            return shortUrl;
        }
    }

    @Override
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Override
    public boolean isNew() {
        return isNew || id == null;
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.clickCount == null) {
            this.clickCount = 0L;
        }
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public String getShortCode() {
        return shortCode;
    }

    public void setShortCode(String shortCode) {
        this.shortCode = shortCode;
    }

    public String getOriginalUrl() {
        return originalUrl;
    }

    public void setOriginalUrl(String originalUrl) {
        this.originalUrl = originalUrl;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Long getClickCount() {
        return clickCount != null ? clickCount : 0L;
    }

    public void setClickCount(Long clickCount) {
        this.clickCount = clickCount != null ? clickCount : 0L;
    }

    public long incrementClickCount() {
        if (this.clickCount == null) {
            this.clickCount = 0L;
        }
        this.clickCount++;
        return this.clickCount;
    }

    public AtomicLong toAtomicCounter() {
        return new AtomicLong(getClickCount());
    }

    public boolean isExpired(Instant now) {
        if (this.expiresAt == null) {
            return false;
        }
        return !now.isBefore(this.expiresAt);
    }

    public boolean isExpired() {
        return isExpired(Instant.now());
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShortUrl other)) return false;
        return shortCode != null && shortCode.equals(other.shortCode);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(shortCode);
    }
}
