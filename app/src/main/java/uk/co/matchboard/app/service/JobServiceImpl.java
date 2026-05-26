package uk.co.matchboard.app.service;

import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.core.io.UrlResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import uk.co.matchboard.app.exception.InvalidCustomerException;
import uk.co.matchboard.app.exception.InvalidJobException;
import uk.co.matchboard.app.exception.InvalidPathException;
import uk.co.matchboard.app.exception.InvalidRoleException;
import uk.co.matchboard.app.exception.InvalidSignOffException;
import uk.co.matchboard.app.functional.OptionalResult;
import uk.co.matchboard.app.functional.Result;
import uk.co.matchboard.app.functional.TryUtils;
import uk.co.matchboard.app.model.config.ConfigValuePair;
import uk.co.matchboard.app.model.config.Customer;
import uk.co.matchboard.app.model.config.KeyValuePair;
import uk.co.matchboard.app.model.job.CreateJob;
import uk.co.matchboard.app.model.job.CreateJobPart;
import uk.co.matchboard.app.model.job.CreateSchedule;
import uk.co.matchboard.app.model.job.CreateScheduledJobPart;
import uk.co.matchboard.app.model.job.Job;
import uk.co.matchboard.app.model.job.JobActivityViews;
import uk.co.matchboard.app.model.job.JobPartParam;
import uk.co.matchboard.app.model.job.JobPartPhase;
import uk.co.matchboard.app.model.job.JobStatus;
import uk.co.matchboard.app.model.job.JobViews;
import uk.co.matchboard.app.model.job.JobWithOnePart;
import uk.co.matchboard.app.model.job.PhotoView;
import uk.co.matchboard.app.model.job.SchedulableJobParts;
import uk.co.matchboard.app.model.job.ScheduleDelayViews;
import uk.co.matchboard.app.model.job.ScheduleSummary;
import uk.co.matchboard.app.model.job.ScheduleViews;
import uk.co.matchboard.app.model.job.ScheduledJobPartParam;
import uk.co.matchboard.app.model.job.ScheduledJobPartViews;
import uk.co.matchboard.app.model.job.ScheduledJobPhase;
import uk.co.matchboard.app.model.job.ScheduledJobPhases;
import uk.co.matchboard.app.model.job.UpdateJob;
import uk.co.matchboard.app.model.product.Machine;
import uk.co.matchboard.app.model.product.PhaseParamEvaluatorInput;
import uk.co.matchboard.app.model.product.PhaseSignOff;
import uk.co.matchboard.app.model.user.LoginUser;

@Service
public class JobServiceImpl implements JobService {

    private static final int SCHEDULE_LOOKBACK_DAYS = 3;
    private static final String CONFIG_PALLET_NAME_FORMAT = "PALLETNAMEFORMAT";
    private static final String CONFIG_RESCHEDULE_ROLES = "RESCHEDULEROLES";
    private static final String DEFAULT_PALLET_NAME_FORMAT = "{LETTER}";
    private static final int RESCHEDULE_UNLOCK_SECONDS = 10 * 60;

    public enum RoleMatch {
        NOT_THIS_ROLE,
        YES,
        NONE
    }

    private record PartPhaseKey(int jobId, int partNumber, int phaseNumber, int jobPartId,
                                int jobPartPhaseId, Integer machineId) {

    }

    private record ScheduleParamsForRole(
            LinkedHashMap<PartPhaseKey, List<ScheduledJobPartParam>> groups,
            Map<Integer, ScheduleSummary> scheduleSummary,
            Map<Integer, String> machineNames) {

    }

    private record RescheduleUnlock(String username, String role, int userId, Instant expiresAt) {

    }

    private final DatabaseService databaseService;

    private final ConfigurationService configurationService;

    private final RealtimeEventService realtimeEventService;

    private final UserService userService;

    private final Map<String, RescheduleUnlock> rescheduleUnlocks = new ConcurrentHashMap<>();

    public JobServiceImpl(DatabaseService databaseService,
            ConfigurationService configurationService,
            RealtimeEventService realtimeEventService,
            UserService userService) {
        this.databaseService = databaseService;
        this.configurationService = configurationService;
        this.realtimeEventService = realtimeEventService;
        this.userService = userService;
    }

    @Override
    public Result<Job> findJob(int jobId) {
        return databaseService.findJob(jobId).fold(Result::of, Result::failure,
                () -> Result.failure(new InvalidJobException(jobId)));
    }

    @Override
    public Result<Job> createJob(CreateJob job) {
        Result<Job> result = validateCallOffDirection(job.callOff(), job.parts(), 0)
                .flatMap(_ -> resolveJobStatus(job.customer(), job.callOff(), job.paymentConfirmed()))
                .flatMap(jobStatus -> databaseService.createJob(job,
                        part -> getSchedulableStatus(part, jobStatus).getCode(),
                        (_, _) -> JobStatus.AWAITING.getCode(),
                        this::evaluator,
                        this::getInitialPalletName,
                        jobStatus.getCode()));

        result.ifSuccess(_ -> realtimeEventService.publishScheduleChanged(
                uk.co.matchboard.app.model.event.ScheduleChangedEvent.all()));
        return result;
    }

    @Override
    public Result<Job> updateJob(UpdateJob job) {
        Result<Job> result = validateCallOffDirection(job.callOff(), job.parts(), job.jobId())
                .flatMap(_ -> resolveJobStatus(job.customer(), job.callOff(), job.paymentConfirmed()))
                .flatMap(jobStatus -> databaseService.updateJob(job,
                        part -> getSchedulableStatus(part, jobStatus).getCode(),
                        (_, _) -> JobStatus.AWAITING.getCode(),
                        this::evaluator,
                        this::getInitialPalletName,
                        jobStatus.getCode()));

        result.ifSuccess(_ -> realtimeEventService.publishScheduleChanged(
                uk.co.matchboard.app.model.event.ScheduleChangedEvent.all()));
        return result;
    }

    private Result<JobStatus> resolveJobStatus(Integer customerId, boolean callOff,
            OffsetDateTime paymentConfirmed) {
        OptionalResult<Customer> optCustomer = OptionalResult.empty();
        if (customerId != null) {
            optCustomer = databaseService.findCustomer(customerId);
            Result<Customer> customerResult = optCustomer.fold(Result::of, Result::failure,
                    () -> Result.failure(new InvalidCustomerException(customerId)));
            if (customerResult.isFaulted()) {
                return customerResult.cast();
            }
        }

        return optCustomer.flatMapResult(customer -> {
            if (customer == null && !callOff) {
                return Result.of(JobStatus.SAVED);
            }

            if (customer != null && customer.proforma() && paymentConfirmed == null) {
                return Result.of(JobStatus.AWAITING_PAYMENT);
            }

            return Result.of(JobStatus.SCHEDULABLE);
        });
    }

    private Result<Boolean> validateCallOffDirection(boolean callOff, List<CreateJobPart> parts,
            int jobId) {
        if (callOff && parts != null && parts.stream().anyMatch(CreateJobPart::fromCallOff)) {
            return Result.failure(new InvalidJobException(jobId,
                    "A call off job cannot include parts allocated from call off stock."));
        }

        return Result.of(true);
    }

    private static JobStatus getSchedulableStatus(CreateJobPart p, JobStatus jobStatus) {
        if (!p.materialAvailable()) {
            return JobStatus.AWAITING_MATERIAL;
        }
        return jobStatus;
    }

    @Override
    public Result<SchedulableJobParts> getSchedulable() {
        return databaseService.getSchedulable()
                .map(SchedulableJobParts::new);
    }

    @Override
    public Result<ScheduledJobPhases> getSchedule(String date, String role) {
        return getScheduleParamsFor(date).map(
                params -> params.groups().entrySet().stream().filter(entry -> entry.getValue().stream().anyMatch(r ->
                                r.paramConfig() != null
                                        && isForRole(r.paramConfig(), role)
                                        && isPhaseRunInput(r.paramInput())
                        ))
                        .map(entry -> {
                            List<ScheduledJobPartParam> group = entry.getValue();
                            ScheduledJobPartParam r = group.getFirst();
                            ScheduleSummary s = params.scheduleSummary().get(r.jobPartId());
                            return new ScheduledJobPhase(
                                    r.jobId(),
                                    r.jobNumber(),
                                    r.jobParts(),
                                    r.jobPartId(),
                                    r.partNumber(),
                                    r.name(),
                                    r.oldName(),
                                    r.quantity(),
                                    r.status(),
                                    r.phaseDescription(),
                                    r.jobPartPhaseId(),
                                    r.phaseNumber(),
                                    r.specialInstruction(),
                                    r.phaseStatus(),
                                    entry.getKey().machineId(),
                                    getMachineName(entry.getKey().machineId(), params.machineNames()),
                                    s == null ? null : s.minPlannedTime(),
                                    s == null ? null : s.minActualStartTime()
                            );
                        })
                        .toList()).map(ScheduledJobPhases::new);
    }

    @Override
    public Result<ScheduleViews> getSchedules(String fromDate, String toDate, int limit) {
        Result<LocalDate> from = parseOptionalDate(fromDate);
        Result<LocalDate> to = parseOptionalDate(toDate);

        return Result.combine(from, to, DateRange::new)
                .flatMap(range -> databaseService.getSchedules(range.from(), range.to(), limit))
                .map(ScheduleViews::new);
    }

    @Override
    public Result<ScheduleDelayViews> getScheduleDelays(String toDelayedAt, int limit) {
        return parseOptionalDateTime(toDelayedAt)
                .flatMap(to -> databaseService.getScheduleDelays(to, limit))
                .map(ScheduleDelayViews::new);
    }

    @Override
    public Result<ScheduledJobPartViews> getScheduleForMachine(String date, int machine) {
        Result<LocalDate> toDate;
        if (date == null) {
            toDate = Result.of(LocalDate.now());
        } else {
            toDate = TryUtils.tryCatch(() -> LocalDate.parse(date));
        }
        return toDate.flatMap(
                        d -> {
                            LocalDate fromDate = null;
                            if (date != null) {
                                fromDate = d;
                            }
                            return databaseService.getScheduleForMachine(machine, fromDate, d,
                                    SCHEDULE_LOOKBACK_DAYS);
                        })
                .map(ScheduledJobPartViews::new);
    }

    @Override
    public Result<ScheduledJobPartViews> getScheduleForDate(String date) {
        return TryUtils.tryCatch(() -> LocalDate.parse(date))
                .flatMap(databaseService::getScheduleForDate)
                .map(ScheduledJobPartViews::new);
    }

    private record DateRange(LocalDate from, LocalDate to) {

    }

    private Result<LocalDate> parseOptionalDate(String date) {
        return date == null ? Result.of(null) : TryUtils.tryCatch(() -> LocalDate.parse(date));
    }

    private Result<OffsetDateTime> parseOptionalDateTime(String dateTime) {
        return dateTime == null ? Result.of(null) : TryUtils.tryCatch(() -> OffsetDateTime.parse(dateTime));
    }

    private Result<ScheduleParamsForRole> getScheduleParamsFor(
            String date) {
        LocalDate fromDate = null;
        LocalDate toDate;
        if (date == null) {
            toDate = LocalDate.now(ZoneOffset.UTC);
        } else {
            toDate = LocalDate.parse(date);
            fromDate = toDate;
        }

        return databaseService.getScheduleForRole(fromDate, toDate)
                .flatMap(schedule -> databaseService.getAllMachines().map(machines -> {

                    Map<Integer, ScheduleSummary> summary = schedule.scheduleSummary();
                    Map<Integer, String> machineNames = machines.stream()
                            .collect(Collectors.toMap(Machine::id, Machine::name));

                    LinkedHashMap<PartPhaseKey, List<ScheduledJobPartParam>> groups = schedule.params().stream()
                            .sorted(Comparator
                                    .comparing((ScheduledJobPartParam r) ->
                                            r.phaseStatus() == JobStatus.COMPLETED.getCode() ? 1 : 0)
                                    .thenComparing(r -> {
                                        ScheduleSummary s = summary.get(r.jobPartId());

                                        if (s == null) {
                                            return OffsetDateTime.MAX;
                                        }

                                        return r.phaseStatus() == JobStatus.COMPLETED.getCode()
                                                ? s.minPlannedTime()
                                                : s.maxPlannedTime();
                                    }))
                            .collect(Collectors.groupingBy(
                                    r -> new PartPhaseKey(
                                            r.jobId(),
                                            r.partNumber(),
                                            r.phaseNumber(),
                                            r.jobPartId(),
                                            r.jobPartPhaseId(),
                                            r.machineId()
                                    ),
                                    LinkedHashMap::new,
                                    Collectors.toList()
                            ));

                    return new ScheduleParamsForRole(groups, schedule.scheduleSummary(), machineNames);
                }));
    }

    private boolean isPhaseRunInput(Integer input) {
        // Input can be null if the phase does have any params (yet)
        return input != null && input == ConfigurationServiceImpl.INPUT_PHASE_RUN;
    }

    private String getMachineName(Integer machineId, Map<Integer, String> machineNames) {
        if (machineId == null) {
            return null;
        }

        return machineNames.getOrDefault(machineId, "Machine " + machineId);
    }

    private boolean isForRole(String config, String role) {
        return getRequestedRoles(role).stream().anyMatch(r -> config.contains("(" + r + ")"));
    }

    private List<String> getRequestedRoles(String role) {
        if (role == null || role.isBlank()) {
            return List.of();
        }

        return Stream.of(role.split(","))
                .map(String::trim)
                .filter(r -> !r.isEmpty())
                .toList();
    }

    @Override
    public Result<Boolean> createSchedule(CreateSchedule schedule, String deviceId) {
        Result<Boolean> result = getRescheduleUserId(schedule, deviceId)
                .flatMap(delayedByUserId -> databaseService.createSchedule(schedule.jobParts(),
                        this::evaluator,
                        this::getInitialPalletName,
                        delayedByUserId,
                        schedule.delayReason()));

        result.ifSuccess(_ -> realtimeEventService.publishScheduleChanged(
                uk.co.matchboard.app.model.event.ScheduleChangedEvent.all()));
        result.ifSuccess(_ -> {
            if (isReschedule(schedule)) {
                clearRescheduleUnlock(deviceId);
            }
        });
        return result;
    }

    @Override
    public Result<Boolean> unlockScheduleReschedule(LoginUser loginUser, String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return Result.failure(new InvalidRoleException("none", CONFIG_RESCHEDULE_ROLES));
        }

        return getAllowedRescheduleRoles()
                .flatMap(allowedRoles -> userService.login(
                                loginUser.username(),
                                loginUser.password(),
                                loginUser.role())
                        .flatMap(user -> {
                            String role = loginUser.role().trim().toUpperCase();
                            boolean allowed = allowedRoles.contains(role);

                            if (!allowed) {
                                return Result.failure(new InvalidRoleException(
                                        loginUser.role(),
                                        CONFIG_RESCHEDULE_ROLES));
                            }

                            rescheduleUnlocks.put(normalizeDeviceId(deviceId),
                                    new RescheduleUnlock(
                                            user.username(),
                                            role,
                                            user.id(),
                                            Instant.now().plusSeconds(RESCHEDULE_UNLOCK_SECONDS)));
                            return Result.of(true);
                        }));
    }

    private Result<Integer> getRescheduleUserId(CreateSchedule schedule, String deviceId) {
        if (!isReschedule(schedule)) {
            return Result.of(null);
        }

        if (deviceId == null || deviceId.isBlank()) {
            return Result.failure(new InvalidRoleException("none", CONFIG_RESCHEDULE_ROLES));
        }

        if (schedule.delayReason() == null || schedule.delayReason().isBlank()) {
            return Result.failure(new InvalidSignOffException("Delay reason is required."));
        }

        return getAllowedRescheduleRoles()
                .flatMap(allowedRoles -> {
                    var unlock = rescheduleUnlocks.get(normalizeDeviceId(deviceId));

                    if (unlock == null || unlock.expiresAt().isBefore(Instant.now())) {
                        clearRescheduleUnlock(deviceId);
                        return Result.failure(new InvalidRoleException(
                                "none",
                                CONFIG_RESCHEDULE_ROLES));
                    }

                    if (!allowedRoles.contains(unlock.role())) {
                        return Result.failure(new InvalidRoleException(
                                unlock.role(),
                                CONFIG_RESCHEDULE_ROLES));
                    }

                    if (schedule.delayUser() != null
                            && !schedule.delayUser().isBlank()
                            && !unlock.username().equalsIgnoreCase(schedule.delayUser().trim())) {
                        return Result.failure(new InvalidRoleException(
                                schedule.delayUser(),
                                CONFIG_RESCHEDULE_ROLES));
                    }

                    return Result.of(unlock.userId());
                });
    }

    private boolean isReschedule(CreateSchedule schedule) {
        return schedule.jobParts() != null
                && schedule.jobParts().stream().anyMatch(jobPart -> jobPart.operationId() != null);
    }

    private String normalizeDeviceId(String deviceId) {
        return deviceId == null ? "" : deviceId.trim();
    }

    private void clearRescheduleUnlock(String deviceId) {
        rescheduleUnlocks.remove(normalizeDeviceId(deviceId));
    }

    @SuppressWarnings("unchecked")
    private Result<Set<String>> getAllowedRescheduleRoles() {
        return configurationService.getConfig(CONFIG_RESCHEDULE_ROLES)
                .fold(
                        config -> Result.of(((List<KeyValuePair>) config.value()).stream()
                                .map(item -> item.value().trim().toUpperCase())
                                .filter(role -> !role.isBlank())
                                .collect(Collectors.toSet())),
                        _ -> Result.of(Set.of(UserServiceImpl.LOGIN_ADMIN))
                );
    }

    @Override
    public Result<JobActivityViews> getJobActivity() {
        return databaseService.getJobActivity(
                        LocalDate.now(ZoneOffset.UTC).plusDays(1),
                        SCHEDULE_LOOKBACK_DAYS
                )
                .map(JobActivityViews::new);
    }

    private ConfigValuePair evaluator(PhaseParamEvaluatorInput phaseParamEvaluatorInput) {
        if ((phaseParamEvaluatorInput.input() == ConfigurationServiceImpl.INPUT_JOB_CREATE)
                || (phaseParamEvaluatorInput.input() == ConfigurationServiceImpl.INPUT_AT_SCHEDULE)
                || phaseParamEvaluatorInput.paramConfig().startsWith("CHECK(")
                || phaseParamEvaluatorInput.paramConfig().startsWith("RANGE(")) {
            return configurationService.resolveConfig(phaseParamEvaluatorInput);
        }
        return new ConfigValuePair(phaseParamEvaluatorInput.paramConfig(), null);
    }

    @Override
    public OptionalResult<JobWithOnePart> nextJob(String role) {
        OptionalResult<JobWithOnePart> result = getScheduleParamsFor(null).flatMapOptional(params -> {
            List<Integer> phasesToMarkDone = new ArrayList<>();
            PartPhaseKey startPhaseKey = null;
            PartPhaseKey nextJobKey = null;

            Integer lastJobId = null;
            boolean phaseRequiredSignOff = false;
            boolean jobStarted = false;
            for (Entry<PartPhaseKey, List<ScheduledJobPartParam>> entry : params.groups().entrySet()) {
                if (lastJobId == null || lastJobId != entry.getKey().jobId()) {
                    lastJobId = entry.getKey().jobId();
                    phaseRequiredSignOff = false;
                    jobStarted = false;
                }
                if (!entry.getValue().isEmpty() && isPhaseNotCompleted(
                        JobStatus.fromCode(entry.getValue().getFirst().phaseStatus()))) {
                    RoleMatch groupMatch = classifyPhase(entry.getValue(), role);
                    if (groupMatch == RoleMatch.NONE && !phaseRequiredSignOff) {
                        phasesToMarkDone.add(entry.getValue().getFirst().jobPhaseId());
                        continue;
                    }
                    phaseRequiredSignOff = true;
                    if (!isPhaseStarted(
                            JobStatus.fromCode(entry.getValue().getFirst().phaseStatus()))
                    ) {
                        if (!jobStarted && startPhaseKey == null) {
                            startPhaseKey = entry.getKey();
                        }
                    } else {
                        jobStarted = true;
                    }

                    if (groupMatch == RoleMatch.YES) {
                        nextJobKey = entry.getKey();
                        break;
                    }
                }
            }

            Integer nextPhaseId = null;
            if (nextJobKey != null) {
                nextPhaseId = nextJobKey.jobPartPhaseId();
            }
            if (startPhaseKey != null) {
                var job = databaseService.completePhasesAndStart(phasesToMarkDone,
                        startPhaseKey.jobPartId(),
                        nextPhaseId);
                if (nextJobKey != null && startPhaseKey.jobId() == nextJobKey.jobId()) {
                    return job;
                }
            }
            if (nextJobKey == null) {
                return OptionalResult.empty();
            }
            if (!jobStarted) {
                return databaseService.completePhasesAndStart(phasesToMarkDone,
                        nextJobKey.jobPartId(),
                        nextPhaseId);
            }
            return databaseService.getJobWithOnePart(nextJobKey.jobId(),
                    nextJobKey.jobPartId(), null, nextPhaseId);
        });

        result.fold(job -> {
            realtimeEventService.publishJobChanged(job);
            return job;
        }, _ -> null, () -> null);
        return result;
    }

    @Override
    public OptionalResult<JobWithOnePart> getJobWithOnePart(int jobId, int jobPartId,
            Integer activePhaseId) {
        return databaseService.getJobWithOnePart(jobId, jobPartId, null, activePhaseId);
    }

    private boolean isPhaseStarted(JobStatus phaseStatus) {
        return phaseStatus == JobStatus.STARTED || phaseStatus == JobStatus.READY;
    }

    private boolean isPhaseNotCompleted(JobStatus phaseStatus) {
        return phaseStatus != JobStatus.COMPLETED;
    }

    @Override
    public OptionalResult<JobWithOnePart> signOff(PhaseSignOff completion) {

        OptionalResult<JobWithOnePart> result = databaseService.getJobPartParams(
                        completion.paramData().keySet().stream().toList()
                                .getFirst()).flatMap(ps -> validateCanSign(ps, completion.role()))
                .flatMapOptional(_ -> databaseService.signOff(completion.paramData(),
                        completion.operationId(), completion.firstOffQc()))
                .fold(j -> {
                    if (completion.rpi() != null) {
                        return addRpi(j, completion.rpi()).fold(
                                _ -> databaseService.getJobWithOnePart(
                                        j.id(),
                                        j.part().jobPartId(),
                                        null,
                                        j.activePhase()
                                ),
                                OptionalResult::failure
                        );
                    }
                    return OptionalResult.of(j);
                }, OptionalResult::failure, OptionalResult::empty);

        result.fold(job -> {
            realtimeEventService.publishJobChanged(job);
            return job;
        }, _ -> null, () -> null);
        return result;
    }

    @Override
    public Result<JobViews> getJobs(Long toNumber, int count) {
        return databaseService.getJobs(toNumber, count).map(JobViews::new);
    }

    @Override
    public OptionalResult<JobWithOnePart> createRpi(int jobId, int jobPartId, String rpi) {
        OptionalResult<JobWithOnePart> result = databaseService.getJobWithOnePart(jobId, jobPartId, null, null)
                .flatMap(j -> addRpi(j, rpi).fold(
                        _ -> databaseService.getJobWithOnePart(jobId, jobPartId, null, null),
                        OptionalResult::failure
                ));

        result.fold(job -> {
            realtimeEventService.publishJobChanged(job);
            return job;
        }, _ -> null, () -> null);
        return result;
    }

    @Override
    public OptionalResult<JobWithOnePart> createPallet(int jobId, int jobPartId, String pallet) {
        return createPalletWithNameProvider(jobId, jobPartId, _ -> pallet);
    }

    private OptionalResult<JobWithOnePart> createPalletWithNameProvider(int jobId, int jobPartId,
            Function<JobWithOnePart, String> palletNameProvider) {
        OptionalResult<JobWithOnePart> result = databaseService.getJobWithOnePart(jobId, jobPartId, null, null)
                .flatMap(existingJob -> {
                    Integer activePhaseId = existingJob.part().phases().stream()
                            .filter(phase -> isPhaseStarted(JobStatus.fromCode(phase.status())))
                            .map(JobPartPhase::phaseId)
                            .findFirst()
                            .orElse(existingJob.activePhase());
                    String pallet = palletNameProvider.apply(existingJob);

                    return databaseService.createPallet(jobId, pallet, this::evaluator)
                            .flatMapOptional(_ -> databaseService.getJobWithOnePart(
                                    jobId,
                                    jobPartId,
                                    null,
                                    activePhaseId
                            ));
                });

        result.fold(job -> {
            realtimeEventService.publishJobChanged(job);
            return job;
        }, _ -> null, () -> null);
        return result;
    }

    @Override
    public OptionalResult<JobWithOnePart> createNextPallet(int jobId, int jobPartId) {
        return createPalletWithNameProvider(jobId, jobPartId, this::getNextPalletName);
    }

    private String getInitialPalletName(CreateScheduledJobPart jobPart) {
        return databaseService.findJob(jobPart.jobId())
                .fold(
                        job -> getInitialPalletName(job.number()),
                        _ -> formatPalletName(0, 0),
                        () -> formatPalletName(0, 0)
                );
    }

    private String getInitialPalletName(long jobNumber) {
        return formatPalletName(jobNumber, 0);
    }

    private String getNextPalletName(JobWithOnePart job) {
        int nextIndex = (int) job.part().params().stream()
                .filter(param -> isPalletParam(job, param))
                .map(param -> param.pack() == null ? "" : param.pack().trim())
                .filter(pack -> !pack.isBlank())
                .distinct()
                .count();

        return formatPalletName(job.number(), nextIndex);
    }

    private boolean isPalletParam(JobWithOnePart job, JobPartParam param) {
        return job.part().phases().stream()
                .anyMatch(phase -> phase.phaseId() == param.partPhaseId()
                        && (phase.phaseUsage() & ProductServiceImpl.USAGE_PER_PALLET) > 0);
    }

    private String formatPalletName(long jobNumber, int index) {
        String letter = toPalletLetters(index);
        String jobNumberText = jobNumber <= 0 ? "" : Long.toString(jobNumber);
        String jobRef = jobNumber <= 0
                ? ""
                : String.format("%03d", jobNumber % 1000);

        return getPalletNameFormat()
                .replace("{LETTER}", letter)
                .replace("{PALLET}", letter)
                .replace("{JOB_NUMBER}", jobNumberText)
                .replace("{JOBNO}", jobNumberText)
                .replace("{JOB_REF}", jobRef)
                .replace("{JOBREF}", jobRef)
                .trim();
    }

    private String getPalletNameFormat() {
        return configurationService.getConfig(CONFIG_PALLET_NAME_FORMAT)
                .fold(
                        response -> response.value() instanceof String value && !value.isBlank()
                                ? value.trim().toUpperCase()
                                : DEFAULT_PALLET_NAME_FORMAT,
                        _ -> DEFAULT_PALLET_NAME_FORMAT
                );
    }

    private static String toPalletLetters(int index) {
        int value = index;
        StringBuilder letters = new StringBuilder();

        do {
            letters.insert(0, (char) ('A' + (value % 26)));
            value = (value / 26) - 1;
        } while (value >= 0);

        return letters.toString();
    }

    @Override
    public OptionalResult<JobWithOnePart> deletePallet(int jobId, int jobPartId, String pallet) {
        OptionalResult<JobWithOnePart> result = databaseService.getJobWithOnePart(jobId, jobPartId, null, null)
                .flatMap(existingJob -> {
                    Integer activePhaseId = existingJob.part().phases().stream()
                            .filter(phase -> isPhaseStarted(JobStatus.fromCode(phase.status())))
                            .map(JobPartPhase::phaseId)
                            .findFirst()
                            .orElse(existingJob.activePhase());

                    return databaseService.deletePallet(jobId, pallet)
                            .flatMapOptional(_ -> databaseService.getJobWithOnePart(
                                    jobId,
                                    jobPartId,
                                    null,
                                    activePhaseId
                            ));
                });

        result.fold(job -> {
            realtimeEventService.publishJobChanged(job);
            return job;
        }, _ -> null, () -> null);
        return result;
    }

    @Override
    public Result<ConfigValuePair> createPhoto(int jobNumber, int jobPart,
            MultipartFile photo, int paramId, int phase) {
        return configurationService.getConfig("DATA").flatMap(folder ->
                TryUtils.tryCatchResult(() -> {
                            String originalFilename = photo.getOriginalFilename();
                            String extension = "";
                            if (originalFilename != null && originalFilename.contains(".")) {
                                extension = originalFilename.substring(originalFilename.lastIndexOf("."));
                            }
                            String timestamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
                                    .withZone(ZoneOffset.UTC)
                                    .format(Instant.now());

                            String randomPart = UUID.randomUUID()
                                    .toString()
                                    .replace("-", "")
                                    .substring(0, 4);

                            String filename = paramId
                                    + "_"
                                    + timestamp
                                    + "_"
                                    + randomPart
                                    + extension;

                            Path directoryPath = Paths.get(
                                    folder.value().toString(),
                                    "photos",
                                    jobNumber + "_" + jobPart + "_" + phase
                            );
                            Files.createDirectories(directoryPath);
                            Path uploadPath = directoryPath.resolve(filename);
                            Files.copy(
                                    photo.getInputStream(),
                                    uploadPath,
                                    StandardCopyOption.REPLACE_EXISTING
                            );
                            return databaseService.updateParam(paramId, jobNumber, jobPart, phase, "PHOTO",
                                    filename).map(_ -> new ConfigValuePair("PHOTO", filename));
                        }
                )
        );
    }

    private Result<JobWithOnePart> addRpi(JobWithOnePart jobWithOnePart, String rpi) {
        // Phases with RPI usage need params duplicated per rpi
        return databaseService.createRpi(jobWithOnePart, rpi).map(_ -> jobWithOnePart);
    }

    private RoleMatch classifyPhase(List<ScheduledJobPartParam> phaseParams, String role) {
        for (ScheduledJobPartParam r : phaseParams) {
            if (!isPhaseRunInput(r.paramInput())) {
                continue;
            }
            boolean myRole = r.paramConfig().endsWith("(" + role + ")");
            if (r.paramConfig().startsWith("SIGN(")) {
                if (myRole) {
                    return RoleMatch.YES;
                }
                return RoleMatch.NOT_THIS_ROLE;
            }
            if (r.paramConfig().startsWith("AWAIT(")) {
                if (myRole) {
                    return RoleMatch.YES;
                }
                return RoleMatch.NOT_THIS_ROLE;
            }
        }

        return RoleMatch.NONE;
    }

    public Result<Boolean> validateCanSign(List<JobPartParam> params, String role) {
        if (params == null || params.isEmpty()) {
            return Result.failure(new IllegalStateException("No params found"));
        }

        int firstEmptyRoleIndex = -1;

        for (int i = 0; i < params.size(); i++) {
            JobPartParam param = params.get(i);
            String config = param.config();

            if (isNonSignConfig(config)) {
                continue;
            }

            if (role.equals(extractSignRole(config)) && isBlank(param.value())) {
                firstEmptyRoleIndex = i;
                break;
            }
        }

        if (firstEmptyRoleIndex < 0) {
            return Result.failure(
                    new IllegalStateException(
                            "No unsigned AWAIT/SIGN(" + role + ") slot available"));
        }

        for (int i = 0; i < firstEmptyRoleIndex; i++) {
            JobPartParam param = params.get(i);

            if (isNonSignConfig(param.config())) {
                continue;
            }

            if (isBlank(param.value())) {
                return Result.failure(new InvalidSignOffException(
                        "Cannot sign as " + role + " before all earlier sign-offs are complete"
                ));
            }
        }

        return Result.of(true);
    }

    private boolean isNonSignConfig(String config) {
        return config == null || !(config.startsWith("AWAIT(") || config.startsWith("SIGN("))
                || !config.endsWith(")");
    }

    private String extractSignRole(String config) {
        if (config.startsWith("AWAIT(")) {
            return config.substring("AWAIT(".length(), config.length() - 1).trim();
        }
        return config.substring("SIGN(".length(), config.length() - 1).trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    @Override
    public Result<PhotoView> getPhoto(
            int jobNumber,
            int jobPart,
            int phase,
            int paramId) {

        return databaseService.getParamValue(paramId).flatMapResult(file ->
                configurationService.getConfig("DATA").flatMap(folder -> TryUtils.tryCatch(() -> {
                    Path directoryPath = Paths.get(
                            folder.value().toString(),
                            "photos",
                            jobNumber + "_" + jobPart + "_" + phase
                    );
                    Path photoPath = directoryPath.resolve(file).normalize();
                    if (!photoPath.startsWith(directoryPath)) {
                        throw new InvalidPathException(file);
                    }
                    if (!Files.exists(photoPath) || !Files.isRegularFile(photoPath)) {
                        throw new FileNotFoundException();
                    }
                    String contentType = Files.probeContentType(photoPath);

                    if (contentType == null) {
                        contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
                    }

                    return new PhotoView(new UrlResource(photoPath.toUri()), contentType);
                })));
    }
}

