package com.KIRA_ZINA.backend.blackjack.api;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackState;
import com.KIRA_ZINA.backend.blackjack.domain.DealerDifficulty;
import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.common.GameRoomService;
import com.KIRA_ZINA.backend.common.idempotency.IdempotentRequestExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/blackjack/sessions")
public class BlackjackController {
    private final BlackjackSessionService sessions;
    private final IdempotentRequestExecutor idempotent;
    private final GameRoomService roomService;

    public BlackjackController(BlackjackSessionService sessions,
                               IdempotentRequestExecutor idempotent,
                               GameRoomService roomService) {
        this.sessions = sessions;
        this.idempotent = idempotent;
        this.roomService = roomService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BlackjackState createSession(@RequestBody(required = false) CreateSessionRequest request) {
        return sessions.createSession(
                request == null ? null : request.initialBalance(),
                request == null ? null : request.difficulty()
        );
    }

    @GetMapping("/{sessionId}")
    public BlackjackState getState(@PathVariable("sessionId") String sessionId) {
        return sessions.state(sessionId);
    }

    @PostMapping("/{sessionId}/rounds")
    public BlackjackState startRound(
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        BlackjackState state = idempotent.execute("blackjack:rounds", sessionId, idKey, BlackjackState.class,
                () -> sessions.startRound(sessionId));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/bets")
    public BlackjackState placeBet(
            @PathVariable("sessionId") String sessionId,
            @RequestBody BetRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        BlackjackState state = idempotent.execute("blackjack:bets", sessionId, idKey, BlackjackState.class,
                () -> sessions.placeBet(sessionId, request.amount()));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/hit")
    public BlackjackState hit(
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        BlackjackState state = idempotent.execute("blackjack:hit", sessionId, idKey, BlackjackState.class,
                () -> sessions.hit(sessionId));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/stand")
    public BlackjackState stand(
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        BlackjackState state = idempotent.execute("blackjack:stand", sessionId, idKey, BlackjackState.class,
                () -> sessions.stand(sessionId));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @DeleteMapping("/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeSession(@PathVariable("sessionId") String sessionId) {
        sessions.closeSession(sessionId);
    }

    public record CreateSessionRequest(Double initialBalance, DealerDifficulty difficulty) {}
    public record BetRequest(double amount) {}
}
