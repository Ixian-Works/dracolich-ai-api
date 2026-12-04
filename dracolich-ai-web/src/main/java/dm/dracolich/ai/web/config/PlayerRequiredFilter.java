package dm.dracolich.ai.web.config;

import dm.dracolich.ai.dto.error.ErrorCodes;
import dm.dracolich.forge.error.ApiError;
import dm.dracolich.forge.response.DmdResponse;
import dm.dracolich.forge.security.JwtAuthenticationWebFilter;
import dm.dracolich.forge.security.Principal;
import dm.dracolich.forge.security.ReactiveSecurityContextUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * Refuses every request without a valid player's token. An endpoint added later is refused too,
 * unless it is listed here as open.
 */
@RequiredArgsConstructor
public class PlayerRequiredFilter implements WebFilter, Ordered {

    /**
     * The management port shares the application's filters, and the cluster's probes carry no
     * token. The API documentation says nothing about anyone's data.
     */
    private static final List<String> OPEN = List.of("/actuator/", "/v3/api-docs", "/swagger-ui", "/webjars/");

    private final JsonMapper mapper;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (OPEN.stream().anyMatch(path::startsWith)) {
            return chain.filter(exchange);
        }
        return ReactiveSecurityContextUtil.getPrincipal()
                .filter(Principal::isUser)
                .hasElement()
                .flatMap(signedIn -> signedIn ? chain.filter(exchange) : refuse(exchange.getResponse()));
    }

    private Mono<Void> refuse(ServerHttpResponse response) {
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        var body = new DmdResponse<>(List.of(new ApiError(ErrorCodes.DMD054)),
                HttpStatus.UNAUTHORIZED, ErrorCodes.DMD054.getMessage());
        return response.writeWith(Mono.fromSupplier(
                () -> response.bufferFactory().wrap(mapper.writeValueAsBytes(body))));
    }

    @Override
    public int getOrder() {
        return JwtAuthenticationWebFilter.ORDER + 1;
    }
}
