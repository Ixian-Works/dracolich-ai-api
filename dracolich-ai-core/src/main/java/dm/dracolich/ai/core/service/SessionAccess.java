package dm.dracolich.ai.core.service;

import dm.dracolich.ai.datasource.repository.SessionRepository;
import dm.dracolich.ai.dto.error.ErrorCodes;
import dm.dracolich.forge.error.ApiError;
import dm.dracolich.forge.exception.ResponseException;
import dm.dracolich.forge.security.Principal;
import dm.dracolich.forge.security.ReactiveSecurityContextUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Who is calling, and whether a session is theirs. Every endpoint that names a session asks here
 * first. A session that belongs to someone else, or to nobody, answers as one that doesn't exist.
 */
@Component
@RequiredArgsConstructor
public class SessionAccess {

    private final SessionRepository sessionRepository;

    /** The signed-in player's id, or a 401. */
    public Mono<String> callerId() {
        return ReactiveSecurityContextUtil.getPrincipal()
                .filter(Principal::isUser)
                .map(Principal::id)
                .switchIfEmpty(Mono.error(() -> new ResponseException(
                        ErrorCodes.DMD054.getMessage(),
                        List.of(new ApiError(ErrorCodes.DMD054)),
                        HttpStatus.UNAUTHORIZED)));
    }

    /** Completes when the session is the caller's, and is a 404 otherwise. */
    public Mono<Void> requireOwn(String sessionId) {
        return callerId()
                .flatMap(caller -> sessionRepository.findById(sessionId)
                        .filter(session -> caller.equals(session.getUserId()))
                        .switchIfEmpty(Mono.error(() -> new ResponseException(
                                ErrorCodes.DMD023.format("Session", sessionId),
                                List.of(new ApiError(ErrorCodes.DMD023)),
                                HttpStatus.NOT_FOUND))))
                .then();
    }
}
