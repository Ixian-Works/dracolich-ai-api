package dm.dracolich.ai.core.service;

import dm.dracolich.ai.client.config.MtgLibraryConfig;
import dm.dracolich.forge.error.ApiError;
import dm.dracolich.forge.error.ErrorCodes;
import dm.dracolich.forge.response.DmdResponse;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A failure from the library, read back by the client this service calls it with. Up to forge 8.1.3 it
 * read as a success, because the envelope's {@code payload} setter also set {@code success}.
 */
class LibraryEnvelopeTest {

    /** The library's client as this service configures it, answered with `json` instead of going out. */
    private static WebClient libraryAnswering(HttpStatus status, String json) throws ReflectiveOperationException {
        MtgLibraryConfig config = new MtgLibraryConfig();
        set(config, "baseUrl", "http://library.invalid");
        set(config, "connectTimeout", Duration.ofSeconds(1));
        set(config, "responseTimeout", Duration.ofSeconds(1));
        return config.mtgLibraryWebClient().mutate()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(json)
                        .build()))
                .build();
    }

    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        var declared = target.getClass().getDeclaredField(field);
        declared.setAccessible(true);
        declared.set(target, value);
    }

    @Test
    void aFailureFromTheLibraryReadsAsAFailure() throws ReflectiveOperationException {
        // Written as the library writes it: forge's envelope through Jackson 3.
        String failure = JsonMapper.builder().build().writeValueAsString(DmdResponse.of(
                List.of(new ApiError(ErrorCodes.DMD043)), HttpStatus.BAD_REQUEST, "Invalid request"));

        DmdResponse<Object> envelope = libraryAnswering(HttpStatus.BAD_REQUEST, failure)
                .get().uri("/cards/search")
                .exchangeToMono(response -> response.bodyToMono(new ParameterizedTypeReference<DmdResponse<Object>>() { }))
                .block();

        assertThat(envelope.getSuccess()).isFalse();
        assertThat(envelope.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(envelope.getErrors()).extracting(ApiError::getError).containsExactly("DMD043");
    }
}
