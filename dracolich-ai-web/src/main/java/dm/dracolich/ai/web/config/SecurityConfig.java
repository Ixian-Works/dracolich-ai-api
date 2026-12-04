package dm.dracolich.ai.web.config;

import dm.dracolich.forge.security.EcPublicKeyJwtValidator;
import dm.dracolich.forge.security.JwtAuthenticationWebFilter;
import dm.dracolich.forge.security.JwtTokenValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import tools.jackson.databind.json.JsonMapper;

/**
 * deck-builder forwards the player's access token, and this service checks it against user-api's
 * public key. There are no guests here: deck-builder offers the assistant to signed-in players only.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public JwtTokenValidator jwtTokenValidator(@Value("${dracolich.jwt.public-key}") Resource pem) {
        return EcPublicKeyJwtValidator.fromResource(pem);
    }

    @Bean
    public JwtAuthenticationWebFilter jwtFilter(JwtTokenValidator validator) {
        return new JwtAuthenticationWebFilter(validator);
    }

    @Bean
    public PlayerRequiredFilter playerRequiredFilter(JsonMapper mapper) {
        return new PlayerRequiredFilter(mapper);
    }
}
