# dracolich-ai-api

AI-powered deck building assistant for Magic: The Gathering. Uses Spring AI with Anthropic Claude to provide card suggestions, deck analysis, and synergy recommendations via SSE-streamed chat with tool-based architecture.

## Prerequisites

- Java 25
- Maven 3.9+
- `~/.m2/settings-personal.xml` with GitHub Packages credentials (for `dm.dracolich.*` artifacts)
- MongoDB, an Anthropic API key, and a reachable mtg-library-api — only if you intend to *run* it

## Build

```bash
mvn clean install -s ~/.m2/settings-personal.xml
```

## Running

The service is **internal infrastructure**: it has no public address. Only
`dracolich-mtg-deck-builder-api` calls it, inside the cluster, and the frontend never does.

**Every request needs a signed-in player's access token,** in `Authorization: Bearer …`. deck-builder
forwards the one it was called with. Without one the answer is 401 with `DMD054`. An expired or bad one
gets forge's own 401, which carries no code. Only the management port and the API documentation need none.

Running it locally is expected when developing a feature or chasing a bug here. Create an
uncommitted `dracolich-ai-web/src/main/resources/application-local.yml` (gitignored — never commit
local config) and run with `SPRING_PROFILES_ACTIVE=local`; `application-dev.yml.example` is a
starting point. Everything below without a default must be supplied there, and the port must be
overridden if another Dracolich service is already on 8080.

Swagger UI: `http://<host>/dracolich/ai/api/v0/swagger-ui.html`.

## Configuration

| Variable | Default | Description |
|----------|---------|-------------|
| `PORT` | `8080` | Server port. Actuator listens separately on `7980`. |
| `MONGODB_URI` | _(required)_ | MongoDB connection URI |
| `MONGODB_DATABASE` | _(required)_ | Database name |
| `ANTHROPIC_API_KEY` | _(required)_ | Anthropic API key |
| `ANTHROPIC_MODEL` | _(required)_ | Model id. No default: each environment names its model |
| `ANTHROPIC_MAX_TOKENS` | `8192` | Ceiling for one response. Thinking counts toward it |
| `ANTHROPIC_EFFORT` | `low` | How much the model thinks and writes: `low`, `medium`, `high`, `xhigh` or `max` |
| `DRACOLICH_JWT_PUBLIC_KEY` | _(required)_ | user-api's public key as a resource, such as `file:/etc/dracolich/keys/ec-public.pem`. The service doesn't start without it |
| `DRACOLICH_MTG_LIBRARY_API_BASE_URL` | `http://localhost:8080/dracolich/mtg-library/api/v0` | MTG Library API base URL |
| `CORS_ALLOWED_ORIGINS` | _(empty)_ | Allowed CORS origins |
| `SPRING_PROFILES_ACTIVE` | `dev` | Profile name only — no profile-specific config file exists |

## API Endpoints

Base path: `/dracolich/ai/api/v0/`

### Sessions

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/agent/session` | Create a BUILD or ANALYSIS session |
| `GET` | `/agent/session?page=0&size=20` | List the caller's own sessions (paginated) |
| `GET` | `/agent/session/{id}` | Get session state (deck, suggestions, token totals) |
| `DELETE` | `/agent/session/{id}` | Delete a session (204 No Content) |

**Create session (BUILD):**

```json
{
  "user_id": "optional-user-id",
  "session_type": "BUILD",
  "format": "commander",
  "commander_name": "Atraxa, Praetors' Voice"
}
```

**Create session (ANALYSIS):**

```json
{
  "user_id": "optional-user-id",
  "session_type": "ANALYSIS",
  "format": "commander",
  "deck_list": [
    { "card_name": "Atraxa, Praetors' Voice", "is_commander": true },
    { "card_name": "Sol Ring", "category": "Ramp", "quantity": 1 }
  ]
}
```

### Chat

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/agent/chat` | Send a message (SSE-streamed response) |
| `GET` | `/agent/chat/history/{sessionId}` | Get chat history with token usage |

**Send message:**

```json
{
  "session_id": "session-id-here",
  "message": "Suggest 5 cards with strong synergy for this commander"
}
```

Response is streamed via Server-Sent Events (SSE). Each `data:` chunk is a text token from Claude.

**Chat history response includes token usage:**

```json
[
  {
    "role": "USER",
    "content": "Suggest 5 cards...",
    "created_at": "2026-04-22T19:44:39.307Z"
  },
  {
    "role": "ASSISTANT",
    "content": "These cards support a spell-slinging strategy...",
    "input_tokens": 4990,
    "output_tokens": 592,
    "created_at": "2026-04-22T19:44:39.307Z"
  }
]
```

### Session Response

The session object includes structured card suggestions (populated by the AI via tool calls):

```json
{
  "id": "session-id",
  "user_id": "user-id",
  "session_type": "BUILD",
  "format": "commander",
  "commander_name": "Atraxa, Praetors' Voice",
  "color_identity": ["B", "G", "U", "W"],
  "deck_list": [...],
  "card_suggestions": [
    {
      "card_id": "6650cc8a1f3e2a5d9b0c1234",
      "card_name": "Deepglow Skate",
      "mana_cost": "{4}{U}",
      "type_line": "Creature — Fish",
      "image_uri": "https://cards.scryfall.io/normal/front/...",
      "category": "Creature",
      "reason": "Doubles all counters on any permanent when it enters",
      "synergy_score": 0.95
    }
  ],
  "total_input_tokens": 4990,
  "total_output_tokens": 592,
  "created_at": "...",
  "updated_at": "..."
}
```

## AI Tools

The AI agent has access to three tools:

| Tool | Purpose |
|------|---------|
| `CardSearchTool` | Searches the MTG Library API with filters. Returns compact results (name, cost, type, oracle text). Max 10 results per call. |
| `SuggestCardsTool` | Formally recommends cards with structured data. Every suggested name is checked against the library and the deck first: names that aren't cards; cards the deck already holds as many of as it may (one with a commander, four otherwise, and never a basic land); cards not legal in the format; and, once the deck has a commander or a colour identity, cards outside it (a colourless commander allows only colourless cards) are dropped. The rest are persisted to the session's `card_suggestions`, each with the library's `card_id`, `mana_cost`, `type_line` and `image_uri`. |
| `ReportIssuesTool` | Reports structured deck problems as `IssueDto` (with `IssueSeverity`) for programmatic consumption by the caller. |

`DeckAnalysisTool` was removed — deck stats are pre-computed by `dracolich-mtg-deck-builder-api` and
injected into the prompt, avoiding the N API calls it made per invocation. `SynergyFinderTool` was
removed earlier for the same reason.

The system prompt enforces max 1 search call per response to control token budget. Typical interaction: ~5k input tokens, ~600 output tokens.

## Token Tracking

Token usage is tracked at two levels:

- **Per message**: `input_tokens` and `output_tokens` on each assistant message in chat history
- **Per session**: `total_input_tokens` and `total_output_tokens` cumulative on the session object
- **Logs**: INFO-level log per chat operation with per-request and cumulative token counts

## Session Management

- A session belongs to the player whose token created it. A `user_id` in the body is ignored
- Reading, chatting in or deleting a session that isn't the caller's is a 404, the same as one that doesn't exist
- Sessions persist until explicitly deleted
- Sessions with no user, from before callers were checked, can't be reached any more. A MongoDB TTL index is there to delete them after 24 hours

## Error Codes

All errors are returned in the standard `DmdResponse` envelope via forge's `ControllerAdvice`.

| Code | HTTP Status | Meaning |
|------|-------------|---------|
| DMD023 | 404 | Session or card not found |
| DMD024 | 400 | Validation error (missing required fields) |
| DMD025 | 500 | Card search tool failed |
| DMD026 | 500 | Deck analysis tool failed |
| DMD027 | 500 | Failed to persist card suggestions |
| DMD028 | 500 | Chat streaming error |
| DMD029 | 503 | MTG Library API unavailable |
| DMD037 | 422 | The model declined the request |
| DMD038 | 429 | Anthropic rate limit reached. Worth retrying shortly |
| DMD039 | 503 | Anthropic API overloaded. Worth retrying shortly |
| DMD054 | 401 | No player's token. An expired or bad one gets forge's own 401, with no code |

## Module Structure

| Module | Purpose |
|--------|---------|
| `dracolich-ai-web` | Spring Boot app, controllers, Swagger UI |
| `dracolich-ai-core` | AgentService, AI tools, Anthropic config |
| `dracolich-ai-client` | WebClient for mtg-library-api (unwraps DmdResponse envelope) |
| `dracolich-ai-datasource` | MongoDB entities, SessionRepository, index config |
| `dracolich-ai-dto` | DTOs, request records, enums, error codes |

## Project Structure

```
dracolich-ai-api/
├── dracolich-ai-dto/              # Shared DTOs
│   └── src/main/java/
│       └── dm/dracolich/ai/dto/
│           ├── enums/             # SessionType, MessageRole
│           ├── error/             # ErrorCodes (DMD023-DMD029, DMD037-DMD039, DMD054)
│           ├── records/           # ChatRequest, SessionCreateRequest
│           └── *.java             # SessionDto, ChatMessageDto, CardSuggestionDto
│
├── dracolich-ai-client/           # MTG Library API client
│   └── src/main/java/
│       └── dm/dracolich/ai/client/
│           ├── config/            # WebClient config (Jackson 3, DmdResponse unwrap)
│           └── mtg/               # MtgLibraryClient
│
├── dracolich-ai-datasource/       # MongoDB persistence
│   └── src/main/java/
│       └── dm/dracolich/ai/datasource/
│           ├── config/            # MongoIndexConfig (TTL + userId indexes)
│           ├── entity/            # SessionEntity, ChatMessageEntity, DeckCardEntity
│           └── repository/        # SessionRepository
│
├── dracolich-ai-core/             # Business logic + AI
│   └── src/main/java/
│       └── dm/dracolich/ai/core/
│           ├── config/            # AnthropicConfig and AnthropicProperties (model, tokens, effort)
│           ├── service/           # AgentService interface + implementation
│           └── tool/              # CardSearchTool, SuggestCardsTool, ReportIssuesTool
│
└── dracolich-ai-web/              # Application entry point
    └── src/main/java/
        └── dm/dracolich/ai/web/
            ├── config/            # CorsConfig
            └── controller/        # SessionController, ChatController
```

## Tech Stack

- **Java 25** with preview features
- **Spring Boot 4.0** with WebFlux (reactive)
- **Spring AI 2.0.2** with Anthropic Claude, on the official Anthropic Java SDK. The model is set per environment
- **MongoDB** with Reactive Streams
- **MapStruct 1.6.3** for entity-DTO mapping
- **SpringDoc OpenAPI 3.0.1** for Swagger UI
- **Lombok** for boilerplate reduction
- **forge:common** for DmdResponse envelope, error handling, ControllerAdvice

## Running Tests

There are none yet — test dependencies are declared but no tests are written.

---

Part of the [Dracolich](https://github.com/orgs/Ixian-Works/repositories?q=dracolich) platform. For the
cross-repo picture — service topology, release pipeline, shared conventions — see the workspace guide
at `~/Dev/Dracolich/CLAUDE.md`.
