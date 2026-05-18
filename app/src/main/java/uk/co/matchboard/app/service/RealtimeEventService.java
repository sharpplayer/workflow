package uk.co.matchboard.app.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import uk.co.matchboard.app.model.event.JobPartChangedEvent;
import uk.co.matchboard.app.model.event.ScheduleChangedEvent;
import uk.co.matchboard.app.model.job.JobPartParam;
import uk.co.matchboard.app.model.job.JobWithOnePart;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

@Service
public class RealtimeEventService {

    private static final long SSE_TIMEOUT_MS = 30L * 60L * 1000L;
    private static final Pattern ROLE_PATTERN = Pattern.compile("^(SIGN|AWAIT)\\((.+)\\)$");

    private final AtomicLong nextEmitterId = new AtomicLong();
    private final AtomicLong nextEventId = new AtomicLong();
    private final Map<Long, SseEmitter> scheduleEmitters = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, SseEmitter>> jobPartEmitters = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatExecutor = Executors.newSingleThreadScheduledExecutor();

    @PostConstruct
    public void startHeartbeat() {
        heartbeatExecutor.scheduleAtFixedRate(this::sendHeartbeat, 15, 15, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stopHeartbeat() {
        heartbeatExecutor.shutdownNow();
    }

    public SseEmitter subscribeSchedule() {
        long id = nextEmitterId.incrementAndGet();
        SseEmitter emitter = createEmitter(() -> scheduleEmitters.remove(id));
        scheduleEmitters.put(id, emitter);
        send(emitter, "connected", Map.of("type", "CONNECTED"));
        return emitter;
    }

    public SseEmitter subscribeJobPart(int jobId, int jobPartId) {
        long id = nextEmitterId.incrementAndGet();
        String key = jobPartKey(jobId, jobPartId);
        SseEmitter emitter = createEmitter(() -> removeJobPartEmitter(key, id));
        jobPartEmitters.computeIfAbsent(key, _ -> new ConcurrentHashMap<>()).put(id, emitter);
        send(emitter, "connected", Map.of("type", "CONNECTED"));
        return emitter;
    }

    public void publishJobChanged(JobWithOnePart job) {
        publishScheduleChanged(toScheduleEvent(job));
        publishJobPartChanged(toJobPartEvent(job));
    }

    public void publishScheduleChanged(ScheduleChangedEvent event) {
        scheduleEmitters.forEach((id, emitter) -> {
            if (!send(emitter, "schedule", event)) {
                scheduleEmitters.remove(id);
            }
        });
    }

    public void publishJobPartChanged(JobPartChangedEvent event) {
        Map<Long, SseEmitter> emitters = jobPartEmitters.get(
                jobPartKey(event.jobId(), event.jobPartId()));

        if (emitters == null) {
            return;
        }

        emitters.forEach((id, emitter) -> {
            if (!send(emitter, "job-part", event)) {
                removeJobPartEmitter(jobPartKey(event.jobId(), event.jobPartId()), id);
            }
        });
    }

    private SseEmitter createEmitter(Runnable cleanup) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(_ -> cleanup.run());
        return emitter;
    }

    private boolean send(SseEmitter emitter, String eventName, Object data) {
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(nextEventId.incrementAndGet()))
                        .name(eventName)
                        .data(data));
            }
            return true;
        } catch (IOException | IllegalStateException ex) {
            return false;
        }
    }

    private void sendHeartbeat() {
        Map<String, String> heartbeat = Map.of("type", "HEARTBEAT");

        scheduleEmitters.forEach((id, emitter) -> {
            if (!send(emitter, "heartbeat", heartbeat)) {
                scheduleEmitters.remove(id);
            }
        });

        jobPartEmitters.forEach((key, emitters) ->
                emitters.forEach((id, emitter) -> {
                    if (!send(emitter, "heartbeat", heartbeat)) {
                        removeJobPartEmitter(key, id);
                    }
                }));
    }

    private void removeJobPartEmitter(String key, long id) {
        Map<Long, SseEmitter> emitters = jobPartEmitters.get(key);
        if (emitters == null) {
            return;
        }

        emitters.remove(id);

        if (emitters.isEmpty()) {
            jobPartEmitters.remove(key);
        }
    }

    private ScheduleChangedEvent toScheduleEvent(JobWithOnePart job) {
        return new ScheduleChangedEvent(
                "SCHEDULE_CHANGED",
                job.id(),
                job.part().jobPartId(),
                null,
                sortedDistinct(job.part().machineIds()),
                getRoles(job.part().params()),
                true
        );
    }

    private JobPartChangedEvent toJobPartEvent(JobWithOnePart job) {
        return new JobPartChangedEvent(
                "JOB_PART_CHANGED",
                job.id(),
                job.part().jobPartId(),
                job.activePhase(),
                job.part().status()
        );
    }

    private List<Integer> sortedDistinct(List<Integer> values) {
        if (values == null) {
            return List.of();
        }

        return values.stream()
                .distinct()
                .sorted()
                .toList();
    }

    private List<String> getRoles(List<JobPartParam> params) {
        if (params == null) {
            return List.of();
        }

        Set<String> roles = ConcurrentHashMap.newKeySet();

        for (JobPartParam param : params) {
            String config = param.config();
            if (config == null) {
                continue;
            }

            Matcher matcher = ROLE_PATTERN.matcher(config.trim());
            if (matcher.matches()) {
                roles.add(matcher.group(2).trim());
            }
        }

        List<String> sorted = new ArrayList<>(roles);
        sorted.sort(Comparator.naturalOrder());
        return sorted;
    }

    private String jobPartKey(int jobId, int jobPartId) {
        return jobId + ":" + jobPartId;
    }
}
