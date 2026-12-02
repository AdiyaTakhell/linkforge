package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class ShortUrlRepositoryTest {

    @Autowired
    private ShortUrlRepository shortUrlRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    @DisplayName("Should allocate sequence value and persist short url linked to user")
    void allocateSequenceAndSaveWithUser() {
        Long seqId = shortUrlRepository.getNextSequenceValue();
        assertThat(seqId).isNotNull().isPositive();

        User user = userRepository.save(new User("owner@example.com", "hash123"));
        String shortCode = Base62.encode(seqId);

        ShortUrl shortUrl = new ShortUrl(seqId, shortCode, "https://example.com/target", user);
        ShortUrl saved = shortUrlRepository.save(shortUrl);

        assertThat(saved.getId()).isEqualTo(seqId);
        assertThat(saved.getShortCode()).isEqualTo(shortCode);
        assertThat(saved.getUser()).isNotNull();
        assertThat(saved.getUser().getId()).isEqualTo(user.getId());

        Optional<ShortUrl> found = shortUrlRepository.findByShortCode(shortCode);
        assertThat(found).isPresent();
        assertThat(found.get().getId()).isEqualTo(seqId);
        assertThat(found.get().getUser().getEmail()).isEqualTo("owner@example.com");
        assertThat(found.get().getClickCount()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Should atomically increment click count in database")
    void incrementClickCountAtomically() {
        Long seqId = shortUrlRepository.getNextSequenceValue();
        String shortCode = Base62.encode(seqId);
        ShortUrl shortUrl = new ShortUrl(seqId, shortCode, "https://example.com/atomic", null);
        shortUrlRepository.save(shortUrl);

        int rows = shortUrlRepository.incrementClickCount(shortCode);
        assertThat(rows).isEqualTo(1);

        ShortUrl updated = shortUrlRepository.findByShortCode(shortCode).orElseThrow();
        assertThat(updated.getClickCount()).isEqualTo(1L);

        shortUrlRepository.incrementClickCount(shortCode);
        ShortUrl updatedAgain = shortUrlRepository.findByShortCode(shortCode).orElseThrow();
        assertThat(updatedAgain.getClickCount()).isEqualTo(2L);
    }
}
