package uk.co.matchboard.app.controller;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import uk.co.matchboard.app.service.RealtimeEventService;

@RestController
public class RealtimeEventController {

    private final RealtimeEventService eventService;

    public RealtimeEventController(RealtimeEventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping(path = "/events/schedule", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> subscribeSchedule() {
        return sse(eventService.subscribeSchedule());
    }

    @GetMapping(path = "/events/jobs/{jobId}/parts/{jobPartId}",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> subscribeJobPart(
            @PathVariable int jobId,
            @PathVariable int jobPartId
    ) {
        return sse(eventService.subscribeJobPart(jobId, jobPartId));
    }

    private ResponseEntity<SseEmitter> sse(SseEmitter emitter) {
        return ResponseEntity.ok()
                .header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(emitter);
    }
}
