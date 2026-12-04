package dm.dracolich.ai.web.config;

import dm.dracolich.ai.core.service.AgentService;
import dm.dracolich.ai.datasource.entity.SessionEntity;
import dm.dracolich.ai.datasource.repository.SessionRepository;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What only the whole service on real ports can show: the management port, which shares the
 * application's filters, and an answer that fails after it has begun.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        // Nothing listens there, and nothing here asks the database anything.
        "spring.mongodb.uri=mongodb://127.0.0.1:1/test?serverSelectionTimeoutMS=200",
        "spring.mongodb.database=test",
        "spring.ai.anthropic.api-key=not-a-key",
        "spring.ai.anthropic.chat.model=not-a-model",
        "cors.allowed-origins=http://localhost:8081"})
class RealServerTest {

    private static final KeyPair KEYS = Jwts.SIG.ES256.keyPair().build();

    @MockitoBean
    private AgentService service;
    @MockitoBean
    private SessionRepository sessions;
    @LocalServerPort
    private int port;
    @LocalManagementPort
    private int managementPort;

    @DynamicPropertySource
    static void publicKey(DynamicPropertyRegistry registry) throws IOException {
        byte[] key = KEYS.getPublic().getEncoded();
        Path pem = Files.createTempFile("ec-public", ".pem");
        pem.toFile().deleteOnExit();
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(key) + "\n-----END PUBLIC KEY-----\n");
        registry.add("dracolich.jwt.public-key", () -> "file:" + pem);
    }

    private static WebTestClient at(int port) {
        return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).build();
    }

    /** A filter that refuses everyone would also refuse the probes, and the pod would restart for ever. */
    @Test
    void theProbesNeedNoTokenAndTheServiceDoes() {
        at(managementPort).get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        at(managementPort).get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
        at(port).get().uri("/dracolich/ai/api/v0/agent/session").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.errors[0].error").isEqualTo("DMD054");
        at(port).get().uri("/dracolich/ai/api/v0/v3/api-docs").exchange().expectStatus().isOk();
    }

    /** The caller has to see that the answer broke off, and one question is one call to the model. */
    @Test
    void anAnswerThatFailsHalfWayIsCutOffAndTheAssistantIsCalledOnce() {
        when(sessions.findById("anas"))
                .thenReturn(Mono.just(SessionEntity.builder().id("anas").userId("player-ana").build()));
        when(service.chat("anas", "hello")).thenReturn(Flux.concat(
                Flux.just("half an ans"),
                Mono.<String>error(new IllegalStateException("gone")).delaySubscription(Duration.ofMillis(200))));
        String token = Jwts.builder().subject("player-ana")
                .expiration(Date.from(Instant.now().plusSeconds(600))).signWith(KEYS.getPrivate()).compact();

        Flux<String> answer = at(port).post().uri("/dracolich/ai/api/v0/agent/chat")
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"session_id\": \"anas\", \"message\": \"hello\"}")
                .exchange().expectStatus().isOk()
                .returnResult(String.class).getResponseBody();

        StepVerifier.create(answer).expectNext("half an ans").expectError().verify(Duration.ofSeconds(10));
        verify(service, times(1)).chat("anas", "hello");
    }
}
