package com.KIRA_ZINA.backend.twentyfortyeight.api;

import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048State;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.MoveDirection;
import com.KIRA_ZINA.backend.twentyfortyeight.service.Game2048SessionService;
import com.KIRA_ZINA.backend.common.GameRoomService;
import com.KIRA_ZINA.backend.common.idempotency.IdempotentRequestExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/2048/sessions")
public class Game2048Controller {
    private final Game2048SessionService sessions;
    private final IdempotentRequestExecutor idempotent;
    private final GameRoomService roomService;

    public Game2048Controller(Game2048SessionService sessions,
                              IdempotentRequestExecutor idempotent,
                              GameRoomService roomService) {
        this.sessions = sessions;
        this.idempotent = idempotent;
        this.roomService = roomService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Game2048State createSession() {
        return sessions.createSession();
    }

    @GetMapping("/{sessionId}")
    public Game2048State state(@PathVariable("sessionId") String sessionId) {
        return sessions.state(sessionId);
    }

    @PostMapping("/{sessionId}/moves")
    public Game2048State move(
            @PathVariable("sessionId") String sessionId,
            @RequestBody MoveRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        Game2048State state = idempotent.execute("2048:move", sessionId, idKey, Game2048State.class,
                () -> sessions.move(sessionId, request.direction()));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/reset")
    public Game2048State reset(
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        Game2048State state = idempotent.execute("2048:reset", sessionId, idKey, Game2048State.class,
                () -> sessions.reset(sessionId));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @DeleteMapping("/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeSession(@PathVariable("sessionId") String sessionId) {
        sessions.closeSession(sessionId);
    }

    public record MoveRequest(MoveDirection direction) {}
}
