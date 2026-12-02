package dm.dracolich.ai.web.config;

import dm.dracolich.ai.core.service.AgentService;
import dm.dracolich.ai.core.service.SessionAccess;
import dm.dracolich.ai.datasource.entity.SessionEntity;
import dm.dracolich.ai.datasource.repository.SessionRepository;
import dm.dracolich.ai.dto.SessionDto;
import dm.dracolich.ai.dto.records.SessionCreateRequest;
import dm.dracolich.ai.web.controller.ChatController;
import dm.dracolich.ai.web.controller.SessionController;
import dm.dracolich.forge.controller.ControllerAdvice;
import dm.dracolich.forge.security.EcPublicKeyJwtValidator;
import dm.dracolich.forge.security.JwtAuthenticationWebFilter;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Who may call, and whose sessions they reach. Keys and players are made up here. */
class AuthenticationTest {

    private static final KeyPair KEYS = Jwts.SIG.ES256.keyPair().build();
    private static final String ANA = "player-ana";
    private static final String CHAT = "{\"session_id\": \"%s\", \"message\": \"hello\"}";

    private final AgentService service = mock(AgentService.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SessionAccess access = new SessionAccess(sessions);
    private final WebTestClient client = WebTestClient
            .bindToController(new SessionController(service, access), new ChatController(service, access))
            .controllerAdvice(new ControllerAdvice())
            .webFilter(new JwtAuthenticationWebFilter(new EcPublicKeyJwtValidator((ECPublicKey) KEYS.getPublic())),
                    new PlayerRequiredFilter(new JsonMapper()))
            .build();

    @BeforeEach
    void threeSessions() {
        when(sessions.findById(anyString())).thenReturn(Mono.empty());
        when(sessions.findById("anas")).thenReturn(Mono.just(SessionEntity.builder().id("anas").userId(ANA).build()));
        when(sessions.findById("bens")).thenReturn(Mono.just(SessionEntity.builder().id("bens").userId("player-ben").build()));
        when(sessions.findById("nobodys")).thenReturn(Mono.just(SessionEntity.builder().id("nobodys").build()));
    }

    private static String token(KeyPair keys, Instant expiry) {
        return Jwts.builder().subject(ANA).claim("accessLevel", "USER")
                .expiration(Date.from(expiry)).signWith(keys.getPrivate()).compact();
    }

    private static String anasToken() {
        return token(KEYS, Instant.now().plusSeconds(600));
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /agent/session", "GET, /agent/session/anas", "DELETE, /agent/session/anas",
            "POST, /agent/session", "POST, /agent/chat", "GET, /agent/chat/history/anas",
            "GET, /an/endpoint/added/later"})
    void withoutATokenEveryEndpointIs401(String method, String path) {
        client.method(HttpMethod.valueOf(method)).uri(path)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.errors[0].error").isEqualTo("DMD054");

        verifyNoInteractions(service, sessions);
    }

    @Test
    void aTokenThatIsExpiredOrSignedByAnotherKeyOrNotOneIs401() {
        for (String bad : new String[]{
                token(KEYS, Instant.now().minusSeconds(60)),
                token(Jwts.SIG.ES256.keyPair().build(), Instant.now().plusSeconds(600)),
                "not-a-token"}) {
            client.get().uri("/agent/session/anas").headers(h -> h.setBearerAuth(bad))
                    .exchange().expectStatus().isUnauthorized();
        }
        verifyNoInteractions(service, sessions);
    }

    @Test
    void thePlayerReachesTheirOwnSession() {
        when(service.getSession("anas")).thenReturn(Mono.just(SessionDto.builder().id("anas").build()));
        when(service.chat("anas", "hello")).thenReturn(Flux.just("hi"));

        client.get().uri("/agent/session/anas").headers(h -> h.setBearerAuth(anasToken()))
                .exchange().expectStatus().isOk();
        client.post().uri("/agent/chat").headers(h -> h.setBearerAuth(anasToken()))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(CHAT.formatted("anas"))
                .exchange().expectStatus().isOk();

        verify(service).chat("anas", "hello");
    }

    @ParameterizedTest
    @CsvSource({"bens", "nobodys", "missing"})
    void aSessionThatIsNotTheirsIsTheSame404AsOneThatDoesNotExist(String id) {
        for (String[] call : new String[][]{
                {"GET", "/agent/session/" + id}, {"DELETE", "/agent/session/" + id}, {"GET", "/agent/chat/history/" + id}}) {
            client.method(HttpMethod.valueOf(call[0])).uri(call[1]).headers(h -> h.setBearerAuth(anasToken()))
                    .exchange().expectStatus().isNotFound()
                    .expectBody().jsonPath("$.errors[0].error").isEqualTo("DMD023");
        }
        client.post().uri("/agent/chat").headers(h -> h.setBearerAuth(anasToken()))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(CHAT.formatted(id))
                .exchange().expectStatus().isNotFound();

        verifyNoInteractions(service);
    }

    @Test
    void aNewSessionAndTheListAreTheCallersWhateverUserIdIsAsked() {
        when(service.createSession(any())).thenReturn(Mono.just(SessionDto.builder().id("new").build()));
        when(service.listSessions(ANA, 0, 20)).thenReturn(Flux.empty());

        client.post().uri("/agent/session").headers(h -> h.setBearerAuth(anasToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"user_id\": \"player-ben\", \"session_type\": \"BUILD\", \"format\": \"COMMANDER\", \"commander_name\": \"Someone\"}")
                .exchange().expectStatus().isOk();
        client.get().uri("/agent/session?user_id=player-ben").headers(h -> h.setBearerAuth(anasToken()))
                .exchange().expectStatus().isOk();

        ArgumentCaptor<SessionCreateRequest> made = ArgumentCaptor.forClass(SessionCreateRequest.class);
        verify(service).createSession(made.capture());
        assertThat(made.getValue().userId()).isEqualTo(ANA);
        assertThat(made.getValue().commanderName()).isEqualTo("Someone");
        verify(service).listSessions(ANA, 0, 20);
    }
}
