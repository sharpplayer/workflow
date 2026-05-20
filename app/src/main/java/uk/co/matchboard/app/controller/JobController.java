package uk.co.matchboard.app.controller;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import uk.co.matchboard.app.exception.ExceptionHandler;
import uk.co.matchboard.app.model.job.CreateJob;
import uk.co.matchboard.app.model.job.CreateSchedule;
import uk.co.matchboard.app.model.job.UpdateJob;
import uk.co.matchboard.app.model.user.LoginUser;
import uk.co.matchboard.app.service.JobService;

@RestController
public class JobController {

    private final JobService jobService;

    public JobController(JobService jobService) {
        this.jobService = jobService;
    }

    @GetMapping("/jobs")
    public ResponseEntity<?> getJobs(@RequestParam(required = false) Long toNumber,
            @RequestParam int count) {
        return jobService.getJobs(toNumber, count)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @PostMapping("/jobs")
    public ResponseEntity<?> createJob(@RequestBody CreateJob job) {
        return jobService.createJob(job)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @PatchMapping("/jobs/{jobId}")
    public ResponseEntity<?> updateJob(@PathVariable int jobId, @RequestBody UpdateJob job) {
        UpdateJob update = new UpdateJob(
                jobId,
                job.due(),
                job.customer(),
                job.carrier(),
                job.callOff(),
                job.paymentConfirmed(),
                job.parts()
        );

        return jobService.updateJob(update)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @GetMapping("/jobs/next")
    public ResponseEntity<?> nextJob(@RequestParam String role) {
        return jobService.nextJob(role)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse,
                        () -> ResponseEntity.noContent().build());
    }

    @GetMapping("/jobs/activity")
    public ResponseEntity<?> getJobActivity() {
        return jobService.getJobActivity()
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @GetMapping("/jobs/{jobId:\\d+}")
    public ResponseEntity<?> getJob(@PathVariable int jobId) {
        return jobService.findJob(jobId)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @GetMapping("/jobs/{jobId:\\d+}/parts/{jobPartId:\\d+}")
    public ResponseEntity<?> getJobWithOnePart(
            @PathVariable int jobId,
            @PathVariable int jobPartId,
            @RequestParam(required = false) Integer activePhaseId
    ) {
        return jobService.getJobWithOnePart(jobId, jobPartId, activePhaseId)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse,
                        () -> ResponseEntity.noContent().build());
    }

    @GetMapping("/schedule")
    public ResponseEntity<?> getSchedule(
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) Integer machineId
    ) {
        if (date == null && role == null && machineId == null) {
            return jobService.getSchedulable()
                    .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
        } else if (machineId != null) {
            return jobService.getScheduleForMachine(date, machineId)
                    .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
        } else if (date != null && role == null) {
            return jobService.getScheduleForDate(date)
                    .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
        }
        return jobService.getSchedule(date, role)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @GetMapping("/schedules")
    public ResponseEntity<?> getSchedules(
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam int limit
    ) {
        return jobService.getSchedules(fromDate, toDate, limit)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @GetMapping("/schedule/delays")
    public ResponseEntity<?> getScheduleDelays(
            @RequestParam(required = false) String toDelayedAt,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return jobService.getScheduleDelays(toDelayedAt, limit)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @PostMapping("/schedule")
    public ResponseEntity<?> createSchedule(
            @CookieValue(value = DeviceController.DEVICE_COOKIE, required = false) String deviceId,
            @RequestBody CreateSchedule schedule) {
        return jobService.createSchedule(schedule, deviceId)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @PostMapping("/schedule/unlock")
    public ResponseEntity<?> unlockScheduleReschedule(
            @CookieValue(value = DeviceController.DEVICE_COOKIE, required = false) String deviceId,
            @RequestBody LoginUser loginUser) {
        return jobService.unlockScheduleReschedule(loginUser, deviceId)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);
    }

    @PostMapping("/jobs/{jobId}/part/{jobPartId}/rpi/{rpi}")
    public ResponseEntity<?> createRpi(@PathVariable int jobId, @PathVariable int jobPartId,
            @PathVariable String rpi) {
        return jobService.createRpi(jobId, jobPartId, rpi)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse,
                        () -> ResponseEntity.noContent().build());
    }

    @PostMapping("/jobs/{jobId}/part/{jobPartId}/pallet/{pallet}")
    public ResponseEntity<?> createPallet(@PathVariable int jobId, @PathVariable int jobPartId,
            @PathVariable String pallet) {
        return jobService.createPallet(jobId, jobPartId, pallet)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse,
                        () -> ResponseEntity.noContent().build());
    }

    @PostMapping("/jobs/{jobId}/part/{jobPartId}/pallet")
    public ResponseEntity<?> createNextPallet(@PathVariable int jobId,
            @PathVariable int jobPartId) {
        return jobService.createNextPallet(jobId, jobPartId)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse,
                        () -> ResponseEntity.noContent().build());
    }

    @DeleteMapping("/jobs/{jobId}/part/{jobPartId}/pallet/{pallet}")
    public ResponseEntity<?> deletePallet(@PathVariable int jobId, @PathVariable int jobPartId,
            @PathVariable String pallet) {
        return jobService.deletePallet(jobId, jobPartId, pallet)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse,
                        () -> ResponseEntity.noContent().build());
    }

    @PostMapping("/jobs/{jobNumber}/part/{jobPart}/phase/{phase}/param/{paramId}")
    public ResponseEntity<?> uploadPhoto(
            @PathVariable int jobNumber,
            @PathVariable int jobPart,
            @PathVariable int phase,
            @PathVariable int paramId,
            @RequestParam("photo") MultipartFile photo
    ) {
        return jobService.createPhoto(jobNumber, jobPart, photo, paramId, phase)
                .fold(ResponseEntity::ok, ExceptionHandler::toResponse);

    }

    @GetMapping("/jobs/{jobNumber}/part/{jobPart}/phase/{phase}/param/{paramId}")
    public ResponseEntity<?> getPhoto(
            @PathVariable int jobNumber,
            @PathVariable int jobPart,
            @PathVariable int phase,
            @PathVariable int paramId
    ) {
        return jobService.getPhoto(jobNumber, jobPart, phase, paramId)
                .fold(photoView ->
                        ResponseEntity.ok()
                                .contentType(MediaType.parseMediaType(photoView.mediaType()))
                                .body(photoView.resource()), ExceptionHandler::toResponse);

    }

}
