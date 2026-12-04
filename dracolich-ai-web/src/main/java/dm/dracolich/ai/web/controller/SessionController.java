package dm.dracolich.ai.web.controller;

import dm.dracolich.ai.core.service.AgentService;
import dm.dracolich.ai.core.service.SessionAccess;
import dm.dracolich.ai.dto.SessionDto;
import dm.dracolich.ai.dto.records.SessionCreateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("agent/session")
@Tag(name = "Session")
@RequiredArgsConstructor
public class SessionController {

    private final AgentService agentService;
    private final SessionAccess access;

    @Operation(summary = "Create a new session", description = "Creates a BUILD or ANALYSIS deck building session")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Session created",
                    content = @Content(schema = @Schema(implementation = SessionDto.class)))
    })
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<SessionDto> createSession(@Valid @RequestBody SessionCreateRequest request) {
        return access.callerId()
                // The session is the caller's, whatever user_id the body names.
                .flatMap(caller -> agentService.createSession(new SessionCreateRequest(caller,
                        request.sessionType(), request.format(), request.commanderName(), request.deckList())));
    }

    @Operation(summary = "List the caller's sessions", description = "Returns the signed-in player's own sessions, newest first")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Sessions listed",
                    content = @Content(schema = @Schema(implementation = SessionDto.class)))
    })
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Flux<SessionDto> listSessions(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return access.callerId().flatMapMany(caller -> agentService.listSessions(caller, page, size));
    }

    @Operation(summary = "Get session state", description = "Returns session with deck list and metadata")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Session fetched",
                    content = @Content(schema = @Schema(implementation = SessionDto.class)))
    })
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<SessionDto> getSession(@PathVariable String id) {
        return access.requireOwn(id).then(Mono.defer(() -> agentService.getSession(id)));
    }

    @Operation(summary = "Delete a session", description = "Permanently deletes a session and its chat history")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204", description = "Session deleted")
    })
    @DeleteMapping(path = "/{id}")
    public Mono<Void> deleteSession(@PathVariable String id) {
        return access.requireOwn(id).then(Mono.defer(() -> agentService.deleteSession(id)));
    }
}
