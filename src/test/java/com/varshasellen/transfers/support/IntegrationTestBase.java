package com.varshasellen.transfers.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.varshasellen.transfers.api.TransferController;
import com.varshasellen.transfers.jobs.TransferLifecycleJobs;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * Real Postgres and real S3 API (MinIO), started once and shared by every test class.
 * Jobs are switched off so tests run them by hand, and the clock is a {@link MutableClock}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"transfers.jobs.enabled=false", "storage.bucket=transfers-test", "storage.region=us-east-1"})
@Import(IntegrationTestBase.TestClockConfig.class)
public abstract class IntegrationTestBase {

    protected static final Instant T0 = Instant.parse("2026-01-05T10:00:00Z");

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String MINIO_USER = "minioadmin";
    private static final String MINIO_PASSWORD = "minioadmin";
    private static final int MINIO_PORT = 9000;

    /** MinIO removed its own images from Docker Hub in 2026, so this uses Chainguard's free build. */
    @SuppressWarnings("resource")
    static final GenericContainer<?> MINIO = new GenericContainer<>("cgr.dev/chainguard/minio:latest")
            .withEnv("MINIO_ROOT_USER", MINIO_USER)
            .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASSWORD)
            .withCommand("server", "/tmp/data")
            .withExposedPorts(MINIO_PORT)
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(MINIO_PORT));

    static {
        POSTGRES.start();
        MINIO.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("storage.endpoint",
                () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(MINIO_PORT));
        registry.add("storage.access-key", () -> MINIO_USER);
        registry.add("storage.secret-key", () -> MINIO_PASSWORD);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(T0);
        }
    }

    private static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() {
    };

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Autowired
    protected TestRestTemplate rest;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected TransferLifecycleJobs jobs;

    @Autowired
    protected MeterRegistry meters;

    @BeforeEach
    void resetClock() {
        clock.set(T0);
    }

    /** What the create endpoint returned, typed for convenience. */
    public record Created(String transferId, String shareToken, String ownerToken, List<Map<String, Object>> uploads) {

        public String fileId(int index) {
            return (String) uploads.get(index).get("fileId");
        }

        public String uploadUrl(int index) {
            return (String) uploads.get(index).get("uploadUrl");
        }
    }

    protected static Map<String, Object> file(String name, long sizeBytes) {
        return Map.of("name", name, "sizeBytes", sizeBytes, "contentType", "text/plain");
    }

    protected ResponseEntity<Map<String, Object>> postCreate(Map<String, Object> request) {
        return rest.exchange("/api/transfers", HttpMethod.POST, new HttpEntity<>(request), JSON);
    }

    @SuppressWarnings("unchecked")
    protected Created create(Map<String, Object> request) {
        ResponseEntity<Map<String, Object>> response = postCreate(request);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map<String, Object> body = response.getBody();
        return new Created((String) body.get("transferId"), (String) body.get("shareToken"),
                (String) body.get("ownerToken"), (List<Map<String, Object>>) body.get("uploads"));
    }

    /** Two small files, both uploaded and confirmed. Contents are "hello" and "world". */
    protected Created createActive(Integer downloadLimit) {
        Map<String, Object> request = downloadLimit == null
                ? Map.of("files", List.of(file("a.txt", 5), file("b.txt", 5)))
                : Map.of("files", List.of(file("a.txt", 5), file("b.txt", 5)), "downloadLimit", downloadLimit);
        Created created = create(request);
        upload(created.uploadUrl(0), "hello");
        upload(created.uploadUrl(1), "world");
        assertThat(complete(created, created.fileId(0)).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map<String, Object>> last = complete(created, created.fileId(1));
        assertThat(last.getBody()).containsEntry("status", "ACTIVE");
        return created;
    }

    protected void upload(String presignedUrl, String content) {
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(presignedUrl))
                            .PUT(HttpRequest.BodyPublishers.ofString(content, StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected String fetch(String presignedUrl) {
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(presignedUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected ResponseEntity<Map<String, Object>> complete(Created created, String fileId) {
        return asOwner(HttpMethod.POST,
                "/api/transfers/" + created.transferId() + "/files/" + fileId + "/complete", created.ownerToken());
    }

    protected ResponseEntity<Map<String, Object>> restore(Created created) {
        return asOwner(HttpMethod.POST, "/api/transfers/" + created.transferId() + "/restore", created.ownerToken());
    }

    protected ResponseEntity<Map<String, Object>> get(Created created) {
        return asOwner(HttpMethod.GET, "/api/transfers/" + created.transferId(), created.ownerToken());
    }

    protected ResponseEntity<Map<String, Object>> download(String shareToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(TransferController.SHARE_TOKEN, shareToken);
        return rest.exchange("/api/downloads", HttpMethod.POST, new HttpEntity<>(headers), JSON);
    }

    protected ResponseEntity<Map<String, Object>> asOwner(HttpMethod method, String path, String ownerToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(TransferController.OWNER_TOKEN, ownerToken);
        return rest.exchange(path, method, new HttpEntity<>(headers), JSON);
    }

    protected double counter(String name) {
        return meters.counter(name).count();
    }
}
