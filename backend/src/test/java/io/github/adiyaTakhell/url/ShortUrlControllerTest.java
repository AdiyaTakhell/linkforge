package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.common.GlobalExceptionHandler;
import io.github.adiyaTakhell.security.CustomUserDetailsService;
import io.github.adiyaTakhell.security.JwtTokenProvider;
import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.url.exception.ResourceNotFoundException;
import io.github.adiyaTakhell.url.exception.UrlExpiredException;
import io.github.adiyaTakhell.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ShortUrlController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ShortUrlControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @MockitoBean
    private ShortUrlService shortUrlService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    @MockitoBean
    private UserRepository userRepository;

    @Test
    @DisplayName("POST /api/v1/urls - Valid request returns 201 Created")
    void createShortUrl_ValidRequest_ReturnsCreated() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://spring.io", "spring");
        Instant now = Instant.now();
        ShortUrlResponse response = new ShortUrlResponse("spring", "https://spring.io", now, now.plus(Duration.ofHours(24)));

        when(shortUrlService.createShortUrl(any(CreateShortUrlRequest.class))).thenReturn(response);
        when(shortUrlService.createShortUrl(any(CreateShortUrlRequest.class), any())).thenReturn(response);

        mockMvc.perform(post("/api/v1/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.shortCode").value("spring"))
                .andExpect(jsonPath("$.originalUrl").value("https://spring.io"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty());
    }

    @Test
    @DisplayName("POST /api/v1/public/urls - Public anonymous request returns 201 Created")
    void createPublicShortUrl_ValidRequest_ReturnsCreated() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://spring.io", null);
        Instant now = Instant.now();
        ShortUrlResponse response = new ShortUrlResponse("pub1234", "https://spring.io", now, now.plus(Duration.ofHours(24)));

        when(shortUrlService.createShortUrl(any(CreateShortUrlRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/v1/public/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/pub1234"))
                .andExpect(jsonPath("$.shortCode").value("pub1234"))
                .andExpect(jsonPath("$.expiresAt").isNotEmpty());
    }

    @Test
    @DisplayName("POST /api/v1/public/urls - Custom code for anonymous user returns 400 Bad Request")
    void createPublicShortUrl_WithCustomCode_ReturnsBadRequest() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://spring.io", "custom-code");

        when(shortUrlService.createShortUrl(any(CreateShortUrlRequest.class)))
                .thenThrow(new IllegalArgumentException("Custom code is not allowed for anonymous users"));

        mockMvc.perform(post("/api/v1/public/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Custom code is not allowed for anonymous users"));
    }

    @Test
    @DisplayName("POST /api/v1/urls - Invalid URL returns 400 Bad Request")
    void createShortUrl_InvalidUrl_ReturnsBadRequest() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("not-a-valid-url", null);

        mockMvc.perform(post("/api/v1/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.originalUrl").exists());
    }

    @Test
    @DisplayName("POST /api/v1/urls - Original URL exceeding 2048 chars returns 400 Bad Request")
    void createShortUrl_UrlExceedingMaxLength_ReturnsBadRequest() throws Exception {
        String url2049 = "https://example.com/" + "a".repeat(2029);
        CreateShortUrlRequest request = new CreateShortUrlRequest(url2049, null);

        mockMvc.perform(post("/api/v1/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.originalUrl").value("Original URL cannot exceed 2048 characters"));
    }

    @Test
    @DisplayName("POST /api/v1/urls - Original URL at 2048 chars returns 201 Created")
    void createShortUrl_UrlAtMaxLength_ReturnsCreated() throws Exception {
        String url2048 = "https://example.com/" + "a".repeat(2028);
        CreateShortUrlRequest request = new CreateShortUrlRequest(url2048, null);
        Instant now = Instant.now();
        ShortUrlResponse response = new ShortUrlResponse("max2048", url2048, now, now.plus(Duration.ofHours(24)));

        when(shortUrlService.createShortUrl(any(CreateShortUrlRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/v1/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalUrl").value(url2048));
    }

    @Test
    @DisplayName("POST /api/v1/urls - Past expiration date returns 400 Bad Request with validation error")
    void createShortUrl_PastExpiration_ReturnsBadRequest() throws Exception {
        Instant pastTime = Instant.now().minusSeconds(3600);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://spring.io", "past-exp", pastTime);

        mockMvc.perform(post("/api/v1/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.expiresAt").value("Expiration date must be in the future"));
    }

    @Test
    @DisplayName("GET /{shortCode} - Active short URL returns HTTP 302 Found")
    void redirect_ActiveCode_ReturnsFound() throws Exception {
        when(shortUrlService.getOriginalUrl("spring")).thenReturn("https://spring.io");

        mockMvc.perform(get("/spring"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://spring.io"));
    }

    @Test
    @DisplayName("GET /{shortCode} - Unknown short URL returns HTTP 404 Not Found")
    void redirect_UnknownCode_ReturnsNotFound() throws Exception {
        when(shortUrlService.getOriginalUrl("unknown")).thenThrow(new ResourceNotFoundException("Not found"));

        mockMvc.perform(get("/unknown"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Not Found"));
    }

    @Test
    @DisplayName("GET /{shortCode} - Expired short URL returns HTTP 410 Gone")
    void redirect_ExpiredCode_ReturnsGone() throws Exception {
        when(shortUrlService.getOriginalUrl("expired-code")).thenThrow(new UrlExpiredException("Short URL 'expired-code' has expired"));

        mockMvc.perform(get("/expired-code"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Gone"))
                .andExpect(jsonPath("$.detail").value("Short URL 'expired-code' has expired"));
    }

    @Test
    @DisplayName("GET /api/v1/urls/{shortCode} - Existing URL details returns HTTP 200 OK")
    void getShortUrlDetails_Success_ReturnsOk() throws Exception {
        ShortUrlResponse response = new ShortUrlResponse("spring", "https://spring.io", Instant.now(), null);
        when(shortUrlService.getShortUrlDetails(eq("spring"), any())).thenReturn(response);

        mockMvc.perform(get("/api/v1/urls/spring"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value("spring"))
                .andExpect(jsonPath("$.originalUrl").value("https://spring.io"));
    }

    @Test
    @DisplayName("GET /api/v1/urls/{shortCode} - Access denied returns HTTP 403 Forbidden")
    void getShortUrlDetails_Forbidden_Returns403() throws Exception {
        when(shortUrlService.getShortUrlDetails(eq("private-code"), any()))
                .thenThrow(new AccessDeniedException("Access is denied"));

        mockMvc.perform(get("/api/v1/urls/private-code"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.detail").value("Access is denied"));
    }

    @Test
    @DisplayName("GET /api/v1/urls/{shortCode} - Unknown code returns HTTP 404 Not Found")
    void getShortUrlDetails_NotFound_Returns404() throws Exception {
        when(shortUrlService.getShortUrlDetails(eq("non-existent"), any()))
                .thenThrow(new ResourceNotFoundException("Short URL not found for code: non-existent"));

        mockMvc.perform(get("/api/v1/urls/non-existent"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Not Found"));
    }

    @Test
    @DisplayName("GET /api/v1/urls/{shortCode}/clicks - Authenticated check click count returns HTTP 200 OK")
    void getClickCount_Authenticated_ReturnsOk() throws Exception {
        when(shortUrlService.getClickCount(eq("spring"), any())).thenReturn(42L);

        mockMvc.perform(get("/api/v1/urls/spring/clicks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value("spring"))
                .andExpect(jsonPath("$.clickCount").value(42));
    }

    @Test
    @DisplayName("GET /api/v1/public/urls/{shortCode}/clicks - Public check click count returns HTTP 200 OK")
    void getPublicClickCount_ReturnsOk() throws Exception {
        when(shortUrlService.getClickCount("spring")).thenReturn(15L);

        mockMvc.perform(get("/api/v1/public/urls/spring/clicks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value("spring"))
                .andExpect(jsonPath("$.clickCount").value(15));
    }

    @Test
    @DisplayName("POST /api/v1/public/urls - Case-insensitive HTTPS scheme is accepted")
    void createPublicShortUrl_UppercaseScheme_Accepted() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("HTTPS://spring.io/guides", null);
        ShortUrlResponse response = new ShortUrlResponse("upper1", "HTTPS://spring.io/guides", Instant.now(), null);
        when(shortUrlService.createShortUrl(any(CreateShortUrlRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/v1/public/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value("upper1"));
    }

    @Test
    @DisplayName("POST /api/v1/public/urls - Multiple validation errors on one field are preserved")
    void createPublicShortUrl_MultipleErrorsOnSameField_PreservesAllMessages() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("ftp://invalid-host", null);

        mockMvc.perform(post("/api/v1/public/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.originalUrl",
                        org.hamcrest.Matchers.containsString("Original URL must use http or https protocol")));

        CreateShortUrlRequest blankRequest = new CreateShortUrlRequest("", null);
        mockMvc.perform(post("/api/v1/public/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(blankRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.originalUrl",
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.containsString("Original URL must not be blank"),
                                org.hamcrest.Matchers.containsString("Original URL must use http or https protocol")
                        )));
    }
}
