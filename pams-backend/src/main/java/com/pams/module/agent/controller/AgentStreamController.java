package com.pams.module.agent.controller;

import com.pams.common.BizException;
import com.pams.module.agent.stream.AgentSseStreams;
import com.pams.security.LoginUser;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class AgentStreamController {
    private final AgentSseStreams streams;

    public AgentStreamController(AgentSseStreams streams) {
        this.streams = streams;
    }

    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void disconnected() {
        // The response was already closed by the client.
    }

    @GetMapping(value = "/api/agent/streams/{streamId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events(@PathVariable String streamId,
                                            @RequestHeader(value = "Last-Event-ID", defaultValue = "0") String lastEventId,
                                            @RequestHeader("Authorization") String token,
                                            @AuthenticationPrincipal LoginUser user) {
        int cursor;
        try {
            cursor = Integer.parseInt(lastEventId);
            if (cursor < 0) return ResponseEntity.badRequest().build();
        } catch (NumberFormatException invalid) {
            return ResponseEntity.badRequest().build();
        }
        try {
            return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                    .header("Cache-Control", "no-store, no-transform")
                    .header("X-Accel-Buffering", "no")
                    .body(streams.open(streamId, cursor, user, token));
        } catch (BizException rejected) {
            return ResponseEntity.status(rejected.getCode()).build();
        }
    }
}
