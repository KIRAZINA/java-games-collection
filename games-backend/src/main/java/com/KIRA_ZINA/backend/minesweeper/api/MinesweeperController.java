package com.KIRA_ZINA.backend.minesweeper.api;

import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperState;
import com.KIRA_ZINA.backend.minesweeper.service.MinesweeperSessionService;
import com.KIRA_ZINA.backend.common.GameRoomService;
import com.KIRA_ZINA.backend.common.idempotency.IdempotentRequestExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/minesweeper/sessions")
public class MinesweeperController {
    private final MinesweeperSessionService sessions;
    private final IdempotentRequestExecutor idempotent;
    private final GameRoomService roomService;

    public MinesweeperController(MinesweeperSessionService sessions,
                                 IdempotentRequestExecutor idempotent,
                                 GameRoomService roomService) {
        this.sessions = sessions;
        this.idempotent = idempotent;
        this.roomService = roomService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MinesweeperState createSession(@RequestBody(required = false) CreateSessionRequest request) {
        return sessions.createSession(
                request == null ? null : request.rows(),
                request == null ? null : request.cols(),
                request == null ? null : request.mines()
        );
    }

    @GetMapping("/{sessionId}")
    public MinesweeperState state(@PathVariable("sessionId") String sessionId) {
        return sessions.state(sessionId);
    }

    @PostMapping("/{sessionId}/open")
    public MinesweeperState open(
            @PathVariable("sessionId") String sessionId,
            @RequestBody CellActionRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        MinesweeperState state = idempotent.execute("minesweeper:open", sessionId, idKey, MinesweeperState.class,
                () -> sessions.open(sessionId, request.row(), request.col()));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/flag")
    public MinesweeperState toggleFlag(
            @PathVariable("sessionId") String sessionId,
            @RequestBody CellActionRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        MinesweeperState state = idempotent.execute("minesweeper:flag", sessionId, idKey, MinesweeperState.class,
                () -> sessions.toggleFlag(sessionId, request.row(), request.col()));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/reset")
    public MinesweeperState reset(
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        MinesweeperState state = idempotent.execute("minesweeper:reset", sessionId, idKey, MinesweeperState.class,
                () -> sessions.reset(sessionId));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @PostMapping("/{sessionId}/next-board")
    public MinesweeperState nextBoard(
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idKey) throws Exception {
        MinesweeperState state = idempotent.execute("minesweeper:next-board", sessionId, idKey, MinesweeperState.class,
                () -> sessions.nextBoard(sessionId));
        roomService.broadcastSessionState(sessionId);
        return state;
    }

    @DeleteMapping("/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeSession(@PathVariable("sessionId") String sessionId) {
        sessions.closeSession(sessionId);
    }

    public record CreateSessionRequest(Integer rows, Integer cols, Integer mines) {}
    public record CellActionRequest(int row, int col) {}
}
