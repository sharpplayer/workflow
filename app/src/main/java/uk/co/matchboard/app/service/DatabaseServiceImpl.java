package uk.co.matchboard.app.service;

import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.upper;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.DSL.values;
import static uk.co.matchboard.generated.Sequences.JOB_NUMBER_SEQ;
import static uk.co.matchboard.generated.Tables.CARRIER;
import static uk.co.matchboard.generated.Tables.CONFIGURATION;
import static uk.co.matchboard.generated.Tables.CUSTOMER;
import static uk.co.matchboard.generated.Tables.JOB;
import static uk.co.matchboard.generated.Tables.JOB_PART;
import static uk.co.matchboard.generated.Tables.JOB_PART_OPERATION;
import static uk.co.matchboard.generated.Tables.JOB_PART_OPERATION_DELAY;
import static uk.co.matchboard.generated.Tables.JOB_PART_PARAMS;
import static uk.co.matchboard.generated.Tables.JOB_PART_PHASES;
import static uk.co.matchboard.generated.Tables.MACHINES;
import static uk.co.matchboard.generated.Tables.PHASE;
import static uk.co.matchboard.generated.Tables.PHASE_PARAM;
import static uk.co.matchboard.generated.Tables.PRODUCTS;
import static uk.co.matchboard.generated.Tables.PRODUCT_MACHINES;
import static uk.co.matchboard.generated.Tables.PRODUCT_PHASE;
import static uk.co.matchboard.generated.Tables.USERS;
import static uk.co.matchboard.generated.Tables.WASTAGE;

import jakarta.annotation.Nonnull;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.Row1;
import org.jooq.SelectOnConditionStep;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.lang.NonNull;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import uk.co.matchboard.app.exception.DataException;
import uk.co.matchboard.app.exception.DuplicateScheduleException;
import uk.co.matchboard.app.exception.InvalidJobException;
import uk.co.matchboard.app.exception.InvalidParamException;
import uk.co.matchboard.app.exception.PhaseNotCompletedException;
import uk.co.matchboard.app.functional.OptionalResult;
import uk.co.matchboard.app.functional.Result;
import uk.co.matchboard.app.functional.TryUtils;
import uk.co.matchboard.app.model.config.Carrier;
import uk.co.matchboard.app.model.config.Config;
import uk.co.matchboard.app.model.config.ConfigValuePair;
import uk.co.matchboard.app.model.config.CreateCarrier;
import uk.co.matchboard.app.model.config.Customer;
import uk.co.matchboard.app.model.job.CreateJob;
import uk.co.matchboard.app.model.job.CreateJobPart;
import uk.co.matchboard.app.model.job.CreateJobPartParam;
import uk.co.matchboard.app.model.job.CreateJobPartPhase;
import uk.co.matchboard.app.model.job.CreateScheduledJobPart;
import uk.co.matchboard.app.model.job.Job;
import uk.co.matchboard.app.model.job.JobActivityView;
import uk.co.matchboard.app.model.job.JobPart;
import uk.co.matchboard.app.model.job.JobPartParam;
import uk.co.matchboard.app.model.job.JobPartPhase;
import uk.co.matchboard.app.model.job.JobStatus;
import uk.co.matchboard.app.model.job.JobView;
import uk.co.matchboard.app.model.job.JobWithOnePart;
import uk.co.matchboard.app.model.job.ParamStatus;
import uk.co.matchboard.app.model.job.SchedulableJobPart;
import uk.co.matchboard.app.model.job.ScheduleDelayView;
import uk.co.matchboard.app.model.job.ScheduleForRole;
import uk.co.matchboard.app.model.job.ScheduleSummary;
import uk.co.matchboard.app.model.job.ScheduleView;
import uk.co.matchboard.app.model.job.ScheduledJobPartParam;
import uk.co.matchboard.app.model.job.ScheduledJobPartView;
import uk.co.matchboard.app.model.job.UpdateJob;
import uk.co.matchboard.app.model.product.CreatePhase;
import uk.co.matchboard.app.model.product.Machine;
import uk.co.matchboard.app.model.product.ParamSignOff;
import uk.co.matchboard.app.model.product.Phase;
import uk.co.matchboard.app.model.product.PhaseParam;
import uk.co.matchboard.app.model.product.PhaseParamData;
import uk.co.matchboard.app.model.product.PhaseParamEvaluatorInput;
import uk.co.matchboard.app.model.product.PhasesUpdate;
import uk.co.matchboard.app.model.product.Product;
import uk.co.matchboard.app.model.product.ProductMachine;
import uk.co.matchboard.app.model.user.User;
import uk.co.matchboard.app.model.wastage.CreateWastage;
import uk.co.matchboard.app.model.wastage.Wastage;
import uk.co.matchboard.app.model.wastage.WastageView;
import uk.co.matchboard.generated.tables.records.CarrierRecord;
import uk.co.matchboard.generated.tables.records.CustomerRecord;
import uk.co.matchboard.generated.tables.records.JobPartOperationRecord;
import uk.co.matchboard.generated.tables.records.JobPartParamsRecord;
import uk.co.matchboard.generated.tables.records.JobPartRecord;
import uk.co.matchboard.generated.tables.records.JobRecord;
import uk.co.matchboard.generated.tables.records.ProductsRecord;
import uk.co.matchboard.generated.tables.records.UsersRecord;

@Service
public class DatabaseServiceImpl implements DatabaseService {

    private static final int GENERATED_PARAM_ID = -1;
    private static LinkedHashMap<Integer, Machine> MACHINES_BY_ID;

    private static LinkedHashMap<Integer, Customer> CUSTOMERS_MAP;

    private record RpiPacks(String pack, String rightPack, String leftPack) {

    }

    private record JobWithOnePartSelection(int jobId, int jobPartId, Integer completedPhaseId,
                                           Integer activePhaseId) {

    }

    private record PhaseData(Record phase, AtomicInteger paramCount) {

    }

    private record PhaseSummary(Integer jobId, Integer jobPartId, Integer readyJobPhaseId,
                                int readyPhaseNumber) {

    }

    private static class MachinePhaseSignoffParams {

        private UUID startParam;
        private UUID finishParam;
        private UUID firstOffParam;
        private int firstOffCount;

        public void addMachineParam(CreateJobPartParam param) {
            if (startParam == null) {
                startParam = param.tempKey();
            }
            finishParam = param.tempKey();
        }

        public void addFirstOffPhase() {
            firstOffCount++;
        }

        public void addFirstOffParam(CreateJobPartParam param) {
            if (firstOffParam == null) {
                firstOffParam = param.tempKey();
            }
        }

        public Integer getStartSignOffParam(Map<UUID, JobPartParam> newParams) {
            return getPartParamId(newParams, startParam);
        }

        public Integer getFinishSignOffParam(Map<UUID, JobPartParam> newParams) {
            if (Objects.equals(startParam, finishParam)) {
                return null;
            }
            return getPartParamId(newParams, finishParam);
        }

        public Integer getFirstOffSignOffParam(Map<UUID, JobPartParam> newParams) {
            return getPartParamId(newParams, firstOffParam);
        }

        public boolean isFirstOffQc() {
            return firstOffCount == 1;
        }

        private Integer getPartParamId(Map<UUID, JobPartParam> newParams, UUID tempKey) {
            if (tempKey != null && newParams.containsKey(tempKey)) {
                return newParams.get(tempKey).partParamId();
            }
            return null;
        }

        public boolean isSignOffRequired() {
            return startParam != null || finishParam != null || firstOffParam != null;
        }

    }

    private final DSLContext outerDsl;

    public DatabaseServiceImpl(DSLContext dsl) {
        this.outerDsl = dsl;
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<User> findUser(String user) {
        String normalizedUser = user == null ? "" : user.trim().toUpperCase();
        return Result.toOptionalResult(TryUtils.tryCatch(() ->
                outerDsl.selectFrom(USERS).where(upper(USERS.USERNAME).eq(normalizedUser))
                        .fetchOptional(DatabaseServiceImpl::getUser)));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @NonNull
    private static User getUser(UsersRecord rec) {
        return new User(rec.getId(),
                rec.getUsername(),
                rec.getPasswordHash(),
                rec.getPinHash(),
                List.of(rec.getRoles()),
                rec.getPasswordReset(),
                rec.getPinReset(),
                rec.getEnabled());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @NonNull
    private static Product getProduct(ProductsRecord rec, DSLContext dsl) {
        List<ProductMachine> machinery = dsl.select(MACHINES.ID, MACHINES.NAME,
                        PRODUCT_MACHINES.STEP_NUMBER, PRODUCT_MACHINES.MACHINE_OPTION,
                        PRODUCT_MACHINES.SECONDS_PER_UNIT, PRODUCT_MACHINES.SECONDS_PER_PACK)
                .from(PRODUCT_MACHINES)
                .join(MACHINES).on(MACHINES.ID.eq(PRODUCT_MACHINES.MACHINE_ID))
                .where(PRODUCT_MACHINES.PRODUCT_ID.eq(rec.getId()))
                .orderBy(PRODUCT_MACHINES.STEP_NUMBER.asc(), PRODUCT_MACHINES.MACHINE_OPTION.asc(),
                        PRODUCT_MACHINES.ID.asc())
                .fetch(r -> new ProductMachine(r.get(MACHINES.ID), r.get(MACHINES.NAME),
                        r.get(PRODUCT_MACHINES.STEP_NUMBER),
                        r.get(PRODUCT_MACHINES.MACHINE_OPTION),
                        r.get(PRODUCT_MACHINES.SECONDS_PER_UNIT),
                        r.get(PRODUCT_MACHINES.SECONDS_PER_PACK)));

        return new Product(rec.getId(),
                rec.getName(),
                rec.getOldName(),
                rec.getWidth(),
                rec.getLength(),
                rec.getThickness(),
                rec.getPitch(),
                rec.getEdge(),
                rec.getFinish(),
                rec.getMicrons(),
                rec.getProfile(),
                rec.getMaterial(),
                rec.getOwner(),
                rec.getRackType(),
                machinery,
                rec.getPackSize(),
                rec.getFreeIssue(),
                rec.getEnabled());
    }

    @NonNull
    private static PhaseParam getPhaseParamWithPhase(Record record, int productPhaseOrder) {
        return new PhaseParam(record.get(PHASE.ID), record.get(PHASE.DESCRIPTION),
                record.get(PHASE_PARAM.ID), record.get(PHASE_PARAM.NAME),
                record.get(PHASE_PARAM.CONFIG), record.get(PHASE_PARAM.INPUT), productPhaseOrder,
                record.get(PHASE_PARAM.ORDER), record.get(PHASE.USAGE),
                Arrays.asList(record.get(PHASE.MACHINE_IDS)),
                record.get(PHASE.CLONED_FROM_PHASE_ID),
                record.get(PHASE_PARAM.CLONED_FROM_PHASE_PARAM_ID));
    }

    private static PhaseParam getResolvablePhaseParam(String description, Record record) {
        return new PhaseParam(record.get(PHASE_PARAM.PHASE_ID), description,
                record.get(PHASE_PARAM.ID), record.get(PHASE_PARAM.NAME),
                record.get(PHASE_PARAM.CONFIG), record.get(PHASE_PARAM.INPUT), 0,
                record.get(PHASE_PARAM.ORDER), 0,
                Collections.emptyList(), null, record.get(PHASE_PARAM.CLONED_FROM_PHASE_PARAM_ID));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<User> createUser(User user) {
        return TryUtils.tryCatch(() -> outerDsl.insertInto(USERS)
                        .set(USERS.USERNAME, user.username())
                        .set(USERS.PASSWORD_HASH, user.passwordHash())
                        .set(USERS.PIN_HASH, user.pinHash())
                        .set(USERS.ROLES, user.roles().toArray(new String[0]))
                        .set(USERS.PASSWORD_RESET, user.passwordReset())
                        .set(USERS.PIN_RESET, user.pinReset())
                        .set(USERS.ENABLED, user.enabled())
                        .returning(USERS.ID)
                        .fetchOne(USERS.ID))
                .map(id -> new User(id, user.username(), user.passwordHash(), user.pinHash(),
                        user.roles(), user.passwordReset(), user.pinReset(), user.enabled()));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<User> updateUser(User user) {
        return TryUtils.tryCatch(() -> outerDsl.update(USERS)
                        .set(USERS.USERNAME, user.username())
                        .set(USERS.PASSWORD_HASH, user.passwordHash())
                        .set(USERS.PIN_HASH, user.pinHash())
                        .set(USERS.ROLES, user.roles().toArray(new String[0]))
                        .set(USERS.PASSWORD_RESET, user.passwordReset())
                        .set(USERS.PIN_RESET, user.pinReset())
                        .set(USERS.ENABLED, user.enabled())
                        .where(USERS.ID.eq(user.id()))
                        .execute())
                .map(_ -> user);
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<User>> getUsers() {
        return TryUtils.tryCatch(() ->
                outerDsl.selectFrom(USERS)
                        .fetch(DatabaseServiceImpl::getUser));

    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<Product>> getProducts() {
        return TryUtils.tryCatch(() ->
                outerDsl.selectFrom(PRODUCTS)
                        .fetch(record -> getProduct(record, outerDsl))
        );
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Product> createProduct(Product product) {
        return TryUtils.tryCatch(() -> outerDsl.transactionResult(configuration -> {
            DSLContext dsl = configuration.dsl();

            Integer productId = dsl.insertInto(PRODUCTS)
                    .set(PRODUCTS.NAME, product.name())
                    .set(PRODUCTS.OLD_NAME, product.oldName())
                    .set(PRODUCTS.WIDTH, product.width())
                    .set(PRODUCTS.LENGTH, product.length())
                    .set(PRODUCTS.THICKNESS, product.thickness())
                    .set(PRODUCTS.PROFILE, product.profile())
                    .set(PRODUCTS.MATERIAL, product.material())
                    .set(PRODUCTS.OWNER, product.owner())
                    .set(PRODUCTS.EDGE, product.edge())
                    .set(PRODUCTS.PITCH, product.pitch())
                    .set(PRODUCTS.RACK_TYPE, product.rackType())
                    .set(PRODUCTS.FINISH, product.finish())
                    .set(PRODUCTS.MICRONS, product.microns())
                    .set(PRODUCTS.PACK_SIZE, product.packSize())
                    .set(PRODUCTS.FREE_ISSUE, product.freeIssue())
                    .set(PRODUCTS.ENABLED, product.enabled())
                    .returning(PRODUCTS.ID)
                    .fetchOne(PRODUCTS.ID);

            if (productId == null) {
                throw new DataException("Failed to insert product, no ID returned");
            }

            List<ProductMachine> machinery = product.machinery();
            if (machinery != null && !machinery.isEmpty()) {
                for (ProductMachine productMachine : machinery) {
                    String machineName = productMachine.name();

                    Integer machineId = dsl.select(MACHINES.ID)
                            .from(MACHINES)
                            .where(MACHINES.NAME.eq(machineName))
                            .fetchOne(MACHINES.ID);

                    if (machineId == null) {
                        machineId = dsl.insertInto(MACHINES)
                                .set(MACHINES.NAME, machineName)
                                .set(MACHINES.GROUP, machineName)
                                .returning(MACHINES.ID)
                                .fetchOne(MACHINES.ID);

                        if (machineId == null) {
                            throw new DataException(
                                    "Failed to insert machine: " + machineName);
                        }
                    }

                    dsl.insertInto(PRODUCT_MACHINES)
                            .set(PRODUCT_MACHINES.PRODUCT_ID, productId)
                            .set(PRODUCT_MACHINES.STEP_NUMBER, productMachine.stepNumber())
                            .set(PRODUCT_MACHINES.MACHINE_OPTION, productMachine.machineOption())
                            .set(PRODUCT_MACHINES.MACHINE_ID, machineId)
                            .set(PRODUCT_MACHINES.SECONDS_PER_UNIT, productMachine
                                    .secondsPerUnit())
                            .set(PRODUCT_MACHINES.SECONDS_PER_PACK, productMachine
                                    .setupPerPack())
                            .execute();
                }
            }

            return new Product(
                    productId,
                    product.name(),
                    product.oldName(),
                    product.width(),
                    product.length(),
                    product.thickness(),
                    product.pitch(),
                    product.edge(),
                    product.finish(),
                    product.microns(),
                    product.profile(),
                    product.material(),
                    product.owner(),
                    product.rackType(),
                    product.machinery(),
                    product.packSize(),
                    product.freeIssue(),
                    product.enabled()
            );
        }));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<Machine>> getAllMachines() {
        return Result.of(getMachineList());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Machine> updateMachine(int id, Machine machine) {
        return TryUtils.tryCatch(() -> {
            String machineGroup = machine.group();
            if (machineGroup == null || machineGroup.isBlank()) {
                machineGroup = outerDsl.select(MACHINES.GROUP)
                        .from(MACHINES)
                        .where(MACHINES.ID.eq(id))
                        .fetchOne(MACHINES.GROUP);
            }
            if (machineGroup == null || machineGroup.isBlank()) {
                machineGroup = machine.name();
            }
            int updated = outerDsl.update(MACHINES)
                    .set(MACHINES.NAME, machine.name())
                    .set(MACHINES.GROUP, machineGroup)
                    .set(MACHINES.THICKNESS_SETUP, machine.thicknessSetup())
                    .set(MACHINES.EDGE_SETUP, machine.edgeSetup())
                    .set(MACHINES.PITCH_SETUP, machine.pitchSetup())
                    .set(MACHINES.PROFILE_SETUP, machine.profileSetup())
                    .set(MACHINES.MAJOR_PROFILE_SETUP, machine.majorProfileSetup())
                    .where(MACHINES.ID.eq(id))
                    .execute();

            if (updated != 1) {
                throw new DataException("Machine " + id + " not found");
            }

            MACHINES_BY_ID = null;

            return new Machine(
                    id,
                    machine.name(),
                    machineGroup,
                    machine.thicknessSetup(),
                    machine.edgeSetup(),
                    machine.pitchSetup(),
                    machine.profileSetup(),
                    machine.majorProfileSetup()
            );
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<JobView>> getJobs(Long toNumber, int count) {
        return TryUtils.tryCatch(() ->
                outerDsl.selectFrom(JOB)
                        .where(toNumber != null
                                ? JOB.NUMBER.lt(toNumber)
                                : DSL.noCondition())
                        .orderBy(JOB.NUMBER.desc())
                        .limit(count)
                        .fetch(j -> getJobView(j, outerDsl))
        );
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public int getMachine(String role) {
        return getAllMachines().fold(
                l -> l.stream()
                        .filter(m -> m.name().equals(role))
                        .findFirst()
                        .map(Machine::id)
                        .orElse(0),
                _ -> 0
        );
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Wastage> createWastage(int userId, CreateWastage wastage) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(configuration -> {
                    DSLContext innerDsl = configuration.dsl();
                    var record = innerDsl.insertInto(WASTAGE)
                            .set(WASTAGE.QUANTITY, wastage.quantity())
                            .set(WASTAGE.REASON, wastage.reason())
                            .set(WASTAGE.JOB_PHASE_ID, wastage.jobPhaseId())
                            .set(WASTAGE.RPI, wastage.rpi())
                            .set(WASTAGE.CATEGORY, wastage.category())
                            .set(WASTAGE.REPORTED_BY, userId)
                            .returning(WASTAGE.ID, WASTAGE.CREATED_AT)
                            .fetchSingle();

                    innerDsl.update(JOB_PART_PARAMS)
                            .set(JOB_PART_PARAMS.VALUE, "YES")
                            .set(JOB_PART_PARAMS.VALUED_AT, record.get(WASTAGE.CREATED_AT))
                            .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(wastage.jobPhaseId()))
                            .and(JOB_PART_PARAMS.CONFIG.eq("WASTAGE"))
                            .execute();

                    return record;
                })
        ).map(r -> new Wastage(
                r.get(WASTAGE.ID),
                wastage.jobPhaseId(),
                wastage.rpi(),
                wastage.quantity(),
                userId,
                wastage.reason(),
                r.get(WASTAGE.CREATED_AT)
        ));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<WastageView>> getWastage(int jobPhaseId) {
        return TryUtils.tryCatch(() ->
                outerDsl
                        .select(WASTAGE.fields())
                        .select(USERS.USERNAME)
                        .from(WASTAGE)
                        .join(USERS).on(USERS.ID.eq(WASTAGE.REPORTED_BY))
                        .where(WASTAGE.JOB_PHASE_ID.eq(jobPhaseId))
                        .fetch(this::getWastage)
        );
    }

    private WastageView getWastage(Record w) {
        return new WastageView(w.get(WASTAGE.RPI), w.get(WASTAGE.QUANTITY), w.get(USERS.USERNAME),
                w.get(WASTAGE.REASON), w.get(WASTAGE.CREATED_AT));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Boolean> createRpi(JobWithOnePart jobWithOnePart, String rpi) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(configuration -> {
                    DSLContext dsl = DSL.using(configuration);

                    int jobPartId = jobWithOnePart.part().jobPartId();

                    List<Integer> machineIds = jobWithOnePart
                            .product()
                            .machinery()
                            .stream()
                            .map(ProductMachine::id)
                            .distinct()
                            .toList();

                    RpiPacks rpiPacks = getRpiPacks(rpi);
                    Condition leftRightPhase = PHASE.USAGE
                            .bitAnd(ProductServiceImpl.USAGE_PER_RPI_LEFT_RIGHT)
                            .gt(0);
                    Condition leftRightPhaseApplies = phaseAppliesToProductMachine(machineIds);

                    insertRpiParams(
                            dsl,
                            jobPartId,
                            machineIds,
                            List.of(rpiPacks.pack()),
                            leftRightPhase.not()
                                    .or(leftRightPhase.and(leftRightPhaseApplies.not())),
                            DSL.trueCondition()
                    );

                    insertRpiParams(
                            dsl,
                            jobPartId,
                            machineIds,
                            List.of(rpiPacks.rightPack(), rpiPacks.leftPack()),
                            leftRightPhase,
                            leftRightPhaseApplies
                    );

                    insertRpiCompletionParams(dsl, jobPartId);

                    return true;
                })
        );
    }

    private static void insertRpiParams(
            DSLContext dsl,
            int jobPartId,
            List<Integer> machineIds,
            List<String> packValues,
            Condition leftRightCondition,
            Condition phaseAppliesToProductMachine) {

        var existing = JOB_PART_PARAMS.as("existing");

        @SuppressWarnings("unchecked")
        Row1<String>[] packRows = packValues.stream()
                .map(pack -> row(val(pack, String.class)))
                .toArray(Row1[]::new);

        Table<Record1<String>> packs = values(packRows).as("packs", "pack");
        Field<String> packValue = field(name("packs", "pack"), String.class);
        dsl.insertInto(JOB_PART_PARAMS,
                        JOB_PART_PARAMS.JOB_PART_PHASE_ID,
                        JOB_PART_PARAMS.ORIGINAL_PARAM_ID,
                        JOB_PART_PARAMS.NAME,
                        JOB_PART_PARAMS.CONFIG,
                        JOB_PART_PARAMS.INPUT,
                        JOB_PART_PARAMS.VALUE,
                        JOB_PART_PARAMS.STATUS,
                        JOB_PART_PARAMS.MACHINE_ID,
                        JOB_PART_PARAMS.PACK,
                        JOB_PART_PARAMS.ORDER
                )
                .select(dsl.select(
                                        JOB_PART_PHASES.ID,
                                        PHASE_PARAM.ID,
                                        PHASE_PARAM.NAME,
                                        PHASE_PARAM.CONFIG,
                                        PHASE_PARAM.INPUT,
                                        inline((String) null),
                                        inline(ParamStatus.INITIALISED.getCode()),
                                        inline((Integer) null),
                                        packValue,
                                        PHASE_PARAM.ORDER
                                )
                                .from(JOB_PART_PHASES)
                                .join(PHASE).on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                                .join(PHASE_PARAM).on(PHASE_PARAM.PHASE_ID.eq(PHASE.ID))
                                .join(packs).on(DSL.trueCondition())
                                .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                                .and(PHASE.ENABLED.isTrue())
                                .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_RPI).gt(0))
                                .and(leftRightCondition)
                                .and(phaseAppliesToProductMachine)
                                .and(PHASE_PARAM.INPUT.ne(ConfigurationServiceImpl.INPUT_PHASE_COMPLETE))
                                .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_MACHINE).eq(0))
                                .andNotExists(
                                        dsl.selectOne()
                                                .from(existing)
                                                .where(existing.JOB_PART_PHASE_ID.eq(
                                                        JOB_PART_PHASES.ID))
                                                .and(existing.ORIGINAL_PARAM_ID.eq(PHASE_PARAM.ID))
                                                .and(existing.PACK.eq(packValue))
                                                .and(existing.MACHINE_ID.isNull())
                                )
                )
                .execute();
        if (machineIds.isEmpty()) {
            return;
        }

        @SuppressWarnings("unchecked")
        Row1<Integer>[] rows = machineIds.stream()
                .map(id -> row(val(id, Integer.class)))
                .toArray(Row1[]::new);

        Table<Record1<Integer>> machines = values(rows).as("m", "machine_id");
        Field<Integer> machineId = field(name("m", "machine_id"), Integer.class);

        dsl.insertInto(JOB_PART_PARAMS,
                        JOB_PART_PARAMS.JOB_PART_PHASE_ID,
                        JOB_PART_PARAMS.ORIGINAL_PARAM_ID,
                        JOB_PART_PARAMS.NAME,
                        JOB_PART_PARAMS.CONFIG,
                        JOB_PART_PARAMS.INPUT,
                        JOB_PART_PARAMS.VALUE,
                        JOB_PART_PARAMS.STATUS,
                        JOB_PART_PARAMS.MACHINE_ID,
                        JOB_PART_PARAMS.PACK,
                        JOB_PART_PARAMS.ORDER
                )
                .select(dsl.select(
                                        JOB_PART_PHASES.ID,
                                        PHASE_PARAM.ID,
                                        PHASE_PARAM.NAME,
                                        PHASE_PARAM.CONFIG,
                                        PHASE_PARAM.INPUT,
                                        inline((String) null),
                                        inline(ParamStatus.INITIALISED.getCode()),
                                        machineId,
                                        packValue,
                                        PHASE_PARAM.ORDER
                                )
                                .from(JOB_PART_PHASES)
                                .join(PHASE).on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                                .join(PHASE_PARAM).on(PHASE_PARAM.PHASE_ID.eq(PHASE.ID))
                                .join(machines)
                                .on(condition("{0} = ANY({1})", machineId, PHASE.MACHINE_IDS))
                                .join(packs).on(DSL.trueCondition())
                                .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                                .and(PHASE.ENABLED.isTrue())
                                .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_RPI).gt(0))
                                .and(leftRightCondition)
                                .and(PHASE_PARAM.INPUT.ne(ConfigurationServiceImpl.INPUT_PHASE_COMPLETE))
                                .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_MACHINE).gt(0))
                                .andNotExists(
                                        dsl.selectOne()
                                                .from(existing)
                                                .where(existing.JOB_PART_PHASE_ID.eq(
                                                        JOB_PART_PHASES.ID))
                                                .and(existing.ORIGINAL_PARAM_ID.eq(PHASE_PARAM.ID))
                                                .and(existing.PACK.eq(packValue))
                                                .and(existing.MACHINE_ID.eq(machineId))
                                )
                )
                .execute();
    }

    private static void insertRpiCompletionParams(
            DSLContext dsl,
            int jobPartId) {

        var existing = JOB_PART_PARAMS.as("existing");

        dsl.insertInto(JOB_PART_PARAMS,
                        JOB_PART_PARAMS.JOB_PART_PHASE_ID,
                        JOB_PART_PARAMS.ORIGINAL_PARAM_ID,
                        JOB_PART_PARAMS.NAME,
                        JOB_PART_PARAMS.CONFIG,
                        JOB_PART_PARAMS.INPUT,
                        JOB_PART_PARAMS.VALUE,
                        JOB_PART_PARAMS.STATUS,
                        JOB_PART_PARAMS.MACHINE_ID,
                        JOB_PART_PARAMS.PACK,
                        JOB_PART_PARAMS.ORDER
                )
                .select(dsl.select(
                                        JOB_PART_PHASES.ID,
                                        PHASE_PARAM.ID,
                                        PHASE_PARAM.NAME,
                                        PHASE_PARAM.CONFIG,
                                        PHASE_PARAM.INPUT,
                                        inline((String) null),
                                        inline(ParamStatus.INITIALISED.getCode()),
                                        inline((Integer) null),
                                        inline((String) null),
                                        PHASE_PARAM.ORDER
                                )
                                .from(JOB_PART_PHASES)
                                .join(PHASE).on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                                .join(PHASE_PARAM).on(PHASE_PARAM.PHASE_ID.eq(PHASE.ID))
                                .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                                .and(PHASE.ENABLED.isTrue())
                                .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_RPI).gt(0))
                                .and(PHASE_PARAM.INPUT.eq(ConfigurationServiceImpl.INPUT_PHASE_COMPLETE))
                                .andNotExists(
                                        dsl.selectOne()
                                                .from(existing)
                                                .where(existing.JOB_PART_PHASE_ID.eq(JOB_PART_PHASES.ID))
                                                .and(existing.ORIGINAL_PARAM_ID.eq(PHASE_PARAM.ID))
                                                .and(existing.PACK.isNull())
                                                .and(existing.MACHINE_ID.isNull())
                                )
                )
                .execute();
    }

    private static Condition phaseAppliesToProductMachine(List<Integer> machineIds) {
        Integer[] productMachineIds = machineIds.toArray(Integer[]::new);

        return condition(
                "coalesce(cardinality({0}), 0) = 0 or {0} && {1}",
                PHASE.MACHINE_IDS,
                val(productMachineIds)
        );
    }

    private static RpiPacks getRpiPacks(String rawRpi) {
        String rpi = rawRpi == null ? "" : rawRpi.trim();

        return new RpiPacks(rpi, rpi + "R", rpi + "L");
    }

    @Override
    public Result<List<String>> findRpis(int partParamId) {
        return TryUtils.tryCatch(() -> {
            Integer jobPartId = outerDsl.select(JOB_PART_PHASES.JOB_PART_ID)
                    .from(JOB_PART_PARAMS)
                    .join(JOB_PART_PHASES)
                    .on(JOB_PART_PHASES.ID.eq(JOB_PART_PARAMS.JOB_PART_PHASE_ID))
                    .where(JOB_PART_PARAMS.ID.eq(partParamId))
                    .fetchOne(JOB_PART_PHASES.JOB_PART_ID);

            if (jobPartId == null) {
                throw new DataException("Unknown job part parameter: " + partParamId);
            }

            return outerDsl.selectDistinct(JOB_PART_PARAMS.PACK)
                    .from(JOB_PART_PARAMS)
                    .join(JOB_PART_PHASES)
                    .on(JOB_PART_PHASES.ID.eq(JOB_PART_PARAMS.JOB_PART_PHASE_ID))
                    .join(PHASE)
                    .on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                    .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                    .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_RPI).gt(0))
                    .and(JOB_PART_PARAMS.PACK.isNotNull())
                    .fetch(JOB_PART_PARAMS.PACK)
                    .stream()
                    .map(DatabaseServiceImpl::normalizeRpiPack)
                    .filter(pack -> !pack.isBlank())
                    .distinct()
                    .sorted()
                    .toList();
        });
    }

    private static String normalizeRpiPack(String pack) {
        String trimmed = pack == null ? "" : pack.trim();
        if (trimmed.matches("\\d+[LR]")) {
            return trimmed.substring(0, trimmed.length() - 1);
        }

        return trimmed;
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Boolean> createPallet(int jobId, String rawPallet,
            Function<PhaseParamEvaluatorInput, ConfigValuePair> evaluator) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(configuration -> {
                    DSLContext dsl = configuration.dsl();
                    final OffsetDateTime now = OffsetDateTime.now();
                    String pallet = normalizePallet(rawPallet);

                    if (pallet.isEmpty()) {
                        throw new DataException("Pallet name is required");
                    }

                    boolean existingPallet = dsl.fetchExists(
                            dsl.selectOne()
                                    .from(JOB_PART_PARAMS)
                                    .join(JOB_PART_PHASES)
                                    .on(JOB_PART_PHASES.ID.eq(
                                            JOB_PART_PARAMS.JOB_PART_PHASE_ID))
                                    .join(JOB_PART)
                                    .on(JOB_PART.ID.eq(JOB_PART_PHASES.JOB_PART_ID))
                                    .join(PHASE)
                                    .on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                                    .where(JOB_PART.JOB_ID.eq(jobId))
                                    .and(PHASE.USAGE.bitAnd(
                                            ProductServiceImpl.USAGE_PER_PALLET).gt(0))
                                    .and(DSL.upper(JOB_PART_PARAMS.PACK).eq(pallet))
                    );

                    if (existingPallet) {
                        throw new DataException("Pallet " + pallet + " already exists");
                    }

                    var phases = dsl.select(
                                    JOB_PART.ID,
                                    JOB_PART.PRODUCT_ID,
                                    JOB_PART.QUANTITY,
                                    JOB_PART_PHASES.ID,
                                    JOB_PART_PHASES.PHASE_ID,
                                    JOB_PART_PHASES.PHASE_NUMBER
                            )
                            .from(JOB_PART)
                            .join(JOB_PART_PHASES)
                            .on(JOB_PART_PHASES.JOB_PART_ID.eq(JOB_PART.ID))
                            .join(PHASE)
                            .on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                            .where(JOB_PART.JOB_ID.eq(jobId))
                            .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_PALLET).gt(0))
                            .orderBy(JOB_PART.PART_NUMBER, JOB_PART_PHASES.PHASE_NUMBER)
                            .fetch();

                    if (phases.isEmpty()) {
                        throw new DataException("Job " + jobId + " has no pallet phases");
                    }

                    Map<Integer, Product> products = new HashMap<>();
                    int insertedParamCount = 0;
                    for (Record phase : phases) {
                        Product product = products.computeIfAbsent(
                                phase.get(JOB_PART.PRODUCT_ID),
                                this::getKnownProduct
                        );

                        List<CreateJobPartParam> params = dsl.selectFrom(PHASE_PARAM)
                                .where(PHASE_PARAM.PHASE_ID.eq(
                                        phase.get(JOB_PART_PHASES.PHASE_ID)))
                                .and(PHASE_PARAM.INPUT.ne(
                                        ConfigurationServiceImpl.INPUT_PHASE_COMPLETE))
                                .orderBy(PHASE_PARAM.ORDER.asc())
                                .fetch(param -> {
                                    ConfigValuePair configAndValue = evaluator.apply(
                                            new PhaseParamEvaluatorInput(
                                                    product,
                                                    param.getConfig(),
                                                    param.getInput(),
                                                    phase.get(JOB_PART.QUANTITY),
                                                    pallet
                                            ));

                                    return new CreateJobPartParam(
                                            param.getId(),
                                            phase.get(JOB_PART_PHASES.PHASE_NUMBER),
                                            configAndValue.config() == null
                                                    ? param.getConfig()
                                                    : configAndValue.config(),
                                            configAndValue.value(),
                                            phase.get(JOB_PART_PHASES.ID),
                                            UUID.randomUUID(),
                                            null,
                                            param.getName(),
                                            pallet,
                                            param.getInput(),
                                            param.getOrder()
                                    );
                                });

                        insertedParamCount += addParams(dsl, phase.get(JOB_PART_PHASES.PHASE_ID),
                                phase.get(JOB_PART_PHASES.ID),
                                phase.get(JOB_PART_PHASES.PHASE_NUMBER),
                                params,
                                now).size();
                    }

                    if (insertedParamCount == 0) {
                        throw new DataException(
                                "Pallet " + pallet + " did not create any input rows");
                    }

                    return true;
                })
        );
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Boolean> deletePallet(int jobId, String rawPallet) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(configuration -> {
                    DSLContext dsl = configuration.dsl();
                    String pallet = normalizePallet(rawPallet);

                    if (pallet.isEmpty()) {
                        throw new DataException("Pallet name is required");
                    }

                    var palletRows = dsl.select(JOB_PART_PARAMS.ID, DSL.upper(JOB_PART_PARAMS.PACK))
                            .from(JOB_PART_PARAMS)
                            .join(JOB_PART_PHASES)
                            .on(JOB_PART_PHASES.ID.eq(JOB_PART_PARAMS.JOB_PART_PHASE_ID))
                            .join(JOB_PART)
                            .on(JOB_PART.ID.eq(JOB_PART_PHASES.JOB_PART_ID))
                            .join(PHASE)
                            .on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                            .where(JOB_PART.JOB_ID.eq(jobId))
                            .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_PALLET).gt(0))
                            .and(JOB_PART_PARAMS.PACK.isNotNull())
                            .fetch();

                    long palletCount = palletRows.stream()
                            .map(row -> row.get(DSL.upper(JOB_PART_PARAMS.PACK)))
                            .distinct()
                            .count();

                    if (palletCount <= 1) {
                        throw new DataException("The first pallet cannot be deleted");
                    }

                    var ids = palletRows.stream()
                            .filter(row -> Objects.equals(row.get(DSL.upper(JOB_PART_PARAMS.PACK)),
                                    pallet))
                            .map(row -> row.get(JOB_PART_PARAMS.ID))
                            .toList();

                    int deleted = ids.isEmpty()
                            ? 0
                            : dsl.deleteFrom(JOB_PART_PARAMS)
                                    .where(JOB_PART_PARAMS.ID.in(ids))
                                    .execute();

                    if (deleted == 0) {
                        throw new DataException("Pallet " + pallet + " does not exist");
                    }

                    return true;
                })
        );
    }

    private static String normalizePallet(String rawPallet) {
        return rawPallet == null ? "" : rawPallet.trim().toUpperCase();
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<String> getParamValue(int paramId) {
        return TryUtils.tryCatch(
                () -> outerDsl.selectFrom(JOB_PART_PARAMS).where(JOB_PART_PARAMS.ID.eq(paramId))
                        .fetchOne(JOB_PART_PARAMS.VALUE)).toOptional();
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Boolean> updateParam(int paramId, long jobNumber, int jobPart, int phaseNumber,
            String config,
            String value) {
        return TryUtils.tryCatch(() ->
                outerDsl.update(JOB_PART_PARAMS)
                        .set(JOB_PART_PARAMS.VALUE, value)
                        .from(
                                JOB
                                        .join(JOB_PART)
                                        .on(JOB_PART.JOB_ID.eq(JOB.ID))
                                        .join(JOB_PART_PHASES)
                                        .on(JOB_PART_PHASES.JOB_PART_ID.eq(JOB_PART.ID))
                        )
                        .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(JOB_PART_PHASES.ID))
                        .and(JOB.NUMBER.eq(jobNumber))
                        .and(JOB_PART.PART_NUMBER.eq(jobPart))
                        .and(JOB_PART_PHASES.PHASE_NUMBER.eq(phaseNumber))
                        .and(JOB_PART_PARAMS.CONFIG.eq(config))
                        .execute() > 0
        ).flatMap(r -> r ? Result.of(true)
                : Result.failure(new InvalidParamException(paramId, jobNumber, jobPart, phaseNumber,
                        config)));
    }

    @Override
    public Result<List<ScheduleView>> getSchedules(LocalDate from, LocalDate to, int limit) {
        return TryUtils.tryCatch(() -> {
            if (limit <= 0) {
                return List.of();
            }

            int machineCount = Math.max(getMachineList().size(), 1);
            int effectiveLimit = Math.max(limit, machineCount);
            int fetchLimit = effectiveLimit + machineCount;

            Condition condition = JOB_PART_OPERATION.SCHEDULED_FOR_DATE.isNotNull();
            if (from != null) {
                condition = condition.and(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.ge(from));
            }
            if (to != null) {
                condition = condition.and(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.le(to));
            }

            List<ScheduleView> schedules = outerDsl
                    .selectDistinct(
                            JOB_PART_OPERATION.SCHEDULED_FOR_DATE,
                            JOB_PART_OPERATION.MACHINE_ID,
                            MACHINES.NAME
                    )
                    .from(JOB_PART_OPERATION)
                    .join(MACHINES)
                    .on(MACHINES.ID.eq(JOB_PART_OPERATION.MACHINE_ID))
                    .where(condition)
                    .orderBy(
                            JOB_PART_OPERATION.SCHEDULED_FOR_DATE.desc(),
                            JOB_PART_OPERATION.MACHINE_ID.asc()
                    )
                    .limit(fetchLimit)
                    .fetch(r -> new ScheduleView(
                            r.get(JOB_PART_OPERATION.SCHEDULED_FOR_DATE),
                            r.get(JOB_PART_OPERATION.MACHINE_ID),
                            r.get(MACHINES.NAME)
                    ));

            if (schedules.size() <= effectiveLimit) {
                return schedules;
            }

            LocalDate splitDate = schedules.get(effectiveLimit).date();
            List<ScheduleView> completeDates = schedules.stream()
                    .filter(schedule -> schedule.date().isAfter(splitDate))
                    .toList();

            return completeDates.isEmpty()
                    ? schedules.stream()
                    .filter(schedule -> schedule.date().equals(schedules.getFirst().date()))
                    .toList()
                    : completeDates;
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<ScheduleDelayView>> getScheduleDelays(OffsetDateTime toDelayedAt,
            int limit) {
        return TryUtils.tryCatch(() -> {
            if (limit <= 0) {
                return List.of();
            }

            Condition condition = DSL.trueCondition();
            if (toDelayedAt != null) {
                condition = condition.and(JOB_PART_OPERATION_DELAY.DELAYED_AT.lt(toDelayedAt));
            }

            return outerDsl
                    .select(
                            JOB_PART_OPERATION_DELAY.DELAYED_AT,
                            JOB_PART_OPERATION_DELAY.OLD_MACHINE_ID,
                            MACHINES.NAME,
                            JOB_PART_OPERATION_DELAY.REASON,
                            JOB_PART_OPERATION_DELAY.OLD_PLANNED_START_AT,
                            JOB_PART_OPERATION_DELAY.NEW_PLANNED_START_AT
                    )
                    .from(JOB_PART_OPERATION_DELAY)
                    .join(MACHINES)
                    .on(MACHINES.ID.eq(JOB_PART_OPERATION_DELAY.OLD_MACHINE_ID))
                    .where(condition)
                    .orderBy(
                            JOB_PART_OPERATION_DELAY.DELAYED_AT.desc(),
                            JOB_PART_OPERATION_DELAY.OLD_MACHINE_ID.asc()
                    )
                    .limit(limit)
                    .fetch(record -> new ScheduleDelayView(
                            record.get(JOB_PART_OPERATION_DELAY.DELAYED_AT),
                            record.get(JOB_PART_OPERATION_DELAY.OLD_MACHINE_ID),
                            record.get(MACHINES.NAME),
                            record.get(JOB_PART_OPERATION_DELAY.REASON),
                            record.get(JOB_PART_OPERATION_DELAY.OLD_PLANNED_START_AT),
                            record.get(JOB_PART_OPERATION_DELAY.NEW_PLANNED_START_AT)
                    ));
        });
    }

    private static JobView getJobView(JobRecord jobRecord, DSLContext dsl) {
        String customer = "(None)";
        if (jobRecord.getCustomerId() != null) {
            var c = getCustomers(dsl).getOrDefault(jobRecord.getCustomerId(), null);
            if (c != null) {
                customer = c.code();
            }
        }

        int status = getEffectiveJobStatus(dsl, jobRecord.getId(), jobRecord.getStatus());

        return new JobView(jobRecord.getId(), jobRecord.getNumber(), jobRecord.getParts(),
                jobRecord.getDue(), customer, status);
    }

    private static int getEffectiveJobStatus(DSLContext dsl, int jobId, int storedStatus) {
        List<Integer> partStatuses = dsl.select(JOB_PART.STATUS)
                .from(JOB_PART)
                .where(JOB_PART.JOB_ID.eq(jobId))
                .fetch(JOB_PART.STATUS);

        return getEffectiveJobStatus(partStatuses, storedStatus);
    }

    private static int getEffectiveJobStatus(List<Integer> partStatuses, int storedStatus) {
        if (partStatuses.isEmpty()) {
            return storedStatus;
        }

        if (partStatuses.stream().anyMatch(status -> status == JobStatus.STARTED.getCode())) {
            return JobStatus.STARTED.getCode();
        }

        if (partStatuses.stream().allMatch(status -> status == JobStatus.COMPLETED.getCode())) {
            return JobStatus.COMPLETED.getCode();
        }

        if (partStatuses.stream().anyMatch(status -> status == JobStatus.COMPLETED.getCode())) {
            return JobStatus.PARTIALLY_COMPLETED.getCode();
        }

        if (partStatuses.stream().allMatch(status -> status == JobStatus.SCHEDULED.getCode())) {
            return JobStatus.SCHEDULED.getCode();
        }

        if (partStatuses.stream().anyMatch(status -> status == JobStatus.SCHEDULED.getCode())) {
            return JobStatus.PARTIALLY_SCHEDULED.getCode();
        }

        if (partStatuses.stream().allMatch(status -> status == JobStatus.SCHEDULABLE.getCode())) {
            return JobStatus.SCHEDULABLE.getCode();
        }

        if (partStatuses.stream().anyMatch(status -> status == JobStatus.SCHEDULABLE.getCode())) {
            return JobStatus.PARTIALLY_SCHEDULABLE.getCode();
        }

        return storedStatus;
    }

    private List<Machine> getMachineList() {
        return new ArrayList<>(getMachinesById(outerDsl).values());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<PhaseParam>> updatePhases(PhasesUpdate phasesUpdate) {
        return TryUtils.tryCatchResult(() -> {
            outerDsl.transaction(configuration -> {
                DSLContext innerDsl = configuration.dsl();
                innerDsl.deleteFrom(PRODUCT_PHASE)
                        .where(PRODUCT_PHASE.PRODUCT_ID.eq(phasesUpdate.productId()))
                        .execute();

                List<Integer> phaseIds = phasesUpdate.phaseIds();
                for (int i = 0; i < phaseIds.size(); i++) {
                    Integer phaseId = phaseIds.get(i);
                    int index = i + 1;
                    innerDsl.insertInto(PRODUCT_PHASE)
                            .set(PRODUCT_PHASE.PRODUCT_ID, phasesUpdate.productId())
                            .set(PRODUCT_PHASE.PHASE_ID, phaseId)
                            .set(PRODUCT_PHASE.ORDER, index)
                            .execute();
                }
            });

            return getPhases(phasesUpdate.productId());
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Product> updateProduct(Product product) {
        return TryUtils.tryCatch(() -> {
            var result = outerDsl.transactionResult(configuration -> {
                DSLContext dsl = configuration.dsl();

                int updated = dsl.update(PRODUCTS)
                        .set(PRODUCTS.NAME, product.name())
                        .set(PRODUCTS.OLD_NAME, product.oldName())
                        .set(PRODUCTS.WIDTH, product.width())
                        .set(PRODUCTS.LENGTH, product.length())
                        .set(PRODUCTS.THICKNESS, product.thickness())
                        .set(PRODUCTS.PROFILE, product.profile())
                        .set(PRODUCTS.MATERIAL, product.material())
                        .set(PRODUCTS.OWNER, product.owner())
                        .set(PRODUCTS.EDGE, product.edge())
                        .set(PRODUCTS.PITCH, product.pitch())
                        .set(PRODUCTS.RACK_TYPE, product.rackType())
                        .set(PRODUCTS.FINISH, product.finish())
                        .set(PRODUCTS.PACK_SIZE, product.packSize())
                        .set(PRODUCTS.FREE_ISSUE, product.freeIssue())
                        .set(PRODUCTS.ENABLED, product.enabled())
                        .where(PRODUCTS.ID.eq(product.id()))
                        .execute();

                if (updated != 1) {
                    throw new DataException("Failed to update product: " + product.id());
                }

                dsl.deleteFrom(PRODUCT_MACHINES)
                        .where(PRODUCT_MACHINES.PRODUCT_ID.eq(product.id()))
                        .execute();

                List<ProductMachine> machinery = product.machinery();
                if (machinery != null && !machinery.isEmpty()) {
                    for (ProductMachine machine : machinery) {
                        Integer machineId = dsl.select(MACHINES.ID)
                                .from(MACHINES)
                                .where(MACHINES.NAME.eq(machine.name()))
                                .fetchOne(MACHINES.ID);

                        if (machineId == null) {
                            machineId = dsl.insertInto(MACHINES)
                                    .set(MACHINES.NAME, machine.name())
                                    .set(MACHINES.GROUP, machine.name())
                                    .returning(MACHINES.ID)
                                    .fetchOne(MACHINES.ID);
                            if (machineId == null) {
                                throw new DataException(
                                        "Failed to insert machine: " + machine.name());
                            }
                        }

                        dsl.insertInto(PRODUCT_MACHINES)
                                .set(PRODUCT_MACHINES.PRODUCT_ID, product.id())
                                .set(PRODUCT_MACHINES.STEP_NUMBER, machine.stepNumber())
                                .set(PRODUCT_MACHINES.MACHINE_OPTION, machine.machineOption())
                                .set(PRODUCT_MACHINES.MACHINE_ID, machineId)
                                .set(PRODUCT_MACHINES.SECONDS_PER_UNIT, machine.secondsPerUnit())
                                .set(PRODUCT_MACHINES.SECONDS_PER_PACK, machine.setupPerPack())
                                .execute();
                    }
                }

                return product;
            });
            MACHINES_BY_ID = null;
            return result;
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<PhaseParam>> getPhases(int productId) {
        return TryUtils.tryCatch(() ->
                outerDsl.select(PHASE.ID, PHASE.DESCRIPTION, PHASE.USAGE, PHASE.MACHINE_IDS,
                                PHASE.CLONED_FROM_PHASE_ID)
                        .select(PRODUCT_PHASE.ORDER)
                        .select(PHASE_PARAM.fields())
                        .from(PRODUCT_PHASE)
                        .join(PHASE).on(PHASE.ID.eq(PRODUCT_PHASE.PHASE_ID))
                        .leftJoin(PHASE_PARAM).on(PHASE_PARAM.PHASE_ID.eq(PHASE.ID))
                        .where(PRODUCT_PHASE.PRODUCT_ID.eq(productId)
                                .and(PHASE.ENABLED.eq(true)))
                        .orderBy(PRODUCT_PHASE.ORDER.asc())
                        .fetch(r -> getPhaseParamWithPhase(r, r.get(PRODUCT_PHASE.ORDER))));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<PhaseParam>> getPhases() {
        return TryUtils.tryCatch(() -> {
            var childPhase = PHASE.as("child_phase");

            return outerDsl.select(PHASE.fields())
                        .select(PHASE_PARAM.fields())
                        .from(PHASE)
                        .leftJoin(PHASE_PARAM).on(PHASE_PARAM.PHASE_ID.eq(PHASE.ID))
                        .where(PHASE.ENABLED.eq(true))
                        .andNotExists(outerDsl.selectOne()
                                .from(childPhase)
                                .where(childPhase.CLONED_FROM_PHASE_ID.eq(PHASE.ID))
                                .and(childPhase.ENABLED.eq(true)))
                        .orderBy(PHASE.DESCRIPTION.asc())
                        .fetch(r -> getPhaseParamWithPhase(r, 0));
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<Product> findProduct(int productId) {
        return Result.toOptionalResult(TryUtils.tryCatch(() ->
                outerDsl.selectFrom(PRODUCTS).where(PRODUCTS.ID.eq(productId))
                        .fetchOptional(rec -> getProduct(rec, outerDsl))));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<Customer> findCustomer(int customerId) {
        return Result.toOptionalResult(TryUtils.tryCatch(() ->
                outerDsl.selectFrom(CUSTOMER).where(CUSTOMER.ID.eq(customerId))
                        .fetchOptional(DatabaseServiceImpl::getCustomer)));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<Carrier> findCarrier(int carrierId) {
        return Result.toOptionalResult(TryUtils.tryCatch(() ->
                outerDsl.selectFrom(CARRIER).where(CARRIER.ID.eq(carrierId))
                        .fetchOptional(DatabaseServiceImpl::getCarrier)));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<JobWithOnePart> signOff(Map<Integer, ParamSignOff> signOffParams,
            Integer operationId, boolean firstOffQc) {
        return TryUtils.tryCatch(() -> outerDsl.transactionResult(configuration -> {
            DSLContext innerDsl = configuration.dsl();
            final OffsetDateTime now = OffsetDateTime.now();

            if (signOffParams == null || signOffParams.isEmpty()) {
                throw new IllegalArgumentException("signOffParams must not be empty");
            }

            List<Integer> paramIds = signOffParams.keySet().stream().toList();

            var rows = innerDsl
                    .select(
                            JOB_PART_PARAMS.ID,
                            JOB_PART_PARAMS.JOB_PART_PHASE_ID,
                            JOB_PART_PARAMS.INPUT,
                            JOB_PART_PARAMS.MACHINE_ID,
                            JOB_PART_PARAMS.VALUE,
                            JOB_PART_PARAMS.NAME,
                            JOB_PART_PHASES.JOB_PART_ID,
                            JOB_PART_PHASES.STATUS,
                            JOB_PART_PHASES.PHASE_NUMBER,
                            JOB_PART.JOB_ID,
                            JOB_PART.ID
                    )
                    .from(JOB_PART_PARAMS)
                    .join(JOB_PART_PHASES)
                    .on(JOB_PART_PHASES.ID.eq(JOB_PART_PARAMS.JOB_PART_PHASE_ID))
                    .join(JOB_PART)
                    .on(JOB_PART.ID.eq(JOB_PART_PHASES.JOB_PART_ID))
                    .where(JOB_PART_PARAMS.ID.in(paramIds))
                    .forUpdate()
                    .fetch();

            if (rows.size() != paramIds.size()) {
                throw new IllegalArgumentException("One or more job_part_params ids do not exist");
            }

            Set<Integer> phaseIds = new HashSet<>(
                    rows.getValues(JOB_PART_PARAMS.JOB_PART_PHASE_ID));
            if (phaseIds.size() != 1) {
                throw new IllegalArgumentException(
                        "All signOffParams keys must belong to the same job_part_phase_id");
            }

            rows.stream()
                    .filter(row -> {
                        String currentValue = normalize(row.get(JOB_PART_PARAMS.VALUE));
                        ParamSignOff requested = signOffParams.get(row.get(JOB_PART_PARAMS.ID));
                        String requestedValue =
                                requested == null ? null : normalize(requested.value());

                        return currentValue != null
                                && requestedValue != null
                                && !Objects.equals(currentValue, requestedValue);
                    })
                    .findFirst()
                    .ifPresent(row -> {
                        throw new DataException(
                                "Cannot sign off parameter " + row.get(JOB_PART_PARAMS.NAME)
                                        + " because it already has a different value");
                    });

            Integer currentJobPartPhaseId = phaseIds.iterator().next();
            if (rows.stream().anyMatch(row -> Objects.equals(row.get(JOB_PART_PARAMS.INPUT),
                    ConfigurationServiceImpl.INPUT_PHASE_COMPLETE))) {
                innerDsl.select(JOB_PART_PARAMS.NAME)
                        .from(JOB_PART_PARAMS)
                        .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(currentJobPartPhaseId))
                        .and(JOB_PART_PARAMS.INPUT.ne(
                                ConfigurationServiceImpl.INPUT_PHASE_COMPLETE))
                        .and(rowHasNoValueAfterSignOff(signOffParams))
                        .orderBy(JOB_PART_PARAMS.ORDER.asc(), JOB_PART_PARAMS.ID.asc())
                        .limit(1)
                        .fetchOptional(JOB_PART_PARAMS.NAME)
                        .ifPresent(paramName -> {
                            throw new DataException(
                                    "Cannot complete phase because parameter " + paramName
                                            + " has no value");
                        });
            }

            boolean startNextPhase;
            if (operationId != null) {
                if (signOffParams.size() > 1) {
                    throw new IllegalArgumentException(
                            "Error? " + operationId);

                }
                var signOffParamId = signOffParams.entrySet().iterator().next().getKey();
                var scheduleDetails = innerDsl.selectFrom(JOB_PART_OPERATION)
                        .where(JOB_PART_OPERATION.ID.eq(operationId)).fetchOne();
                if (scheduleDetails == null) {
                    throw new IllegalArgumentException(
                            "Illegal argument operationId " + operationId);
                }
                if (Objects.equals(scheduleDetails.getStartJobPartParamId(), signOffParamId)) {
                    startNextPhase = innerDsl.update(JOB_PART_OPERATION)
                            .set(JOB_PART_OPERATION.STATUS, JobStatus.STARTED.getCode())
                            .set(JOB_PART_OPERATION.ACTUAL_START_AT, now)
                            .where(JOB_PART_OPERATION.ID.eq(operationId))
                            .and(JOB_PART_OPERATION.STATUS.eq(JobStatus.READY.getCode()))
                            .execute() > 0;
                    if (startNextPhase) {
                        var current = JOB_PART_OPERATION.as("current");
                        var next = JOB_PART_OPERATION.as("next");
                        innerDsl.update(next)
                                .set(next.STATUS, JobStatus.READY.getCode())
                                .set(next.READY_AT, DSL.coalesce(next.READY_AT, now))
                                .from(current)
                                .where(current.ID.eq(operationId))
                                .and(next.JOB_PART_ID.eq(current.JOB_PART_ID))
                                .and(next.STEP_NUMBER.eq(current.STEP_NUMBER.plus(1)))
                                .and(next.STATUS.eq(JobStatus.AWAITING.getCode()))
                                .execute();
                    }
                } else if (Objects.equals(scheduleDetails.getFirstOffJobPartParamId(),
                        signOffParamId)) {
                    Boolean firstOffQcRequired = innerDsl.select(
                                    JOB_PART_OPERATION.FIRST_OFF_JOB_QC)
                            .from(JOB_PART_OPERATION)
                            .where(JOB_PART_OPERATION.ID.eq(operationId))
                            .fetchOne(JOB_PART_OPERATION.FIRST_OFF_JOB_QC);
                    if (Boolean.TRUE.equals(firstOffQcRequired) && !firstOffQc) {
                        throw new DataException("Please confirm QC check performed.");
                    }

                    startNextPhase = innerDsl.update(JOB_PART_OPERATION)
                            .set(JOB_PART_OPERATION.FIRST_OFF_AT, now)
                            .where(JOB_PART_OPERATION.ID.eq(operationId))
                            .and(JOB_PART_OPERATION.STATUS.eq(JobStatus.STARTED.getCode()))
                            .execute() > 0;
                } else if (Objects.equals(scheduleDetails.getFinishJobPartParamId(),
                        signOffParamId)) {
                    startNextPhase = innerDsl.update(JOB_PART_OPERATION)
                            .set(JOB_PART_OPERATION.STATUS, JobStatus.COMPLETED.getCode())
                            .set(JOB_PART_OPERATION.ACTUAL_FINISH_AT, now)
                            .where(JOB_PART_OPERATION.ID.eq(operationId))
                            .and(JOB_PART_OPERATION.STATUS.eq(JobStatus.STARTED.getCode()))
                            .execute() > 0;
                } else {
                    throw new IllegalArgumentException(
                            "Unmatching param Id? " + operationId + "," + signOffParamId);
                }
            } else {
                startNextPhase = true;
            }

            Integer jobId = rows.getFirst().get(JOB_PART.JOB_ID);
            if (startNextPhase) {
                boolean canCompletePhase = true;
                for (Entry<Integer, ParamSignOff> entry : signOffParams.entrySet()) {
                    Integer paramId = entry.getKey();
                    ParamSignOff rawValue = entry.getValue();
                    String value = normalize(rawValue.value());

                    var record = innerDsl.update(JOB_PART_PARAMS)
                            .set(JOB_PART_PARAMS.VALUE, value)
                            .set(JOB_PART_PARAMS.VALUED_AT, value == null ? null : now)
                            .set(JOB_PART_PARAMS.STATUS, rawValue.paramStatus())
                            .where(JOB_PART_PARAMS.ID.eq(paramId))
                            .returning()
                            .fetchOne();

                    canCompletePhase = canCompletePhase && record != null
                            && (!record.getConfig().startsWith("AWAIT(")
                            || record.getValue() != null);
                }

                boolean phaseComplete = canCompletePhase && !innerDsl.fetchExists(
                        innerDsl.selectOne()
                                .from(JOB_PART_PARAMS)
                                .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(currentJobPartPhaseId))
                                .and(
                                        JOB_PART_PARAMS.VALUE.isNull()
                                                .or(DSL.trim(JOB_PART_PARAMS.VALUE).eq(""))
                                )
                );

                Integer machineId = rows.getFirst().get(JOB_PART_PARAMS.MACHINE_ID);
                Integer jobPartId = rows.getFirst().get(JOB_PART.ID);

                processPhaseChanges(innerDsl, jobPartId, phaseComplete,
                        phaseComplete || operationId != null, currentJobPartPhaseId,
                        rows.getFirst().get(JOB_PART_PHASES.PHASE_NUMBER), machineId, now);
                return new JobWithOnePartSelection(jobId,
                        rows.getFirst().get(JOB_PART_PHASES.JOB_PART_ID),
                        phaseComplete ? currentJobPartPhaseId : null,
                        phaseComplete ? null : currentJobPartPhaseId);
            }
            return new JobWithOnePartSelection(jobId,
                    rows.getFirst().get(JOB_PART_PHASES.JOB_PART_ID), null,
                    rows.getFirst().get(JOB_PART_PHASES.ID));
        })).flatMapOptional(
                selection -> getJobWithOnePart(selection.jobId(), selection.jobPartId(),
                        selection.completedPhaseId(), selection.activePhaseId()));
    }

    private static PhaseSummary processPhaseChanges(DSLContext innerDsl, int jobPartId,
            boolean completeCurrent,
            boolean startNext,
            Integer currentJobPartPhaseId,
            int currentPhaseNo,
            Integer currentPhaseMachineId,
            OffsetDateTime now) throws PhaseNotCompletedException {

        Integer nextJobPartPhaseId = null;
        int nextJobPartPhaseNumber = 0;
        boolean isNextPhaseMachine = false;

        var phases = innerDsl.select(JOB_PART_PHASES.fields())
                .select(PHASE.USAGE, PHASE.MACHINE_IDS, PHASE.DESCRIPTION, JOB_PART_PHASES.STATUS)
                .from(JOB_PART_PHASES)
                .join(PHASE).on(JOB_PART_PHASES.PHASE_ID.eq(PHASE.ID))
                .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                .orderBy(JOB_PART_PHASES.PHASE_NUMBER)
                .fetch();

        int expectedNextPhase = startNext ? currentPhaseNo : currentPhaseNo - 1;
        String currentPhaseMachineName = getMachineName(innerDsl, currentPhaseMachineId);
        for (var nextPhase : phases) {
            JobStatus nextPhaseStatus = JobStatus.fromCode(
                    nextPhase.get(JOB_PART_PHASES.STATUS));
            if (nextPhase.get(JOB_PART_PHASES.PHASE_NUMBER) <= expectedNextPhase) {
                if (currentPhaseMachineId != null
                        && Arrays.asList(nextPhase.get(PHASE.MACHINE_IDS))
                        .contains(currentPhaseMachineId)) {
                    if (nextPhaseStatus == JobStatus.AWAITING) {
                        throw new PhaseNotCompletedException(nextPhase.get(PHASE.DESCRIPTION),
                                "started", currentPhaseMachineName);
                    } else if (nextPhaseStatus != JobStatus.COMPLETED
                            && hasOutstandingMachineAwaitParam(
                            innerDsl,
                            nextPhase.get(JOB_PART_PHASES.ID),
                            currentPhaseMachineId
                    )) {
                        throw new PhaseNotCompletedException(nextPhase.get(PHASE.DESCRIPTION),
                                "completed", currentPhaseMachineName);
                    }
                }
                continue;
            }

            boolean nextPhaseComplete = nextPhaseStatus == JobStatus.COMPLETED;
            if (!nextPhaseComplete) {
                isNextPhaseMachine = (nextPhase.get(PHASE.USAGE)
                        & ProductServiceImpl.USAGE_PER_MACHINE) > 0;
                if (isNextPhaseMachine && currentPhaseMachineId != null) {
                    if (nextPhase.get(PHASE.MACHINE_IDS).length == 0
                            || Arrays.asList(
                                    nextPhase.get(PHASE.MACHINE_IDS))
                            .contains(currentPhaseMachineId)
                    ) {
                        nextJobPartPhaseId = nextPhase.get(JOB_PART_PHASES.ID);
                        nextJobPartPhaseNumber = nextPhase.get(
                                JOB_PART_PHASES.PHASE_NUMBER);
                        break;
                    }
                } else {
                    nextJobPartPhaseId = nextPhase.get(JOB_PART_PHASES.ID);
                    nextJobPartPhaseNumber = nextPhase.get(JOB_PART_PHASES.PHASE_NUMBER);
                    break;
                }
            }
        }

        if (completeCurrent && currentJobPartPhaseId != null) {

            int jobPartPhaseCompletedStatus = JobStatus.COMPLETED.getCode();
            innerDsl.update(JOB_PART_PHASES)
                    .set(JOB_PART_PHASES.STATUS, jobPartPhaseCompletedStatus)
                    .set(JOB_PART_PHASES.COMPLETED_AT, now)
                    .where(JOB_PART_PHASES.ID.eq(currentJobPartPhaseId))
                    .and(JOB_PART_PHASES.STATUS.ne(
                            JobStatus.COMPLETED.getCode()))
                    .returningResult(JOB_PART_PHASES.JOB_PART_ID)
                    .fetchOne(JOB_PART_PHASES.JOB_PART_ID);

            boolean allPhasesComplete = !innerDsl.fetchExists(
                    innerDsl.selectOne()
                            .from(JOB_PART_PHASES)
                            .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                            .and(JOB_PART_PHASES.STATUS.ne(JobStatus.COMPLETED.getCode()))
            );

            if (allPhasesComplete) {
                Integer jobId = innerDsl.update(JOB_PART)
                        .set(JOB_PART.STATUS, JobStatus.COMPLETED.getCode())
                        .set(JOB_PART.COMPLETED_AT, now)
                        .where(JOB_PART.ID.eq(jobPartId))
                        .returningResult(JOB_PART.JOB_ID)
                        .fetchOne(JOB_PART.JOB_ID);

                if (jobId != null) {
                    updateJobStatus(jobId, innerDsl);
                    if (getEffectiveJobStatus(innerDsl, jobId, JobStatus.COMPLETED.getCode())
                            == JobStatus.COMPLETED.getCode()) {
                        innerDsl.update(JOB)
                                .set(JOB.COMPLETED_AT, now)
                                .where(JOB.ID.eq(jobId))
                                .execute();
                    }
                    return new PhaseSummary(jobId, null, null, 0);
                }
            }
        }

        Integer checkPhase = nextJobPartPhaseId;
        boolean nextPhaseAdvanced = advancePhaseByRules(innerDsl, checkPhase, now);
        if (nextPhaseAdvanced) {
            advanceLinkedPhases(innerDsl, jobPartId, nextJobPartPhaseNumber, now);
        }

        if (currentJobPartPhaseId != null && !currentJobPartPhaseId.equals(checkPhase)) {
            int currentPhaseStarted = innerDsl.update(JOB_PART_PHASES)
                    .set(JOB_PART_PHASES.STARTED_AT, now)
                    .set(JOB_PART_PHASES.STATUS, JobStatus.STARTED.getCode())
                    .where(JOB_PART_PHASES.ID.eq(currentJobPartPhaseId))
                    .and(JOB_PART_PHASES.STATUS.eq(JobStatus.READY.getCode()))
                    .execute();
            if (currentPhaseStarted > 0) {
                advanceLinkedPhases(innerDsl, jobPartId, currentPhaseNo, now);
            }
        }

        boolean isMachinePhase = isMachinePhase(currentJobPartPhaseId, innerDsl);
        if (!isMachinePhase && isNextPhaseMachine) {
            innerDsl
                    .update(JOB_PART_OPERATION)
                    .set(JOB_PART_OPERATION.STATUS, JobStatus.READY.getCode())
                    .set(JOB_PART_OPERATION.READY_AT,
                            DSL.coalesce(JOB_PART_OPERATION.READY_AT, now))
                    .where(JOB_PART_OPERATION.JOB_PART_ID.eq(jobPartId))
                    .and(JOB_PART_OPERATION.MACHINE_QUEUE_POSITION.eq(
                            DSL.select(DSL.min(JOB_PART_OPERATION.MACHINE_QUEUE_POSITION))
                                    .from(JOB_PART_OPERATION)
                                    .where(JOB_PART_OPERATION.JOB_PART_ID.eq(jobPartId))
                    ))
                    .and(JOB_PART_OPERATION.STATUS.eq(JobStatus.AWAITING.getCode()))
                    .execute();
        }

        Integer jobId = null;
        if (completeCurrent) {
            jobId = innerDsl.update(JOB_PART)
                    .set(JOB_PART.STARTED_AT,
                            DSL.coalesce(JOB_PART.STARTED_AT, now))
                    .set(JOB_PART.STATUS, JobStatus.STARTED.getCode())
                    .where(JOB_PART.ID.eq(jobPartId))
                    .and(JOB_PART.STATUS.ne(JobStatus.COMPLETED.getCode()))
                    .returningResult(JOB_PART.JOB_ID)
                    .fetchOne(JOB_PART.JOB_ID);

            if (jobId != null) {
                innerDsl.update(JOB)
                        .set(JOB.STARTED_AT,
                                DSL.coalesce(JOB.STARTED_AT, now))
                        .where(JOB.ID.eq(jobId))
                        .and(JOB.STATUS.ne(JobStatus.COMPLETED.getCode()))
                        .execute();

                updateJobStatus(jobId, innerDsl);
            }
        }

        return new PhaseSummary(jobId, jobPartId, nextJobPartPhaseId, nextJobPartPhaseNumber);
    }

    private static boolean advancePhaseByRules(
            DSLContext innerDsl,
            Integer jobPartPhaseId,
            OffsetDateTime now
    ) {
        if (jobPartPhaseId == null) {
            return false;
        }

        var params = innerDsl.selectFrom(JOB_PART_PARAMS)
                .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(jobPartPhaseId))
                .orderBy(JOB_PART_PARAMS.ORDER).fetch();

        JobStatus startStatus = getStatusConsideringAwait(params);
        Condition condition;
        if (startStatus == JobStatus.READY) {
            condition = JOB_PART_PHASES.STATUS.eq(JobStatus.AWAITING.getCode());
        } else {
            condition = JOB_PART_PHASES.STATUS.in(JobStatus.AWAITING.getCode(),
                    JobStatus.READY.getCode());
        }

        return innerDsl.update(JOB_PART_PHASES)
                .set(JOB_PART_PHASES.STATUS, startStatus.getCode())
                .set(JOB_PART_PHASES.READY_AT, DSL.coalesce(JOB_PART_PHASES.READY_AT, now))
                .set(JOB_PART_PHASES.STARTED_AT,
                        startStatus == JobStatus.STARTED
                                ? DSL.coalesce(JOB_PART_PHASES.STARTED_AT, now)
                                : JOB_PART_PHASES.STARTED_AT)
                .where(JOB_PART_PHASES.ID.eq(jobPartPhaseId))
                .and(condition)
                .execute() > 0;
    }

    private static void advanceLinkedPhases(
            DSLContext innerDsl,
            int jobPartId,
            int previousPhaseNumber,
            OffsetDateTime now
    ) {
        Integer linkedPhaseNumber = previousPhaseNumber;

        while (linkedPhaseNumber != null) {
            var linkedPhase = innerDsl.select(JOB_PART_PHASES.ID, JOB_PART_PHASES.PHASE_NUMBER,
                            PHASE.USAGE)
                    .from(JOB_PART_PHASES)
                    .join(PHASE).on(JOB_PART_PHASES.PHASE_ID.eq(PHASE.ID))
                    .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                    .and(JOB_PART_PHASES.PHASE_NUMBER.gt(linkedPhaseNumber))
                    .orderBy(JOB_PART_PHASES.PHASE_NUMBER)
                    .limit(1)
                    .fetchOne();

            if (linkedPhase == null
                    || (linkedPhase.get(PHASE.USAGE)
                    & ProductServiceImpl.USAGE_START_WITH_PREVIOUS_PHASE) == 0) {
                return;
            }

            boolean advanced = advancePhaseByRules(
                    innerDsl,
                    linkedPhase.get(JOB_PART_PHASES.ID),
                    now
            );
            if (!advanced) {
                return;
            }

            linkedPhaseNumber = linkedPhase.get(JOB_PART_PHASES.PHASE_NUMBER);
        }
    }

    private static String getMachineName(DSLContext innerDsl, Integer machineId) {
        if (machineId == null) {
            return "machine";
        }

        Machine machine = getMachinesById(innerDsl).get(machineId);

        return machine == null ? "machine " + machineId : machine.name();
    }

    private static LinkedHashMap<Integer, Machine> getMachinesById(DSLContext dsl) {
        if (MACHINES_BY_ID == null) {
            MACHINES_BY_ID = dsl.selectFrom(MACHINES)
                    .orderBy(MACHINES.ID.asc())
                    .fetchMap(
                            MACHINES.ID,
                            record -> new Machine(
                                    record.get(MACHINES.ID),
                                    record.get(MACHINES.NAME),
                                    record.get(MACHINES.GROUP),
                                    record.get(MACHINES.THICKNESS_SETUP),
                                    record.get(MACHINES.EDGE_SETUP),
                                    record.get(MACHINES.PITCH_SETUP),
                                    record.get(MACHINES.PROFILE_SETUP),
                                    record.get(MACHINES.MAJOR_PROFILE_SETUP)
                            )
                    )
                    .entrySet()
                    .stream()
                    .collect(Collectors.toMap(
                            Entry::getKey,
                            Entry::getValue,
                            (first, _) -> first,
                            LinkedHashMap::new
                    ));
        }

        return MACHINES_BY_ID;
    }

    private static boolean hasOutstandingMachineAwaitParam(
            DSLContext innerDsl,
            int jobPartPhaseId,
            int machineId
    ) {
        return innerDsl.fetchExists(
                innerDsl.selectOne()
                        .from(JOB_PART_PARAMS)
                        .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(jobPartPhaseId))
                        .and(JOB_PART_PARAMS.MACHINE_ID.eq(machineId))
                        .and(
                                JOB_PART_PARAMS.CONFIG.startsWith("AWAIT(")
                                        .or(JOB_PART_PARAMS.CONFIG.startsWith("SIGN("))
                        )
                        .and(
                                JOB_PART_PARAMS.VALUE.isNull()
                                        .or(DSL.trim(JOB_PART_PARAMS.VALUE).eq(""))
                        )
        );
    }

    private static JobStatus getStatusConsideringAwait(
            org.jooq.Result<JobPartParamsRecord> params) {
        for (var param : params) {
            boolean isAwait = param.getConfig().startsWith("AWAIT(");

            if (isAwait) {
                if (param.getValue() == null) {
                    return JobStatus.READY;
                }
                return JobStatus.STARTED;
            }
        }

        return JobStatus.STARTED;

    }

    private String normalize(String value) {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Condition rowHasNoValueAfterSignOff(Map<Integer, ParamSignOff> signOffParams) {
        Condition condition = JOB_PART_PARAMS.VALUE.isNull()
                .or(DSL.trim(JOB_PART_PARAMS.VALUE).eq(""));

        for (Entry<Integer, ParamSignOff> entry : signOffParams.entrySet()) {
            if (normalize(entry.getValue().value()) != null) {
                condition = condition.and(JOB_PART_PARAMS.ID.ne(entry.getKey()));
            }
        }

        return condition;
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<JobPartParam>> getJobPartParams(Integer paramId) {
        return TryUtils.tryCatch(() -> outerDsl.transactionResult(configuration -> {
            DSLContext dsl = configuration.dsl();

            Integer phaseId = dsl
                    .select(JOB_PART_PARAMS.JOB_PART_PHASE_ID)
                    .from(JOB_PART_PARAMS)
                    .where(JOB_PART_PARAMS.ID.eq(paramId))
                    .fetchOne(JOB_PART_PARAMS.JOB_PART_PHASE_ID);

            if (phaseId == null) {
                throw new IllegalArgumentException(
                        "No job_part_params found for id " + paramId);
            }

            return dsl
                    .selectFrom(JOB_PART_PARAMS)
                    .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(phaseId))
                    .orderBy(JOB_PART_PARAMS.ORDER.asc(), JOB_PART_PARAMS.ID.asc())
                    .fetch(DatabaseServiceImpl::getJobPartParam);
        }));
    }

    @Override
    public Result<Customer> updateCustomer(Customer customer) {
        CUSTOMERS_MAP = null;
        return TryUtils.tryCatch(() -> outerDsl.update(CUSTOMER)
                .set(CUSTOMER.CODE, customer.code())
                .set(CUSTOMER.NAME, customer.name())
                .set(CUSTOMER.ZONE, customer.zone())
                .set(CUSTOMER.CONTACT, customer.contact())
                .set(CUSTOMER.CONTACT_NUMBER, customer.contactNumber())
                .set(CUSTOMER.PROFORMA, customer.proforma())
                .where(CUSTOMER.ID.eq(customer.id()))
                .execute()).map(_ -> customer);
    }

    private static JobPartParam getJobPartParam(JobPartParamsRecord jobPartParamsRecord) {
        return new JobPartParam(jobPartParamsRecord.getId(),
                jobPartParamsRecord.getOriginalParamId(),
                0, jobPartParamsRecord.getInput(),
                jobPartParamsRecord.getJobPartPhaseId(),
                jobPartParamsRecord.getJobPartPhaseId(),
                jobPartParamsRecord.getPack(),
                jobPartParamsRecord.getName(), jobPartParamsRecord.getValue(),
                jobPartParamsRecord.getValuedAt(), jobPartParamsRecord.getConfig(),
                jobPartParamsRecord.getStatus(), jobPartParamsRecord.getMachineId(),
                jobPartParamsRecord.getOrder());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<String> getPhaseName(int phaseId) {
        return TryUtils.tryCatch(() -> {
            String desc = outerDsl.select(PHASE.DESCRIPTION)
                    .from(PHASE)
                    .where(PHASE.ID.eq(phaseId)).fetchOne(PHASE.DESCRIPTION);
            if (desc == null) {
                throw new DataException("Failed to insert Phase, no ID returned");
            }
            return desc;
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<PhaseParam>> getPhaseParamsForResolving(int phaseId, String phaseName) {
        return TryUtils.tryCatch(() -> {
            var phaseParams = outerDsl.selectFrom(PHASE_PARAM)
                    .where(PHASE_PARAM.PHASE_ID.eq(phaseId))
                    .orderBy(PHASE_PARAM.ORDER)
                    .fetch(r -> getResolvablePhaseParam(phaseName, r));
            if (phaseParams.isEmpty()) {
                return List.of(new PhaseParam(phaseId, phaseName, null, null, null, null, 1,
                        null, 0, Collections.emptyList(), null, null));
            }
            return phaseParams;
        });

    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Phase> createPhase(CreatePhase phase) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(connection -> {
                    DSLContext innerDsl = connection.dsl();

                    Integer id = innerDsl.insertInto(PHASE)
                            .set(PHASE.DESCRIPTION, phase.description())
                            .set(PHASE.ENABLED, true)
                            .set(PHASE.USAGE, phase.usage())
                            .set(PHASE.MACHINE_IDS, phase.machineIds().toArray(Integer[]::new))
                            .set(PHASE.CLONED_FROM_PHASE_ID, phase.clonedFromPhaseId())
                            .returning(PHASE.ID)
                            .fetchOne(PHASE.ID);
                    if (id == null) {
                        throw new DataException("Failed to insert Phase, no ID returned");
                    }

                    List<PhaseParamData> params = new ArrayList<>();
                    for (int i = 0; i < phase.params().size(); i++) {
                        PhaseParamData phaseParam = phase.params().get(i);
                        int index = i + 1;
                        Integer paramId = innerDsl.insertInto(PHASE_PARAM)
                                .set(PHASE_PARAM.PHASE_ID, id)
                                .set(PHASE_PARAM.INPUT, phaseParam.input())
                                .set(PHASE_PARAM.CONFIG, phaseParam.paramConfig())
                                .set(PHASE_PARAM.NAME, phaseParam.paramName())
                                .set(PHASE_PARAM.CLONED_FROM_PHASE_PARAM_ID,
                                        phaseParam.clonedFromPhaseParamId())
                                .set(PHASE_PARAM.ORDER, index)
                                .returning(PHASE_PARAM.ID)
                                .fetchOne(PHASE_PARAM.ID);
                        if (paramId == null) {
                            throw new DataException(
                                    "Failed to insert phase parameter, no ID returned");
                        }
                        params.add(new PhaseParamData(paramId, phaseParam.paramName(),
                                phaseParam.paramConfig(), phaseParam.input(), "",
                                phaseParam.clonedFromPhaseParamId()));
                    }
                    return new Phase(id, phase.description(), params, 0, phase.usage(),
                            phase.machineIds(), phase.clonedFromPhaseId());
                }));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Phase> updatePhaseLabels(int phaseId, CreatePhase phase) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(connection -> {
                    DSLContext innerDsl = connection.dsl();

                    int updated = innerDsl.update(PHASE)
                            .set(PHASE.DESCRIPTION, phase.description())
                            .where(PHASE.ID.eq(phaseId))
                            .and(PHASE.ENABLED.eq(true))
                            .execute();

                    if (updated != 1) {
                        throw new DataException("Failed to update phase labels: " + phaseId);
                    }

                    var existingParams = innerDsl.selectFrom(PHASE_PARAM)
                            .where(PHASE_PARAM.PHASE_ID.eq(phaseId))
                            .orderBy(PHASE_PARAM.ORDER.asc())
                            .fetch();

                    if (existingParams.size() != phase.params().size()) {
                        throw new DataException(
                                "Cannot update labels because phase parameters have changed");
                    }

                    List<PhaseParamData> params = new ArrayList<>();
                    for (int i = 0; i < phase.params().size(); i++) {
                        PhaseParamData requested = phase.params().get(i);
                        var existing = existingParams.get(i);

                        if (!Objects.equals(existing.getId(), requested.phaseParamId())
                                || !Objects.equals(existing.getConfig(), requested.paramConfig())
                                || !Objects.equals(existing.getInput(), requested.input())) {
                            throw new DataException(
                                    "Cannot update labels because phase parameter configuration has changed");
                        }

                        innerDsl.update(PHASE_PARAM)
                                .set(PHASE_PARAM.NAME, requested.paramName())
                                .where(PHASE_PARAM.ID.eq(requested.phaseParamId()))
                                .execute();

                        params.add(new PhaseParamData(requested.phaseParamId(), requested.paramName(),
                                requested.paramConfig(), requested.input(), "",
                                requested.clonedFromPhaseParamId()));
                    }

                    return new Phase(phaseId, phase.description(), params, 0, phase.usage(),
                            phase.machineIds(), phase.clonedFromPhaseId());
                }));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Boolean> replacePhaseForAllProducts(int oldPhaseId, int newPhaseId) {
        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(connection -> {
                    DSLContext innerDsl = connection.dsl();

                    boolean oldPhaseExists = innerDsl.fetchExists(
                            innerDsl.selectOne()
                                    .from(PHASE)
                                    .where(PHASE.ID.eq(oldPhaseId))
                                    .and(PHASE.ENABLED.eq(true))
                    );

                    boolean newPhaseExists = innerDsl.fetchExists(
                            innerDsl.selectOne()
                                    .from(PHASE)
                                    .where(PHASE.ID.eq(newPhaseId))
                                    .and(PHASE.ENABLED.eq(true))
                    );

                    if (!oldPhaseExists || !newPhaseExists) {
                        throw new DataException("Cannot replace phase " + oldPhaseId
                                + " with phase " + newPhaseId);
                    }

                    innerDsl.update(PRODUCT_PHASE)
                            .set(PRODUCT_PHASE.PHASE_ID, newPhaseId)
                            .where(PRODUCT_PHASE.PHASE_ID.eq(oldPhaseId))
                            .execute();

                    return true;
                }));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<Customer>> getCustomers() {
        return TryUtils.tryCatch(() ->
                getCustomers(outerDsl).values().stream().toList());

    }

    private static LinkedHashMap<Integer, Customer> getCustomers(DSLContext dsl) {
        if (CUSTOMERS_MAP == null) {
            CUSTOMERS_MAP = dsl.selectFrom(CUSTOMER)
                    .orderBy(CUSTOMER.NAME.asc())
                    .fetch(DatabaseServiceImpl::getCustomer).stream().collect(Collectors.toMap(
                            Customer::id,
                            Function.identity(),
                            (a, _) -> a,
                            LinkedHashMap::new
                    ));
        }
        return CUSTOMERS_MAP;
    }

    private static Customer getCustomer(CustomerRecord customerRecord) {
        return new Customer(customerRecord.getId(),
                customerRecord.getCode(),
                customerRecord.getName(),
                customerRecord.getZone(),
                customerRecord.getContact(),
                customerRecord.getContactNumber(),
                customerRecord.getProforma(),
                customerRecord.getEnabled());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<Carrier>> getCarriers() {
        return TryUtils.tryCatch(() ->
                outerDsl.selectFrom(CARRIER)
                        .orderBy(CARRIER.NAME.asc())
                        .fetch(DatabaseServiceImpl::getCarrier));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Customer> createCustomer(Customer customer) {
        CUSTOMERS_MAP = null;
        return TryUtils.tryCatch(() -> outerDsl.insertInto(CUSTOMER)
                        .set(CUSTOMER.CODE, customer.code())
                        .set(CUSTOMER.NAME, customer.name())
                        .set(CUSTOMER.ZONE, customer.zone())
                        .set(CUSTOMER.CONTACT, customer.contact())
                        .set(CUSTOMER.CONTACT_NUMBER, customer.contactNumber())
                        .set(CUSTOMER.PROFORMA, customer.proforma())
                        .returning(CUSTOMER.ID)
                        .fetchOne(CUSTOMER.ID))
                .map(id -> new Customer(id, customer.code(), customer.name(), customer.zone(),
                        customer.contact(),
                        customer.contactNumber(), customer.proforma(), true));

    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Carrier> createCarrier(CreateCarrier carrier) {
        return TryUtils.tryCatch(() -> outerDsl.insertInto(CARRIER)
                        .set(CARRIER.CODE, carrier.code())
                        .set(CARRIER.NAME, carrier.name())
                        .set(CARRIER.CONTACT_NAME, carrier.contactName())
                        .set(CARRIER.CONTACT_NUMBER, carrier.contactNumber())
                        .set(CARRIER.ENABLED, true)
                        .returning(CARRIER.ID)
                        .fetchOne(CARRIER.ID))
                .map(id -> new Carrier(id, carrier.code(), carrier.name(), true));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Job> createJob(CreateJob
                    job, Function<CreateJobPart, Integer> partStatusProvider,
            BiFunction<CreateJobPartPhase, Integer, Integer> phaseStatusProvider,
            Function<PhaseParamEvaluatorInput, ConfigValuePair> paramConfigEvaluator,
            Function<Long, String> initialPalletNameProvider,
            int jobStatus) {

        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(connection -> {
                    OffsetDateTime now = OffsetDateTime.now();
                    DSLContext innerDsl = connection.dsl();
                    long jobNumber = getNextJobNumber(innerDsl);
                    validateCrossJobPhases(innerDsl, job.parts());

                    Integer jobId = innerDsl.insertInto(JOB)
                            .set(JOB.NUMBER, jobNumber)
                            .set(JOB.PARTS, job.parts().size())
                            .set(JOB.DUE, job.due())
                            .set(JOB.CUSTOMER_ID, job.customer())
                            .set(JOB.CARRIER_ID, job.carrier())
                            .set(JOB.CALL_OFF, job.callOff())
                            .set(JOB.PAYMENT_CONFIRMED, job.paymentConfirmed())
                            .set(JOB.STATUS, jobStatus)
                            .returning(JOB.ID)
                            .fetchOne(JOB.ID);

                    if (jobId == null) {
                        throw new DataException("Failed to insert Job, no ID returned");
                    }

                    String initialPalletName = initialPalletNameProvider.apply(jobNumber);
                    int partNo = 1;
                    boolean autoScheduledAnyPart = false;
                    List<JobPart> jobParts = new ArrayList<>();
                    for (CreateJobPart part : job.parts()) {
                        Product product = getKnownProduct(part.productId());
                        final List<Integer> machines = product.machinery().stream()
                                .map(ProductMachine::id).toList();
                        int partStatus = partStatusProvider.apply(part);
                        Integer partId = innerDsl.insertInto(JOB_PART)
                                .set(JOB_PART.JOB_ID, jobId)
                                .set(JOB_PART.PART_NUMBER, partNo)
                                .set(JOB_PART.PRODUCT_ID, part.productId())
                                .set(JOB_PART.QUANTITY, part.quantity())
                                .set(JOB_PART.FROM_CALL_OFF, part.fromCallOff())
                                .set(JOB_PART.MATERIAL_AVAILABLE, part.materialAvailable())
                                .set(JOB_PART.STATUS, partStatus)
                                .returning(JOB_PART.ID)
                                .fetchOne(JOB_PART.ID);
                        if (partId == null) {
                            throw new DataException(
                                    "Failed to insert Job Part, no ID returned");
                        }

                        int phaseNo = 1;
                        List<JobPartPhase> jobPartPhases = new ArrayList<>();
                        List<JobPartParam> partParams = new ArrayList<>();
                        Integer status = -1;

                        List<CreateJobPartParam> params = new ArrayList<>(part.params());
                        for (CreateJobPartPhase phase : part.phases()) {
                            status = phaseStatusProvider.apply(phase, status);
                            Integer partPhaseId = innerDsl.insertInto(JOB_PART_PHASES)
                                    .set(JOB_PART_PHASES.JOB_PART_ID, partId)
                                    .set(JOB_PART_PHASES.PHASE_ID, phase.phaseId())
                                    .set(JOB_PART_PHASES.PHASE_NUMBER, phaseNo)
                                    .set(JOB_PART_PHASES.SPECIAL_INSTRUCTION,
                                            phase.specialInstructions())
                                    .set(JOB_PART_PHASES.STATUS, status)
                                    .returning(JOB_PART_PHASES.ID)
                                    .fetchOne(JOB_PART_PHASES.ID);
                            if (partPhaseId == null) {
                                throw new DataException(
                                        "Failed to insert Job Part Phase, no ID returned");
                            }

                            jobPartPhases.add(new JobPartPhase(partPhaseId, partId,
                                    phaseNo, phase.specialInstructions(), status, "()", 0));
                            partParams.addAll(
                                    addParams(innerDsl, phase.phaseId(), partPhaseId, phaseNo,
                                            expandPackParams(innerDsl, phase.phaseId(),
                                                    phaseNo, part.quantity(), product.packSize(),
                                                    initialPalletName, params),
                                            now).values());
                            phaseNo++;
                        }
                        int persistedPartStatus = autoScheduleNoMachinePhaseJobPart(
                                innerDsl, jobId, partId, part, product, partStatus,
                                paramConfigEvaluator, initialPalletName, now);
                        autoScheduledAnyPart = autoScheduledAnyPart
                                || persistedPartStatus != partStatus;
                        partNo++;
                        jobParts.add(
                                new JobPart(partId, part.productId(), "()", "()",
                                        part.quantity(),
                                        part.fromCallOff(), part.materialAvailable(),
                                        jobPartPhases,
                                        partParams,
                                        persistedPartStatus, partNo, machines, product.packSize()));
                    }
                    int persistedJobStatus = jobStatus;
                    if (autoScheduledAnyPart) {
                        updateJobStatus(jobId, innerDsl);
                        persistedJobStatus = getEffectiveJobStatus(innerDsl, jobId, jobStatus);
                    }
                    return new Job(jobId, jobNumber, job.due(), job.customer(), job.carrier(),
                            job.callOff(), jobParts, persistedJobStatus, job.paymentConfirmed());
                }));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Job> updateJob(UpdateJob
                    job, Function<CreateJobPart, Integer> partStatusProvider,
            BiFunction<CreateJobPartPhase, Integer, Integer> phaseStatusProvider,
            Function<PhaseParamEvaluatorInput, ConfigValuePair> paramConfigEvaluator,
            Function<Long, String> initialPalletNameProvider,
            int jobStatus) {

        return TryUtils.tryCatch(() ->
                outerDsl.transactionResult(connection -> {
                    final OffsetDateTime now = OffsetDateTime.now();
                    DSLContext innerDsl = connection.dsl();
                    validateCrossJobPhases(innerDsl, job.parts());

                    var existingJob = innerDsl.selectFrom(JOB)
                            .where(JOB.ID.eq(job.jobId()))
                            .fetchOne();

                    if (existingJob == null) {
                        throw new DataException("Failed to update Job, no row found");
                    }

                    JobStatus currentStatus = JobStatus.fromCode(
                            getEffectiveJobStatus(innerDsl, job.jobId(),
                                    existingJob.getStatus())
                    );
                    if (currentStatus == JobStatus.SCHEDULED
                            || currentStatus == JobStatus.STARTED
                            || currentStatus == JobStatus.COMPLETED) {
                        throw new DataException(
                                "Cannot update job " + job.jobId() + " because it is "
                                        + currentStatus);
                    }

                    Long jobNumber = innerDsl.update(JOB)
                            .set(JOB.PARTS, job.parts().size())
                            .set(JOB.DUE, job.due())
                            .set(JOB.CUSTOMER_ID, job.customer())
                            .set(JOB.CARRIER_ID, job.carrier())
                            .set(JOB.CALL_OFF, job.callOff())
                            .set(JOB.PAYMENT_CONFIRMED, job.paymentConfirmed())
                            .set(JOB.STATUS, jobStatus)
                            .where(JOB.ID.eq(job.jobId()))
                            .returning(JOB.NUMBER)
                            .fetchOne(JOB.NUMBER);

                    if (jobNumber == null) {
                        throw new DataException("Failed to update Job, no row found");
                    }

                    List<Integer> existingPartIds = innerDsl
                            .select(JOB_PART.ID)
                            .from(JOB_PART)
                            .where(JOB_PART.JOB_ID.eq(job.jobId()))
                            .fetch(JOB_PART.ID);

                    if (!existingPartIds.isEmpty()) {
                        innerDsl.deleteFrom(JOB_PART_PARAMS)
                                .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.in(
                                        innerDsl.select(JOB_PART_PHASES.ID)
                                                .from(JOB_PART_PHASES)
                                                .where(JOB_PART_PHASES.JOB_PART_ID.in(
                                                        existingPartIds))
                                ))
                                .execute();

                        innerDsl.deleteFrom(JOB_PART_PHASES)
                                .where(JOB_PART_PHASES.JOB_PART_ID.in(existingPartIds))
                                .execute();

                        innerDsl.deleteFrom(JOB_PART)
                                .where(JOB_PART.ID.in(existingPartIds))
                                .execute();
                    }

                    String initialPalletName = initialPalletNameProvider.apply(jobNumber);
                    int partNo = 1;
                    boolean autoScheduledAnyPart = false;
                    List<JobPart> jobParts = new ArrayList<>();
                    for (CreateJobPart part : job.parts()) {
                        Product product = getKnownProduct(part.productId());
                        final List<Integer> machines = product.machinery().stream()
                                .map(ProductMachine::id).toList();
                        int partStatus = partStatusProvider.apply(part);
                        Integer partId = innerDsl.insertInto(JOB_PART)
                                .set(JOB_PART.JOB_ID, job.jobId())
                                .set(JOB_PART.PART_NUMBER, partNo)
                                .set(JOB_PART.PRODUCT_ID, part.productId())
                                .set(JOB_PART.QUANTITY, part.quantity())
                                .set(JOB_PART.FROM_CALL_OFF, part.fromCallOff())
                                .set(JOB_PART.MATERIAL_AVAILABLE, part.materialAvailable())
                                .set(JOB_PART.STATUS, partStatus)
                                .returning(JOB_PART.ID)
                                .fetchOne(JOB_PART.ID);
                        if (partId == null) {
                            throw new DataException(
                                    "Failed to insert Job Part, no ID returned");
                        }

                        int phaseNo = 1;
                        List<JobPartPhase> jobPartPhases = new ArrayList<>();
                        List<JobPartParam> partParams = new ArrayList<>();
                        Integer status = -1;

                        List<CreateJobPartParam> params = new ArrayList<>(part.params());
                        for (CreateJobPartPhase phase : part.phases()) {
                            status = phaseStatusProvider.apply(phase, status);
                            Integer partPhaseId = innerDsl.insertInto(JOB_PART_PHASES)
                                    .set(JOB_PART_PHASES.JOB_PART_ID, partId)
                                    .set(JOB_PART_PHASES.PHASE_ID, phase.phaseId())
                                    .set(JOB_PART_PHASES.PHASE_NUMBER, phaseNo)
                                    .set(JOB_PART_PHASES.SPECIAL_INSTRUCTION,
                                            phase.specialInstructions())
                                    .set(JOB_PART_PHASES.STATUS, status)
                                    .returning(JOB_PART_PHASES.ID)
                                    .fetchOne(JOB_PART_PHASES.ID);
                            if (partPhaseId == null) {
                                throw new DataException(
                                        "Failed to insert Job Part Phase, no ID returned");
                            }

                            jobPartPhases.add(new JobPartPhase(partPhaseId, partId,
                                    phaseNo, phase.specialInstructions(), status, "()", 0));
                            partParams.addAll(
                                    addParams(innerDsl, phase.phaseId(), partPhaseId, phaseNo,
                                            expandPackParams(innerDsl, phase.phaseId(),
                                                    phaseNo, part.quantity(), product.packSize(),
                                                    initialPalletName, params),
                                            now).values());
                            phaseNo++;
                        }
                        int persistedPartStatus = autoScheduleNoMachinePhaseJobPart(
                                innerDsl, job.jobId(), partId, part, product, partStatus,
                                paramConfigEvaluator, initialPalletName, now);
                        autoScheduledAnyPart = autoScheduledAnyPart
                                || persistedPartStatus != partStatus;
                        partNo++;
                        jobParts.add(
                                new JobPart(partId, part.productId(), "()", "()",
                                        part.quantity(),
                                        part.fromCallOff(), part.materialAvailable(),
                                        jobPartPhases,
                                        partParams,
                                        persistedPartStatus, partNo, machines, product.packSize()));
                    }
                    int persistedJobStatus = jobStatus;
                    if (autoScheduledAnyPart) {
                        updateJobStatus(job.jobId(), innerDsl);
                        persistedJobStatus = getEffectiveJobStatus(innerDsl, job.jobId(),
                                jobStatus);
                    }
                    return new Job(job.jobId(), jobNumber, job.due(), job.customer(),
                            job.carrier(),
                            job.callOff(), jobParts, persistedJobStatus, job.paymentConfirmed());
                }));
    }

    private int autoScheduleNoMachinePhaseJobPart(
            DSLContext innerDsl,
            int jobId,
            int partId,
            CreateJobPart part,
            Product product,
            int partStatus,
            Function<PhaseParamEvaluatorInput, ConfigValuePair> paramConfigEvaluator,
            String initialPalletName,
            OffsetDateTime now) throws PhaseNotCompletedException {
        if (partStatus != JobStatus.SCHEDULABLE.getCode()
                || (!part.fromCallOff() && part.phases().isEmpty())
                || hasMachinePhase(innerDsl, part.phases())) {
            return partStatus;
        }

        CreateScheduledJobPart scheduledJobPart = new CreateScheduledJobPart(
                jobId,
                partId,
                0,
                0,
                part.quantity(),
                0,
                0,
                0,
                0,
                null,
                null,
                null,
                0,
                part.productId(),
                null
        );

        createScheduleParamsAndSetScheduled(
                innerDsl,
                scheduledJobPart,
                product,
                getJobPartPhaseData(innerDsl, partId),
                Map.of(),
                paramConfigEvaluator,
                _ -> initialPalletName,
                now
        );

        processPhaseChanges(innerDsl, partId, false, true, null, 0, null, now);
        return JobStatus.SCHEDULED.getCode();
    }

    private static boolean hasMachinePhase(DSLContext innerDsl, List<CreateJobPartPhase> phases) {
        List<Integer> phaseIds = phases.stream()
                .map(CreateJobPartPhase::phaseId)
                .toList();

        return innerDsl.fetchExists(
                innerDsl.selectOne()
                        .from(PHASE)
                        .where(PHASE.ID.in(phaseIds))
                        .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_PER_MACHINE).gt(0))
        );
    }

    private static void validateCrossJobPhases(DSLContext innerDsl, List<CreateJobPart> parts) {
        if (parts == null || parts.size() <= 1) {
            return;
        }

        Set<Integer> crossJobPhaseIds = getCrossJobPhaseIds(innerDsl, parts);
        if (crossJobPhaseIds.isEmpty()) {
            return;
        }

        int partNumber = 1;
        for (CreateJobPart part : parts) {
            List<Integer> partPhaseIds = part.phases().stream()
                    .map(CreateJobPartPhase::phaseId)
                    .toList();

            for (Integer crossJobPhaseId : crossJobPhaseIds) {
                long count = partPhaseIds.stream()
                        .filter(phaseId -> Objects.equals(phaseId, crossJobPhaseId))
                        .count();

                if (count == 0) {
                    String phaseName = getPhaseNameInTransaction(innerDsl, crossJobPhaseId);
                    throw new DataException(
                            "Cross job phase '" + phaseName + "' must exist on every job part");
                }

                if (count > 1) {
                    String phaseName = getPhaseNameInTransaction(innerDsl, crossJobPhaseId);
                    throw new DataException(
                            "Cross job phase '" + phaseName + "' appears more than once on part "
                                    + partNumber);
                }
            }

            partNumber++;
        }
    }

    private static Set<Integer> getCrossJobPhaseIds(DSLContext innerDsl,
            List<CreateJobPart> parts) {
        Set<Integer> candidatePhaseIds = parts.stream()
                .filter(Objects::nonNull)
                .flatMap(part -> part.phases().stream())
                .map(CreateJobPartPhase::phaseId)
                .collect(Collectors.toSet());

        if (candidatePhaseIds.isEmpty()) {
            return Set.of();
        }

        return new HashSet<>(innerDsl
                .select(PHASE.ID)
                .from(PHASE)
                .where(PHASE.ID.in(candidatePhaseIds))
                .and(PHASE.USAGE.bitAnd(ProductServiceImpl.USAGE_CROSS_JOB).gt(0))
                .fetch(PHASE.ID));
    }

    private static String getPhaseNameInTransaction(DSLContext innerDsl, int phaseId) {
        String phaseName = innerDsl
                .select(PHASE.DESCRIPTION)
                .from(PHASE)
                .where(PHASE.ID.eq(phaseId))
                .fetchOne(PHASE.DESCRIPTION);

        return phaseName == null ? String.valueOf(phaseId) : phaseName;
    }

    private Map<UUID, JobPartParam> addParams(DSLContext innerDsl, int phaseId,
            int jobPartPhaseId,
            int phaseNo,
            List<CreateJobPartParam> params,
            OffsetDateTime now) {
        Map<UUID, JobPartParam> partParams = new LinkedHashMap<>();
        for (CreateJobPartParam param : params) {
            if (param.phaseNumber() == phaseNo) {

                String config;
                String name;
                int order;
                int input;
                if (param.paramId() == GENERATED_PARAM_ID || param.input() != null) {
                    config = param.config();
                    name = param.name();
                    order = param.order();
                    input = param.input();
                } else {
                    var paramData = innerDsl.selectFrom(PHASE_PARAM)
                            .where(PHASE_PARAM.ID.eq(param.paramId())).fetchOne();
                    if (paramData == null) {
                        throw new DataException(
                                "Failed to find Param, for id " + param.paramId());
                    }
                    config = param.config() == null ? paramData.getConfig() : param.config();
                    name = paramData.getName();
                    order = paramData.getOrder();
                    input = paramData.getInput();
                }

                OffsetDateTime valueTime = param.value() == null ? null : now;
                int partPhaseId = param.jobPartPhaseId() == 0 ? jobPartPhaseId
                        : param.jobPartPhaseId();
                Integer paramId = innerDsl.insertInto(JOB_PART_PARAMS)
                        .set(JOB_PART_PARAMS.JOB_PART_PHASE_ID, partPhaseId
                        )
                        .set(JOB_PART_PARAMS.NAME, name)
                        .set(JOB_PART_PARAMS.ORIGINAL_PARAM_ID, param.paramId())
                        .set(JOB_PART_PARAMS.INPUT, input)
                        .set(JOB_PART_PARAMS.CONFIG, config)
                        .set(JOB_PART_PARAMS.PACK, param.pack())
                        .set(JOB_PART_PARAMS.MACHINE_ID, param.machineId())
                        .set(JOB_PART_PARAMS.ORDER, order)
                        .set(JOB_PART_PARAMS.VALUE, param.value())
                        .set(JOB_PART_PARAMS.VALUED_AT, valueTime)
                        .set(JOB_PART_PARAMS.STATUS, ParamStatus.INITIALISED.getCode())
                        .returning(JOB_PART_PARAMS.ID)
                        .fetchOne(JOB_PART_PARAMS.ID);
                if (paramId == null) {
                    throw new DataException(
                            "Failed to insert Job Part Param, no ID returned");
                }
                UUID tempKey = param.tempKey() == null ? UUID.randomUUID() : param.tempKey();
                partParams.put(tempKey,
                        new JobPartParam(paramId,
                                param.paramId(),
                                param.phaseNumber(), input,
                                phaseId,
                                partPhaseId, param.pack(), name,
                                param.value(), valueTime, config,
                                ParamStatus.INITIALISED.getCode(), param.machineId(), order));
            }
        }

        return partParams;
    }

    private List<CreateJobPartParam> expandPackParams(DSLContext innerDsl, int phaseId,
            int phaseNo, int quantity, int packSize, String initialPalletName,
            List<CreateJobPartParam> params) {
        Integer usage = innerDsl
                .select(PHASE.USAGE)
                .from(PHASE)
                .where(PHASE.ID.eq(phaseId))
                .fetchOne(PHASE.USAGE);

        if (usage == null) {
            return params;
        }

        List<String> packs;
        if ((usage & ProductServiceImpl.USAGE_PER_PRODUCT_PACK) != 0) {
            int effectivePackSize = Math.max(1, packSize);
            int packCount = Math.max(1, Math.ceilDiv(quantity, effectivePackSize));
            packs = LongStream.rangeClosed(1, packCount)
                    .mapToObj(Long::toString)
                    .toList();
        } else if ((usage & ProductServiceImpl.USAGE_PER_PALLET) != 0) {
            packs = Collections.singletonList(initialPalletName);
        } else {
            return params;
        }

        Set<Integer> packedParamIds = params.stream()
                .filter(param -> param.phaseNumber() == phaseNo)
                .filter(param -> param.pack() != null && !param.pack().isBlank())
                .map(CreateJobPartParam::paramId)
                .collect(Collectors.toSet());

        List<CreateJobPartParam> expanded = new ArrayList<>();
        Set<Integer> expandedParamIds = new HashSet<>();
        Set<String> includedPackedParams = new HashSet<>();
        for (CreateJobPartParam param : params) {
            if (param.phaseNumber() != phaseNo) {
                expanded.add(param);
                continue;
            }

            if (param.pack() != null && !param.pack().isBlank()) {
                String key = param.paramId() + "|"
                        + Objects.toString(param.machineId(), "") + "|"
                        + param.pack().trim();
                if (!includedPackedParams.add(key)) {
                    continue;
                }

                expanded.add(param);
                continue;
            }

            if (packedParamIds.contains(param.paramId())
                    || !expandedParamIds.add(param.paramId())) {
                continue;
            }

            for (String pack : packs) {
                expanded.add(new CreateJobPartParam(
                        param.paramId(),
                        param.phaseNumber(),
                        param.config(),
                        param.value(),
                        param.jobPartPhaseId(),
                        UUID.randomUUID(),
                        param.machineId(),
                        param.name(),
                        pack,
                        param.input(),
                        param.order()));
            }
        }

        return expanded;
    }

    private static CreateJobPartParam getCreateJobPartParam(Record phaseParamRecord,
            int phaseNumber, ConfigValuePair configAndValue,
            String pack, Integer machineId) {
        return new CreateJobPartParam(phaseParamRecord.get(PHASE_PARAM.ID), phaseNumber,
                configAndValue.config() == null ? phaseParamRecord.get(PHASE_PARAM.CONFIG)
                        : configAndValue.config(), configAndValue.value(),
                phaseParamRecord.get(JOB_PART_PHASES.ID), UUID.randomUUID(), machineId,
                phaseParamRecord.get(PHASE_PARAM.NAME),
                pack, phaseParamRecord.get(PHASE_PARAM.INPUT),
                phaseParamRecord.get(PHASE_PARAM.ORDER));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<SchedulableJobPart>> getUnscheduled() {
        return TryUtils.tryCatch(() ->
                getSchedulableQuery()
                        .where(JOB_PART.STATUS.eq(JobStatus.SAVED.getCode()))
                        .fetch(r -> getSchedulableJobPart(r, outerDsl)).stream()
                        .flatMap(List::stream).toList());
    }

    private static List<SchedulableJobPart> getSchedulableJobPart(Record jobPartRecord,
            DSLContext innerDsl) {

        var machines = innerDsl.select(PRODUCT_MACHINES.ID, PRODUCT_MACHINES.PRODUCT_ID,
                        PRODUCT_MACHINES.STEP_NUMBER, PRODUCT_MACHINES.MACHINE_ID,
                        PRODUCT_MACHINES.MACHINE_OPTION, PRODUCT_MACHINES.SECONDS_PER_UNIT,
                        PRODUCT_MACHINES.SECONDS_PER_PACK)
                .from(PRODUCT_MACHINES)
                .where(PRODUCT_MACHINES.PRODUCT_ID.eq(
                        jobPartRecord.get(PRODUCT_MACHINES.PRODUCT_ID)))
                .orderBy(PRODUCT_MACHINES.STEP_NUMBER.asc(), PRODUCT_MACHINES.MACHINE_OPTION.asc(),
                        PRODUCT_MACHINES.ID.asc())
                .fetch();
        int stepCount = machines.stream()
                .map(machine -> machine.get(PRODUCT_MACHINES.STEP_NUMBER))
                .collect(Collectors.toSet())
                .size();

        return machines.stream().map(machine -> new SchedulableJobPart(
                jobPartRecord.get(JOB_PART.ID),
                jobPartRecord.get(JOB.ID),
                jobPartRecord.get(JOB.NUMBER),
                jobPartRecord.get(PRODUCTS.NAME),
                jobPartRecord.get(PRODUCTS.OLD_NAME),
                machine.get(PRODUCT_MACHINES.MACHINE_ID),
                jobPartRecord.get(JOB_PART.QUANTITY),
                machine.get(PRODUCT_MACHINES.STEP_NUMBER),
                jobPartRecord.get(PRODUCTS.LENGTH),
                jobPartRecord.get(PRODUCTS.WIDTH),
                jobPartRecord.get(PRODUCTS.THICKNESS),
                jobPartRecord.get(PRODUCTS.EDGE),
                jobPartRecord.get(PRODUCTS.PITCH),
                jobPartRecord.get(PRODUCTS.PROFILE),
                jobPartRecord.get(JOB_PART.STATUS),
                jobPartRecord.get(JOB.STATUS),
                jobPartRecord.get(JOB_PART.PART_NUMBER),
                jobPartRecord.get(JOB.PARTS),
                jobPartRecord.get(JOB.DUE),
                machine.get(PRODUCT_MACHINES.SECONDS_PER_UNIT) * jobPartRecord.get(
                        JOB_PART.QUANTITY),
                machine.get(PRODUCT_MACHINES.SECONDS_PER_PACK) * (jobPartRecord.get(
                        JOB_PART.QUANTITY)
                        / jobPartRecord.get(PRODUCTS.PACK_SIZE) + 1),
                stepCount,
                jobPartRecord.get(JOB_PART.PRODUCT_ID)
        )).toList();
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<SchedulableJobPart>> getSchedulable() {
        return TryUtils.tryCatch(() -> getSchedulableQuery()
                .where(JOB_PART.STATUS.in(
                        JobStatus.SCHEDULABLE.getCode()
                ))
                .orderBy(JOB.DUE.asc())
                .fetch(r -> getSchedulableJobPart(r, outerDsl)).stream()
                .flatMap(List::stream).toList());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<ScheduleForRole> getScheduleForRole(LocalDate from,
            LocalDate to) {
        return TryUtils.tryCatch(() -> {
            Condition condition = DSL.trueCondition();
            if (from != null) {
                condition = condition.and(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.ge(from));
            }
            if (to != null) {
                condition = condition.and(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.le(to));
            }

            Map<Integer, ScheduleSummary> summary =
                    outerDsl.select(
                                    JOB_PART_OPERATION.JOB_PART_ID,
                                    min(JOB_PART_OPERATION.PLANNED_START_AT),
                                    max(JOB_PART_OPERATION.PLANNED_FINISH_AT),
                                    min(JOB_PART_OPERATION.ACTUAL_START_AT)
                            )
                            .from(JOB_PART_OPERATION)
                            .where(condition)
                            .groupBy(JOB_PART_OPERATION.JOB_PART_ID)
                            .fetchMap(
                                    JOB_PART_OPERATION.JOB_PART_ID,
                                    r -> new ScheduleSummary(
                                            r.value2(),
                                            r.value3(),
                                            r.value4()
                                    )
                            );

            Condition jobPartStatusCondition = JOB_PART.STATUS.in(
                    JobStatus.SCHEDULED.getCode(),
                    JobStatus.READY.getCode(),
                    JobStatus.STARTED.getCode()
            );

            if (to != null) {
                jobPartStatusCondition = jobPartStatusCondition.or(
                        JOB_PART.STATUS.eq(JobStatus.COMPLETED.getCode())
                                .and(DSL.exists(
                                        DSL.selectOne()
                                                .from(JOB_PART_OPERATION)
                                                .where(JOB_PART_OPERATION.JOB_PART_ID.eq(
                                                        JOB_PART.ID))
                                                .and(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.eq(to))
                                ))
                );
            }

            Condition roleSchedulePartCondition = jobPartStatusCondition.and(
                    JOB_PART.ID.in(summary.keySet())
                            .or(noOperationDueDateCondition(from, to))
            );

            var paramList = outerDsl.select(
                            JOB.ID,
                            JOB.NUMBER,
                            JOB.PARTS,

                            JOB_PART.ID,
                            JOB_PART.PART_NUMBER,
                            PRODUCTS.NAME,
                            PRODUCTS.OLD_NAME,
                            JOB_PART.QUANTITY,
                            JOB_PART.STATUS,

                            PHASE.DESCRIPTION,
                            JOB_PART_PHASES.ID,
                            JOB_PART_PHASES.PHASE_ID,
                            JOB_PART_PHASES.PHASE_NUMBER,
                            JOB_PART_PHASES.SPECIAL_INSTRUCTION,
                            JOB_PART_PHASES.STATUS,

                            JOB_PART_PARAMS.ID,
                            JOB_PART_PARAMS.NAME,
                            JOB_PART_PARAMS.CONFIG,
                            JOB_PART_PARAMS.MACHINE_ID,
                            JOB_PART_PARAMS.INPUT
                    )
                    .from(JOB_PART)
                    .join(JOB).on(JOB.ID.eq(JOB_PART.JOB_ID))
                    .join(PRODUCTS).on(PRODUCTS.ID.eq(JOB_PART.PRODUCT_ID))
                    .join(JOB_PART_PHASES).on(JOB_PART_PHASES.JOB_PART_ID.eq(JOB_PART.ID))
                    .join(PHASE).on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                    .leftJoin(JOB_PART_PARAMS)
                    .on(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(JOB_PART_PHASES.ID))
                    .where(roleSchedulePartCondition)
                    .orderBy(
                            JOB_PART_PHASES.PHASE_NUMBER,
                            JOB_PART_PARAMS.ORDER.nullsLast(),
                            JOB_PART_PARAMS.ID
                    )
                    .fetch(DatabaseServiceImpl::getScheduledJobPartParam);
            return new ScheduleForRole(paramList, summary);
        });
    }

    private static Condition noOperationDueDateCondition(LocalDate from, LocalDate to) {
        Condition condition = DSL.notExists(
                DSL.selectOne()
                        .from(JOB_PART_OPERATION)
                        .where(JOB_PART_OPERATION.JOB_PART_ID.eq(JOB_PART.ID))
        );

        if (from != null) {
            condition = condition.and(JOB.DUE.ge(from.atStartOfDay().atOffset(ZoneOffset.UTC)));
        }

        if (to != null) {
            condition = condition.and(JOB.DUE.lt(to.plusDays(1).atStartOfDay()
                    .atOffset(ZoneOffset.UTC)));
        }

        return condition;
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<ScheduledJobPartView>> getScheduleForDate(LocalDate date) {
        return getSchedule(null, date, date, 0);
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<ScheduledJobPartView>> getScheduleForMachine(int machineId,
            LocalDate fromDate,
            LocalDate toDate,
            int lookbackDays) {
        return getSchedule(machineId, fromDate, toDate, lookbackDays);
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<JobActivityView>> getJobActivity(LocalDate toDate, int lookbackDays) {
        return TryUtils.tryCatch(() -> {
            LocalDate effectiveToDate = toDate == null ? LocalDate.now() : toDate;
            LocalDate effectiveFromDate = effectiveToDate.minusDays(Math.max(0, lookbackDays));
            OffsetDateTime completedFrom = effectiveToDate.atStartOfDay(ZoneId.systemDefault())
                    .toOffsetDateTime();
            OffsetDateTime completedTo = effectiveToDate.plusDays(1)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toOffsetDateTime();
            Condition scheduledInRange = JOB_PART_OPERATION.SCHEDULED_FOR_DATE.between(
                    effectiveFromDate,
                    effectiveToDate
            );
            Condition completedToday = JOB_PART.COMPLETED_AT.ge(completedFrom)
                    .and(JOB_PART.COMPLETED_AT.lt(completedTo));
            var firstOperation = JOB_PART_OPERATION.as("first_operation");
            Field<Integer> firstSetupMinutes = field(
                    DSL.select(firstOperation.SETUP_MINUTES)
                            .from(firstOperation)
                            .where(firstOperation.JOB_PART_ID.eq(JOB_PART.ID))
                            .orderBy(
                                    firstOperation.PLANNED_START_AT.asc().nullsLast(),
                                    firstOperation.ID.asc()
                            )
                            .limit(1)
            );
            Field<String> activePhaseName = field(
                    DSL.select(PHASE.DESCRIPTION)
                            .from(JOB_PART_PHASES)
                            .join(PHASE)
                            .on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                            .where(JOB_PART_PHASES.JOB_PART_ID.eq(JOB_PART.ID))
                            .and(JOB_PART_PHASES.STATUS.ne(JobStatus.COMPLETED.getCode()))
                            .orderBy(
                                    DSL.when(JOB_PART_PHASES.STATUS.in(
                                            JobStatus.STARTED.getCode(),
                                            JobStatus.READY.getCode()
                                    ), 0).otherwise(1),
                                    JOB_PART_PHASES.PHASE_NUMBER.asc()
                            )
                            .limit(1)
            );
            Field<Integer> activePhaseStatus = field(
                    DSL.select(JOB_PART_PHASES.STATUS)
                            .from(JOB_PART_PHASES)
                            .where(JOB_PART_PHASES.JOB_PART_ID.eq(JOB_PART.ID))
                            .and(JOB_PART_PHASES.STATUS.ne(JobStatus.COMPLETED.getCode()))
                            .orderBy(
                                    DSL.when(JOB_PART_PHASES.STATUS.in(
                                            JobStatus.STARTED.getCode(),
                                            JobStatus.READY.getCode()
                                    ), 0).otherwise(1),
                                    JOB_PART_PHASES.PHASE_NUMBER.asc()
                            )
                            .limit(1)
            );

            return outerDsl
                    .select(
                            min(JOB_PART_OPERATION.ID),
                            JOB.ID,
                            JOB.NUMBER,
                            JOB.DUE,
                            JOB_PART.ID,
                            JOB_PART.PART_NUMBER,
                            JOB.PARTS,
                            min(JOB_PART_OPERATION.SCHEDULED_FOR_DATE),
                            min(JOB_PART_OPERATION.PLANNED_START_AT),
                            max(JOB_PART_OPERATION.PLANNED_FINISH_AT),
                            min(JOB_PART_OPERATION.ACTUAL_START_AT),
                            max(JOB_PART_OPERATION.ACTUAL_FINISH_AT),
                            firstSetupMinutes,
                            max(JOB_PART_OPERATION.FIRST_OFF_AT),
                            JOB_PART.STATUS,
                            activePhaseName,
                            activePhaseStatus
                    )
                    .from(JOB_PART)
                    .join(JOB_PART_OPERATION)
                    .on(JOB_PART_OPERATION.JOB_PART_ID.eq(JOB_PART.ID))
                    .join(JOB)
                    .on(JOB_PART.JOB_ID.eq(JOB.ID))
                    .where(scheduledInRange.or(completedToday))
                    .and(
                            JOB_PART.STATUS.ne(JobStatus.COMPLETED.getCode())
                                    .or(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.eq(effectiveToDate))
                                    .or(completedToday)
                    )
                    .groupBy(
                            JOB.ID,
                            JOB.NUMBER,
                            JOB.DUE,
                            JOB_PART.ID,
                            JOB_PART.PART_NUMBER,
                            JOB.PARTS,
                            JOB_PART.STATUS
                    )
                    .orderBy(
                            DSL.when(JOB_PART.STATUS.eq(JobStatus.COMPLETED.getCode()), 1)
                                    .otherwise(0),
                            min(JOB_PART_OPERATION.SCHEDULED_FOR_DATE).asc(),
                            min(JOB_PART_OPERATION.MACHINE_QUEUE_POSITION).asc(),
                            JOB.NUMBER.desc(),
                            JOB_PART.PART_NUMBER.asc()
                    )
                    .fetch(record -> new JobActivityView(
                            record.get(min(JOB_PART_OPERATION.ID)),
                            record.get(JOB.ID),
                            record.get(JOB.NUMBER),
                            record.get(JOB.DUE),
                            record.get(JOB_PART.ID),
                            record.get(JOB_PART.PART_NUMBER),
                            record.get(JOB.PARTS),
                            record.get(min(JOB_PART_OPERATION.SCHEDULED_FOR_DATE)),
                            record.get(min(JOB_PART_OPERATION.PLANNED_START_AT)),
                            record.get(max(JOB_PART_OPERATION.PLANNED_FINISH_AT)),
                            record.get(min(JOB_PART_OPERATION.ACTUAL_START_AT)),
                            record.get(max(JOB_PART_OPERATION.ACTUAL_FINISH_AT)),
                            record.get(firstSetupMinutes),
                            record.get(max(JOB_PART_OPERATION.FIRST_OFF_AT)),
                            record.get(JOB_PART.STATUS),
                            record.get(activePhaseName),
                            record.get(activePhaseStatus)
                    ));
        });
    }

    private Result<List<ScheduledJobPartView>> getSchedule(Integer machineId, LocalDate
                    fromDate,
            LocalDate toDate, int lookbackDays) {
        return TryUtils.tryCatch(() -> {
            System.out.println("IN:" + System.currentTimeMillis());
            LocalDate effectiveFromDate = fromDate != null
                    ? fromDate
                    : toDate.minusDays(Math.max(0, lookbackDays));

            Condition condition = JOB_PART_OPERATION.SCHEDULED_FOR_DATE.between(
                    effectiveFromDate,
                    toDate);
            if (machineId != null) {
                condition = condition.and(JOB_PART_OPERATION.MACHINE_ID.eq(machineId));
            }
            if (fromDate == null) {
                condition = condition.and(
                        JOB_PART_OPERATION.STATUS.in(
                                        JobStatus.AWAITING.getCode(),
                                        JobStatus.SCHEDULED.getCode(),
                                        JobStatus.STARTED.getCode(),
                                        JobStatus.READY.getCode())
                                .or(
                                        JOB_PART_OPERATION.STATUS.eq(JobStatus.COMPLETED.getCode())
                                                .and(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.eq(
                                                        toDate))
                                ));
            }

            var x = outerDsl
                    .select(
                            JOB.ID,
                            JOB.DUE,
                            JOB.COMPLETED_AT,
                            JOB.NUMBER,
                            JOB_PART.PART_NUMBER,
                            JOB.PARTS,
                            PRODUCTS.NAME,
                            JOB.CUSTOMER_ID,
                            JOB_PART_OPERATION.QUANTITY,
                            PRODUCTS.PROFILE,
                            PRODUCTS.LENGTH,
                            PRODUCTS.WIDTH,
                            PRODUCTS.THICKNESS,
                            PRODUCTS.MATERIAL,
                            PRODUCTS.PITCH,
                            PRODUCTS.EDGE,
                            PRODUCTS.FINISH,
                            JOB_PART_OPERATION.ID,
                            JOB_PART_OPERATION.JOB_PART_ID,
                            JOB_PART_OPERATION.PLANNED_START_AT,
                            JOB_PART_OPERATION.PLANNED_FINISH_AT,
                            JOB_PART_OPERATION.PLANNED_MINUTES,
                            JOB_PART_OPERATION.SETUP_MINUTES,
                            JOB_PART_OPERATION.BREAK_MINUTES,
                            JOB_PART_OPERATION.PACK_MINUTES,
                            JOB_PART_OPERATION.ACTUAL_START_AT,
                            JOB_PART_OPERATION.ACTUAL_FINISH_AT,
                            JOB_PART_OPERATION.FIRST_OFF_AT,
                            JOB_PART_OPERATION.STEP_NUMBER,
                            JOB_PART_OPERATION.STATUS,
                            JOB_PART_OPERATION.START_JOB_PART_PARAM_ID,
                            JOB_PART_OPERATION.FIRST_OFF_JOB_PART_PARAM_ID,
                            JOB_PART_OPERATION.FIRST_OFF_JOB_QC,
                            JOB_PART_OPERATION.FINISH_JOB_PART_PARAM_ID,
                            JOB_PART_OPERATION.MACHINE_ID,
                            JOB_PART.PRODUCT_ID
                    )
                    .from(JOB_PART_OPERATION)
                    .join(JOB_PART)
                    .on(JOB_PART_OPERATION.JOB_PART_ID.eq(JOB_PART.ID))
                    .join(JOB)
                    .on(JOB_PART.JOB_ID.eq(JOB.ID))
                    .join(PRODUCTS)
                    .on(JOB_PART.PRODUCT_ID.eq(PRODUCTS.ID))
                    .where(condition)
                    .orderBy(
                            DSL.when(JOB_PART_OPERATION.STATUS.eq(JobStatus.COMPLETED.getCode()), 1)
                                    .otherwise(0),
                            JOB_PART_OPERATION.SCHEDULED_FOR_DATE.asc(),
                            JOB_PART_OPERATION.MACHINE_ID.asc(),
                            JOB_PART_OPERATION.MACHINE_QUEUE_POSITION.asc(),
                            JOB.DUE.asc()
                    )
                    .fetch(DatabaseServiceImpl::getScheduledJobPartView);
            System.out.println("OUT:" + System.currentTimeMillis());
            return x;
        });
    }

    private static ScheduledJobPartView getScheduledJobPartView(
            Record rec) {
        return new ScheduledJobPartView(
                rec.get(JOB_PART_OPERATION.ID),
                rec.get(JOB.DUE),
                rec.get(JOB.COMPLETED_AT),
                rec.get(JOB.NUMBER),
                rec.get(JOB_PART.PART_NUMBER),
                rec.get(JOB.PARTS),
                rec.get(PRODUCTS.NAME),
                rec.get(JOB.CUSTOMER_ID),
                rec.get(JOB_PART_OPERATION.QUANTITY),
                rec.get(PRODUCTS.PROFILE),
                rec.get(PRODUCTS.LENGTH),
                rec.get(PRODUCTS.WIDTH),
                rec.get(PRODUCTS.THICKNESS),
                rec.get(PRODUCTS.MATERIAL),
                rec.get(PRODUCTS.PITCH),
                rec.get(PRODUCTS.EDGE),
                rec.get(PRODUCTS.FINISH),
                rec.get(JOB_PART_OPERATION.PLANNED_START_AT),
                rec.get(JOB_PART_OPERATION.PLANNED_FINISH_AT),
                rec.get(JOB_PART_OPERATION.ACTUAL_START_AT),
                rec.get(JOB_PART_OPERATION.ACTUAL_FINISH_AT),
                rec.get(JOB_PART_OPERATION.PLANNED_MINUTES),
                rec.get(JOB_PART_OPERATION.SETUP_MINUTES),
                rec.get(JOB_PART_OPERATION.BREAK_MINUTES),
                rec.get(JOB_PART_OPERATION.PACK_MINUTES),
                rec.get(JOB_PART_OPERATION.STATUS),
                rec.get(JOB_PART_OPERATION.START_JOB_PART_PARAM_ID),
                rec.get(JOB_PART_OPERATION.FIRST_OFF_JOB_PART_PARAM_ID),
                rec.get(JOB_PART_OPERATION.FINISH_JOB_PART_PARAM_ID),
                rec.get(JOB.ID),
                rec.get(JOB_PART_OPERATION.JOB_PART_ID),
                rec.get(JOB_PART.PRODUCT_ID),
                rec.get(JOB_PART_OPERATION.MACHINE_ID),
                rec.get(JOB_PART_OPERATION.STEP_NUMBER),
                rec.get(JOB_PART_OPERATION.FIRST_OFF_AT),
                Boolean.TRUE.equals(rec.get(JOB_PART_OPERATION.FIRST_OFF_JOB_QC))
        );
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<JobWithOnePart> completePhasesAndStart(
            List<Integer> phasesToMarkDone,
            int jobPartId, Integer activePhaseId) {

        return Result.toOptionalResult(
                        TryUtils.tryCatch(() -> outerDsl.transactionResult(configuration -> {
                            OffsetDateTime now = OffsetDateTime.now();
                            DSLContext innerDsl = configuration.dsl();

                            PhaseSummary lastPhase = new PhaseSummary(null, null, null, 0);
                            if (!phasesToMarkDone.isEmpty()) {
                                for (Integer phase : phasesToMarkDone) {
                                    lastPhase = processPhaseChanges(innerDsl, jobPartId,
                                            true, true, phase, lastPhase.readyPhaseNumber, null, now);
                                }
                            } else {
                                lastPhase = processPhaseChanges(innerDsl, jobPartId,
                                        true, true, lastPhase.readyJobPhaseId,
                                        lastPhase.readyPhaseNumber,
                                        null,
                                        now);
                            }

                            if (lastPhase.jobPartId != null) {
                                return Optional.of(
                                        new JobWithOnePartSelection(lastPhase.jobId,
                                                lastPhase.jobPartId,
                                                lastPhase.readyJobPhaseId, activePhaseId));
                            } else {
                                return Optional.empty();
                            }
                        })))
                .flatMap(selected -> getJobWithOnePart(selected.jobId(), selected.jobPartId(),
                        selected.completedPhaseId(), activePhaseId));
    }

    private static boolean isMachinePhase(Integer lastJobPhaseUpdated, DSLContext dsl) {
        if (lastJobPhaseUpdated == null) {
            return false;
        }
        Integer phaseUsage = dsl.select(PHASE.USAGE).from(PHASE).join(JOB_PART_PHASES)
                .on(PHASE.ID.eq(JOB_PART_PHASES.PHASE_ID))
                .where(JOB_PART_PHASES.ID.eq(lastJobPhaseUpdated)).fetchOne(PHASE.USAGE);

        return (phaseUsage != null) && (phaseUsage & ProductServiceImpl.USAGE_PER_MACHINE) > 0;
    }

    @Override
    public OptionalResult<JobWithOnePart> getJobWithOnePart(int jobId, int jobPartId,
            Integer completedPhase, Integer activePhaseId) {
        return findJob(jobId, jobPartId).fold(j -> {
                    if (j.parts().size() != 1) {
                        return OptionalResult.failure(new InvalidJobException(jobId,
                                "Unexpected number of parts for one job part" + jobPartId));
                    }
                    var part = j.parts().getFirst();
                    return OptionalResult.combine(findProduct(part.productId()),
                            findCustomer(j.customer()), findCarrier(j.carrier()),
                            (product, customer, carrier) -> new JobWithOnePart(
                                    j.id(),
                                    j.number(),
                                    j.due(),
                                    j.callOff(),
                                    part,
                                    j.status(),
                                    j.paymentConfirmed(), part.partNumber(), j.parts().size(),
                                    product, customer, carrier, completedPhase, activePhaseId
                            )).toOptional();
                },
                OptionalResult::failure,
                OptionalResult::empty
        );
    }

    private static ScheduledJobPartParam getScheduledJobPartParam(Record record) {
        return new ScheduledJobPartParam(
                record.get(JOB.ID),
                record.get(JOB.NUMBER),
                record.get(JOB.PARTS),
                record.get(JOB_PART.ID),
                record.get(JOB_PART.PART_NUMBER),
                record.get(PRODUCTS.NAME),
                record.get(PRODUCTS.OLD_NAME),
                record.get(JOB_PART.QUANTITY),
                record.get(JOB_PART.STATUS),
                record.get(PHASE.DESCRIPTION),
                record.get(JOB_PART_PHASES.ID),
                record.get(JOB_PART_PHASES.PHASE_ID),
                record.get(JOB_PART_PHASES.PHASE_NUMBER),
                record.get(JOB_PART_PHASES.SPECIAL_INSTRUCTION),
                record.get(JOB_PART_PHASES.STATUS),
                record.get(JOB_PART_PARAMS.ID),
                record.get(JOB_PART_PARAMS.NAME),
                record.get(JOB_PART_PARAMS.CONFIG),
                record.get(JOB_PART_PARAMS.INPUT),
                record.get(JOB_PART_PARAMS.MACHINE_ID)
        );
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Boolean> createSchedule(List<CreateScheduledJobPart> jobPartIds,
            Function<PhaseParamEvaluatorInput, ConfigValuePair> paramConfigEvaluator,
            Function<CreateScheduledJobPart, String> palletNameProvider,
            Integer delayedByUserId,
            String delayReason) {
        if (jobPartIds == null || jobPartIds.isEmpty()) {
            return Result.of(false);
        }

        return TryUtils.tryCatch(() -> {
            List<LocalDate> scheduledDates = jobPartIds.stream()
                    .map(CreateScheduledJobPart::scheduledDate)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();

            for (LocalDate scheduledDate : scheduledDates) {
                boolean scheduleExists = outerDsl.fetchExists(
                        outerDsl.selectOne()
                                .from(JOB_PART_OPERATION)
                                .where(JOB_PART_OPERATION.SCHEDULED_FOR_DATE.eq(scheduledDate))
                );
                boolean includesExistingOperations = jobPartIds.stream()
                        .anyMatch(jobPart -> scheduledDate.equals(jobPart.scheduledDate())
                                && jobPart.operationId() != null);

                if (scheduleExists && !includesExistingOperations) {
                    throw new DuplicateScheduleException(scheduledDate);
                }
            }

            return outerDsl.transactionResult(configuration -> {
                DSLContext innerDsl = configuration.dsl();
                OffsetDateTime now = OffsetDateTime.now();
                int position = 100;
                Set<Integer> updatedJobs = new HashSet<>();
                Set<Integer> initialisedJobParts = new HashSet<>();
                Map<Integer, List<PhaseData>> jobPartPhases = new HashMap<>();
                Map<Integer, Product> products = new HashMap<>();
                List<Integer> existingOperationIds = jobPartIds.stream()
                        .map(CreateScheduledJobPart::operationId)
                        .filter(Objects::nonNull)
                        .toList();
                Map<Integer, JobPartOperationRecord> existingOperations =
                        existingOperationIds.isEmpty()
                                ? Map.of()
                                : innerDsl.selectFrom(JOB_PART_OPERATION)
                                        .where(JOB_PART_OPERATION.ID.in(existingOperationIds))
                                        .fetchMap(JOB_PART_OPERATION.ID);
                Set<String> newOperationSteps = new HashSet<>();
                Map<Integer, Set<Integer>> selectedMachinesByJobPart = jobPartIds.stream()
                        .filter(jobPart -> jobPart.operationId() == null)
                        .collect(Collectors.groupingBy(
                                CreateScheduledJobPart::jobPartId,
                                Collectors.mapping(CreateScheduledJobPart::machineId,
                                        Collectors.toSet())));

                if (!existingOperationIds.isEmpty()) {
                    innerDsl.update(JOB_PART_OPERATION)
                            .set(JOB_PART_OPERATION.MACHINE_QUEUE_POSITION, (Integer) null)
                            .where(JOB_PART_OPERATION.ID.in(existingOperationIds))
                            .execute();
                }

                for (CreateScheduledJobPart jobPart : jobPartIds) {
                    updatedJobs.add(jobPart.jobId());
                    position += 100;

                    validateScheduledProductMachine(jobPart, innerDsl, newOperationSteps);

                    if (jobPart.operationId() != null) {
                        updateScheduleItem(jobPart, innerDsl, position, delayedByUserId,
                                delayReason, existingOperations.get(jobPart.operationId()));
                        continue;
                    }

                    var product = products.computeIfAbsent(jobPart.productId(),
                            this::getKnownProduct);
                    List<PhaseData> phases = jobPartPhases.computeIfAbsent(jobPart.jobPartId(),
                            _ -> getJobPartPhaseData(innerDsl, jobPart.jobPartId()));
                    ScheduleParamCreationResult scheduleParamCreation =
                            createScheduleParamsAndSetScheduled(
                                    innerDsl,
                                    jobPart,
                                    product,
                                    phases,
                                    selectedMachinesByJobPart,
                                    paramConfigEvaluator,
                                    palletNameProvider,
                                    now
                            );
                    MachinePhaseSignoffParams signOffParams =
                            scheduleParamCreation.signOffParams();

                    if (signOffParams.isSignOffRequired()) {
                        createScheduleItem(jobPart, innerDsl, position, signOffParams,
                                scheduleParamCreation.newParams());
                    }

                    if (initialisedJobParts.add(jobPart.jobPartId())) {
                        processPhaseChanges(innerDsl, jobPart.jobPartId(), false, true,
                                null, 0, null, now);
                    }
                }

                for (Integer jobId : updatedJobs) {
                    updateJobStatus(jobId, innerDsl);
                }

                return true;
            });
        });
    }

    private record ScheduleParamCreationResult(
            Map<UUID, JobPartParam> newParams,
            MachinePhaseSignoffParams signOffParams) {

    }

    private static List<PhaseData> getJobPartPhaseData(DSLContext innerDsl, int jobPartId) {
        return innerDsl
                .select()
                .from(JOB_PART_PHASES)
                .join(PHASE)
                .on(JOB_PART_PHASES.PHASE_ID.eq(PHASE.ID))
                .where(JOB_PART_PHASES.JOB_PART_ID.eq(jobPartId))
                .fetch(r -> new PhaseData(r, new AtomicInteger(-1)));
    }

    private ScheduleParamCreationResult createScheduleParamsAndSetScheduled(
            DSLContext innerDsl,
            CreateScheduledJobPart jobPart,
            Product product,
            List<PhaseData> phases,
            Map<Integer, Set<Integer>> selectedMachinesByJobPart,
            Function<PhaseParamEvaluatorInput, ConfigValuePair> paramConfigEvaluator,
            Function<CreateScheduledJobPart, String> palletNameProvider,
            OffsetDateTime now) {
        MachinePhaseSignoffParams signOffParams = new MachinePhaseSignoffParams();
        Map<UUID, JobPartParam> newParams = new HashMap<>();

        for (var phase : phases) {
            int usage = phase.phase.get(PHASE.USAGE);
            if ((usage & ProductServiceImpl.USAGE_PER_RPI) > 0) {
                continue;
            }
            var machineIds = phase.phase().get(PHASE.MACHINE_IDS);

            List<CreateJobPartParam> phaseRunData = new ArrayList<>();
            if (phase.paramCount.get() == -1) {
                final List<String> packs;
                if ((usage & ProductServiceImpl.USAGE_PER_PRODUCT_PACK) > 0) {
                    packs = LongStream.rangeClosed(1, Math.max(1,
                                    Math.ceilDiv(jobPart.quantity(), product.packSize())))
                            .mapToObj(Long::toString).toList();
                } else if ((usage & ProductServiceImpl.USAGE_PER_PALLET) > 0) {
                    packs = Collections.singletonList(palletNameProvider.apply(jobPart));
                } else {
                    packs = Collections.singletonList(null);
                }

                final List<Integer> machines;
                if ((usage & ProductServiceImpl.USAGE_PER_MACHINE) > 0) {
                    Set<Integer> selectedMachines = selectedMachinesByJobPart
                            .getOrDefault(jobPart.jobPartId(), Set.of());
                    List<Integer> phaseMachineIds = Arrays.asList(machineIds);
                    machines = selectedMachines.stream()
                            .filter(id -> machineIds.length == 0
                                    || phaseMachineIds.contains(id))
                            .sorted()
                            .toList();
                } else {
                    machines = Collections.singletonList(null);
                }
                var allParams = innerDsl.select(PHASE_PARAM.fields())
                        .select(JOB_PART_PHASES.ID)
                        .from(PHASE_PARAM)
                        .join(JOB_PART_PHASES)
                        .on(JOB_PART_PHASES.PHASE_ID.eq(PHASE_PARAM.PHASE_ID))
                        .and(JOB_PART_PHASES.JOB_PART_ID.eq(jobPart.jobPartId()))
                        .and(JOB_PART_PHASES.PHASE_ID.eq(
                                phase.phase.get(JOB_PART_PHASES.PHASE_ID)))
                        .where(PHASE_PARAM.PHASE_ID.eq(
                                phase.phase.get(JOB_PART_PHASES.PHASE_ID)))
                        .orderBy(PHASE_PARAM.ORDER.asc())
                        .fetch();

                var currentParams = innerDsl.selectFrom(JOB_PART_PARAMS)
                        .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(
                                phase.phase().get(JOB_PART_PHASES.ID)))
                        .fetch().stream().map(JobPartParamsRecord::getOriginalParamId)
                        .collect(Collectors.toSet());

                var generatedParams = allParams.stream()
                        .filter(i -> !currentParams.contains(i.get(PHASE_PARAM.ID)))
                        .filter(i -> !Objects.equals(
                                i.get(PHASE_PARAM.INPUT),
                                ConfigurationServiceImpl.INPUT_PHASE_COMPLETE
                        ))
                        .flatMap(r -> machines.stream()
                                .flatMap(m -> packs.stream()
                                        .map(p -> getCreateJobPartParam(
                                                r,
                                                phase.phase().get(JOB_PART_PHASES.PHASE_NUMBER),
                                                paramConfigEvaluator.apply(
                                                        new PhaseParamEvaluatorInput(
                                                                product,
                                                                r.get(PHASE_PARAM.CONFIG),
                                                                r.get(PHASE_PARAM.INPUT),
                                                                jobPart.quantity(),
                                                                p
                                                        )),
                                                p,
                                                m
                                        ))
                                )
                        )
                        .toList();

                var completionParams = allParams.stream()
                        .filter(i -> !currentParams.contains(i.get(PHASE_PARAM.ID)))
                        .filter(i -> Objects.equals(
                                i.get(PHASE_PARAM.INPUT),
                                ConfigurationServiceImpl.INPUT_PHASE_COMPLETE
                        ))
                        .map(r -> getCreateJobPartParam(
                                r,
                                phase.phase().get(JOB_PART_PHASES.PHASE_NUMBER),
                                paramConfigEvaluator.apply(
                                        new PhaseParamEvaluatorInput(
                                                product,
                                                r.get(PHASE_PARAM.CONFIG),
                                                r.get(PHASE_PARAM.INPUT),
                                                jobPart.quantity(),
                                                null
                                        )),
                                null,
                                null
                        ))
                        .toList();

                List<CreateJobPartParam> params = Stream
                        .concat(generatedParams.stream(), completionParams.stream())
                        .toList();

                phase.paramCount.compareAndSet(-1, params.size());
                phaseRunData.addAll(params);
            }

            boolean machinePhase = (usage & ProductServiceImpl.USAGE_PER_MACHINE) != 0;
            boolean relevantForMachine = machinePhase
                    && (machineIds.length == 0
                    || Arrays.stream(machineIds).anyMatch(m -> m.equals(jobPart.machineId())));
            boolean firstOffPhase = relevantForMachine
                    && (usage & ProductServiceImpl.USAGE_FIRST_OFF) != 0;
            if (firstOffPhase) {
                signOffParams.addFirstOffPhase();
            }
            boolean scheduled = phase.paramCount.get() == 0 && relevantForMachine;

            if (scheduled) {
                for (int i = 0; i < product.machinery().size(); i++) {
                    ProductMachine machine = product.machinery().get(i);
                    if (jobPart.machineId() == machine.id()) {
                        var param = new CreateJobPartParam(GENERATED_PARAM_ID,
                                phase.phase.get(JOB_PART_PHASES.PHASE_NUMBER),
                                "AWAIT(" + machine.name() + ")", null,
                                phase.phase.get(JOB_PART_PHASES.ID), UUID.randomUUID(),
                                machine.id(), "Machine", null,
                                ConfigurationServiceImpl.INPUT_PHASE_RUN, 100 + i);
                        phaseRunData.add(param);
                        if (machineIds.length == 0) {
                            signOffParams.addMachineParam(param);
                        }
                        if (firstOffPhase) {
                            signOffParams.addFirstOffParam(param);
                        }
                    }
                }
            }
            newParams.putAll(
                    addParams(innerDsl, phase.phase.get(JOB_PART_PHASES.PHASE_ID), 0,
                            phase.phase.get(JOB_PART_PHASES.PHASE_NUMBER),
                            phaseRunData, now));
        }

        innerDsl.update(JOB_PART)
                .set(JOB_PART.STATUS, JobStatus.SCHEDULED.getCode())
                .where(JOB_PART.ID.eq(jobPart.jobPartId()))
                .execute();

        return new ScheduleParamCreationResult(newParams, signOffParams);
    }

    private static void validateScheduledProductMachine(CreateScheduledJobPart jobPart,
            DSLContext innerDsl, Set<String> newOperationSteps) {
        boolean machineAllowed = innerDsl.fetchExists(
                innerDsl.selectOne()
                        .from(PRODUCT_MACHINES)
                        .where(PRODUCT_MACHINES.PRODUCT_ID.eq(jobPart.productId()))
                        .and(PRODUCT_MACHINES.STEP_NUMBER.eq(jobPart.stepNumber()))
                        .and(PRODUCT_MACHINES.MACHINE_ID.eq(jobPart.machineId()))
        );

        if (!machineAllowed) {
            throw new DataException("Machine is not valid for this product step.");
        }

        if (jobPart.operationId() == null
                && !newOperationSteps.add(jobPart.jobPartId() + ":" + jobPart.stepNumber())) {
            throw new DataException("Only one machine can be scheduled for each product step.");
        }
    }

    private static void updateScheduleItem(CreateScheduledJobPart jobPart, DSLContext innerDsl,
            int position, Integer delayedByUserId, String delayReason,
            JobPartOperationRecord existing) {
        if (existing == null) {
            throw new DataException("Scheduled job part operation not found.");
        }

        if (existing.getActualStartAt() != null || existing.getActualFinishAt() != null) {
            throw new DataException(
                    "Scheduled job part cannot be rescheduled once it has started.");
        }

        boolean changed = !Objects.equals(existing.getScheduledForDate(), jobPart.scheduledDate())
                || !Objects.equals(existing.getPlannedStartAt(), jobPart.plannedStartAt())
                || !Objects.equals(existing.getBreakMinutes(), jobPart.breakMinutes())
                || !Objects.equals(existing.getPlannedFinishAt(), jobPart.plannedFinishAt());

        if (changed) {
            if (delayedByUserId == null) {
                throw new DataException("Reschedule user is required.");
            }

            if (delayReason == null || delayReason.isBlank()) {
                throw new DataException("Delay reason is required.");
            }

            Boolean existingFirstOffQc = innerDsl.select(JOB_PART_OPERATION.FIRST_OFF_JOB_QC)
                    .from(JOB_PART_OPERATION)
                    .where(JOB_PART_OPERATION.ID.eq(jobPart.operationId()))
                    .fetchOne(JOB_PART_OPERATION.FIRST_OFF_JOB_QC);
            innerDsl.insertInto(JOB_PART_OPERATION_DELAY)
                    .set(JOB_PART_OPERATION_DELAY.JOB_PART_OPERATION_ID, jobPart.operationId())
                    .set(JOB_PART_OPERATION_DELAY.OLD_JOB_PART_ID, existing.getJobPartId())
                    .set(JOB_PART_OPERATION_DELAY.OLD_MACHINE_ID, existing.getMachineId())
                    .set(JOB_PART_OPERATION_DELAY.OLD_STEP_NUMBER, existing.getStepNumber())
                    .set(JOB_PART_OPERATION_DELAY.OLD_QUANTITY, existing.getQuantity())
                    .set(JOB_PART_OPERATION_DELAY.OLD_PLANNED_START_AT,
                            existing.getPlannedStartAt())
                    .set(JOB_PART_OPERATION_DELAY.OLD_PLANNED_FINISH_AT,
                            existing.getPlannedFinishAt())
                    .set(JOB_PART_OPERATION_DELAY.OLD_SETUP_MINUTES,
                            existing.getSetupMinutes())
                    .set(JOB_PART_OPERATION_DELAY.OLD_BREAK_MINUTES,
                            existing.getBreakMinutes())
                    .set(JOB_PART_OPERATION_DELAY.OLD_PACK_MINUTES, existing.getPackMinutes())
                    .set(JOB_PART_OPERATION_DELAY.OLD_PLANNED_MINUTES,
                            existing.getPlannedMinutes())
                    .set(JOB_PART_OPERATION_DELAY.OLD_SCHEDULED_FOR_DATE,
                            existing.getScheduledForDate())
                    .set(JOB_PART_OPERATION_DELAY.OLD_MACHINE_QUEUE_POSITION,
                            existing.getMachineQueuePosition())
                    .set(JOB_PART_OPERATION_DELAY.OLD_STATUS, existing.getStatus())
                    .set(JOB_PART_OPERATION_DELAY.OLD_READY_AT, existing.getReadyAt())
                    .set(JOB_PART_OPERATION_DELAY.OLD_ACTUAL_START_AT,
                            existing.getActualStartAt())
                    .set(JOB_PART_OPERATION_DELAY.OLD_ACTUAL_FINISH_AT,
                            existing.getActualFinishAt())
                    .set(JOB_PART_OPERATION_DELAY.OLD_FIRST_OFF_AT, existing.getFirstOffAt())
                    .set(JOB_PART_OPERATION_DELAY.OLD_FIRST_OFF_JOB_QC, existingFirstOffQc)
                    .set(JOB_PART_OPERATION_DELAY.OLD_START_JOB_PART_PARAM_ID,
                            existing.getStartJobPartParamId())
                    .set(JOB_PART_OPERATION_DELAY.OLD_FIRST_OFF_JOB_PART_PARAM_ID,
                            existing.getFirstOffJobPartParamId())
                    .set(JOB_PART_OPERATION_DELAY.OLD_FINISH_JOB_PART_PARAM_ID,
                            existing.getFinishJobPartParamId())
                    .set(JOB_PART_OPERATION_DELAY.OLD_CREATED_AT, existing.getCreatedAt())
                    .set(JOB_PART_OPERATION_DELAY.NEW_PLANNED_START_AT, jobPart.plannedStartAt())
                    .set(JOB_PART_OPERATION_DELAY.NEW_BREAK_MINUTES, jobPart.breakMinutes())
                    .set(JOB_PART_OPERATION_DELAY.NEW_PLANNED_FINISH_AT,
                            jobPart.plannedFinishAt())
                    .set(JOB_PART_OPERATION_DELAY.REASON, delayReason.trim())
                    .set(JOB_PART_OPERATION_DELAY.DELAYED_BY_USER_ID, delayedByUserId)
                    .execute();
        }

        int updated = innerDsl.update(JOB_PART_OPERATION)
                .set(JOB_PART_OPERATION.MACHINE_ID, jobPart.machineId())
                .set(JOB_PART_OPERATION.STEP_NUMBER, jobPart.stepNumber())
                .set(JOB_PART_OPERATION.QUANTITY, jobPart.quantity())
                .set(JOB_PART_OPERATION.PLANNED_START_AT, jobPart.plannedStartAt())
                .set(JOB_PART_OPERATION.PLANNED_FINISH_AT, jobPart.plannedFinishAt())
                .set(JOB_PART_OPERATION.SETUP_MINUTES, jobPart.setupMinutes())
                .set(JOB_PART_OPERATION.PLANNED_MINUTES, jobPart.plannedMinutes())
                .set(JOB_PART_OPERATION.BREAK_MINUTES, jobPart.breakMinutes())
                .set(JOB_PART_OPERATION.PACK_MINUTES, jobPart.packMinutes())
                .set(JOB_PART_OPERATION.SCHEDULED_FOR_DATE, jobPart.scheduledDate())
                .set(JOB_PART_OPERATION.MACHINE_QUEUE_POSITION, position)
                .where(JOB_PART_OPERATION.ID.eq(jobPart.operationId()))
                .execute();

        if (updated == 0) {
            throw new DataException(
                    "Scheduled job part cannot be rescheduled once it has started.");
        }
    }

    private static void updateJobStatus(Integer jobId, DSLContext innerDsl) {
        Integer storedStatus = innerDsl.select(JOB.STATUS)
                .from(JOB)
                .where(JOB.ID.eq(jobId))
                .fetchOne(JOB.STATUS);

        if (storedStatus == null) {
            throw new DataException("Failed to find job status for job " + jobId);
        }

        List<Integer> partStatuses = innerDsl.select(JOB_PART.STATUS)
                .from(JOB_PART)
                .where(JOB_PART.JOB_ID.eq(jobId))
                .fetch(JOB_PART.STATUS);

        int newStatus = getEffectiveJobStatus(partStatuses, storedStatus);

        innerDsl.update(JOB)
                .set(JOB.STATUS, newStatus)
                .where(JOB.ID.eq(jobId))
                .execute();
    }

    private static void createScheduleItem(CreateScheduledJobPart jobPart, DSLContext innerDsl,
            int position,
            MachinePhaseSignoffParams signOffParams, Map<UUID, JobPartParam> newParams) {
        innerDsl.insertInto(JOB_PART_OPERATION)
                .set(JOB_PART_OPERATION.JOB_PART_ID, jobPart.jobPartId())
                .set(JOB_PART_OPERATION.MACHINE_ID, jobPart.machineId())
                .set(JOB_PART_OPERATION.STEP_NUMBER, jobPart.stepNumber())
                .set(JOB_PART_OPERATION.QUANTITY, jobPart.quantity())
                .set(JOB_PART_OPERATION.PLANNED_START_AT, jobPart.plannedStartAt())
                .set(JOB_PART_OPERATION.PLANNED_FINISH_AT,
                        jobPart.plannedFinishAt())
                .set(JOB_PART_OPERATION.SETUP_MINUTES, jobPart.setupMinutes())
                .set(JOB_PART_OPERATION.PLANNED_MINUTES, jobPart.plannedMinutes())
                .set(JOB_PART_OPERATION.BREAK_MINUTES, jobPart.breakMinutes())
                .set(JOB_PART_OPERATION.PACK_MINUTES, jobPart.packMinutes())
                .set(JOB_PART_OPERATION.SCHEDULED_FOR_DATE, jobPart.scheduledDate())
                .set(JOB_PART_OPERATION.MACHINE_QUEUE_POSITION, position)
                .set(JOB_PART_OPERATION.STATUS, JobStatus.AWAITING.getCode())
                .set(JOB_PART_OPERATION.START_JOB_PART_PARAM_ID,
                        signOffParams.getStartSignOffParam(newParams))
                .set(JOB_PART_OPERATION.FIRST_OFF_JOB_PART_PARAM_ID,
                        signOffParams.getFirstOffSignOffParam(newParams))
                .set(JOB_PART_OPERATION.FIRST_OFF_JOB_QC, signOffParams.isFirstOffQc())
                .set(JOB_PART_OPERATION.FINISH_JOB_PART_PARAM_ID,
                        signOffParams.getFinishSignOffParam(newParams))
                .execute();
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<Job> findJob(int jobId) {
        return findJob(jobId, null);
    }

    public OptionalResult<Job> findJob(int jobId, Integer jobPartId) {
        return Result.toOptionalResult(TryUtils.tryCatch(() ->
                outerDsl.transactionResult(connection -> {
                    DSLContext innerDsl = connection.dsl();

                    var jobRecord = innerDsl.selectFrom(JOB)
                            .where(JOB.ID.eq(jobId))
                            .fetchOne();

                    if (jobRecord == null) {
                        return Optional.empty();
                    }

                    List<JobPart> jobParts = new ArrayList<>();

                    var query = innerDsl.selectFrom(JOB_PART)
                            .where(JOB_PART.JOB_ID.eq(jobId));

                    if (jobPartId != null) {
                        query = query.and(JOB_PART.ID.eq(jobPartId));
                    }

                    var partRecords = query
                            .orderBy(JOB_PART.PART_NUMBER.asc())
                            .fetch();

                    for (var partRecord : partRecords) {
                        jobParts.add(getJobPart(innerDsl, partRecord));
                    }

                    int status = getEffectiveJobStatus(
                            jobParts.stream().map(JobPart::status).toList(),
                            jobRecord.getStatus()
                    );

                    return Optional.of(new Job(
                            jobRecord.getId(),
                            jobRecord.getNumber(),
                            jobRecord.getDue(),
                            jobRecord.getCustomerId(),
                            jobRecord.getCarrierId(),
                            jobRecord.getCallOff(),
                            jobParts,
                            status,
                            jobRecord.getPaymentConfirmed()
                    ));
                })));
    }

    private JobPart getJobPart(DSLContext innerDsl, JobPartRecord partRecord) {
        List<JobPartPhase> jobPartPhases = new ArrayList<>();
        List<JobPartParam> partParams = new ArrayList<>();

        var product = getKnownProduct(partRecord.getProductId());

        var phaseRecords = innerDsl
                .select(JOB_PART_PHASES.fields())
                .select(PHASE.DESCRIPTION, PHASE.USAGE)
                .from(JOB_PART_PHASES)
                .join(PHASE)
                .on(JOB_PART_PHASES.PHASE_ID.eq(PHASE.ID))
                .where(JOB_PART_PHASES.JOB_PART_ID.eq(partRecord.getId()))
                .orderBy(JOB_PART_PHASES.PHASE_NUMBER.asc())
                .fetch();

        for (var phaseRecord : phaseRecords) {
            Integer partPhaseId = phaseRecord.get(JOB_PART_PHASES.ID);
            Integer phaseNumber = phaseRecord.get(JOB_PART_PHASES.PHASE_NUMBER);

            jobPartPhases.add(new JobPartPhase(
                    partPhaseId,
                    partRecord.getId(),
                    phaseNumber,
                    phaseRecord.get(JOB_PART_PHASES.SPECIAL_INSTRUCTION),
                    phaseRecord.get(JOB_PART_PHASES.STATUS),
                    phaseRecord.get(PHASE.DESCRIPTION),
                    phaseRecord.get(PHASE.USAGE)
            ));

            var records = innerDsl
                    .select(JOB_PART_PARAMS.ID,
                            JOB_PART_PARAMS.ORIGINAL_PARAM_ID,
                            JOB_PART_PARAMS.INPUT,
                            JOB_PART_PHASES.PHASE_ID,
                            JOB_PART_PARAMS.NAME,
                            JOB_PART_PARAMS.VALUE,
                            JOB_PART_PARAMS.CONFIG,
                            JOB_PART_PARAMS.PACK,
                            JOB_PART_PARAMS.MACHINE_ID,
                            JOB_PART_PARAMS.VALUED_AT,
                            JOB_PART_PARAMS.STATUS,
                            JOB_PART_PARAMS.ORDER)
                    .from(JOB_PART_PARAMS)
                    .join(JOB_PART_PHASES)
                    .on(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(JOB_PART_PHASES.ID))
                    .where(JOB_PART_PARAMS.JOB_PART_PHASE_ID.eq(partPhaseId))
                    .orderBy(
                            JOB_PART_PHASES.PHASE_ID.asc(),

                            DSL.min(JOB_PART_PARAMS.CREATED_AT)
                                    .over(
                                            DSL.partitionBy(
                                                    JOB_PART_PHASES.PHASE_ID,
                                                    JOB_PART_PARAMS.MACHINE_ID,
                                                    JOB_PART_PARAMS.PACK
                                            )
                                    ).asc(),

                            JOB_PART_PARAMS.MACHINE_ID.asc().nullsFirst(),
                            JOB_PART_PARAMS.PACK.asc().nullsFirst(),
                            JOB_PART_PARAMS.ORDER.asc()
                    )
                    .fetch();

            for (var record : records) {
                partParams.add(new JobPartParam(
                        record.get(JOB_PART_PARAMS.ID),
                        record.get(JOB_PART_PARAMS.ORIGINAL_PARAM_ID),
                        phaseNumber,
                        record.get(JOB_PART_PARAMS.INPUT),
                        record.get(JOB_PART_PHASES.PHASE_ID),
                        partPhaseId,
                        record.get(JOB_PART_PARAMS.PACK),
                        record.get(JOB_PART_PARAMS.NAME),
                        record.get(JOB_PART_PARAMS.VALUE),
                        record.get(JOB_PART_PARAMS.VALUED_AT),
                        record.get(JOB_PART_PARAMS.CONFIG),
                        record.get(JOB_PART_PARAMS.STATUS),
                        record.get(JOB_PART_PARAMS.MACHINE_ID),
                        record.get(JOB_PART_PARAMS.ORDER)
                ));
            }
        }

        return new JobPart(
                partRecord.getId(),
                partRecord.getProductId(),
                product.name(),
                product.oldName(),
                partRecord.getQuantity(),
                partRecord.getFromCallOff(),
                partRecord.getMaterialAvailable(),
                jobPartPhases,
                partParams,
                partRecord.getStatus(),
                partRecord.getPartNumber(),
                getJobPartMachineIds(innerDsl, partRecord.getId(), product),
                product.packSize()
        );
    }

    private List<Integer> getJobPartMachineIds(DSLContext innerDsl, int jobPartId,
            Product product) {
        List<Integer> scheduledMachineIds = innerDsl
                .select(JOB_PART_OPERATION.MACHINE_ID)
                .from(JOB_PART_OPERATION)
                .where(JOB_PART_OPERATION.JOB_PART_ID.eq(jobPartId))
                .orderBy(JOB_PART_OPERATION.STEP_NUMBER.asc())
                .fetch(JOB_PART_OPERATION.MACHINE_ID)
                .stream()
                .distinct()
                .toList();

        if (!scheduledMachineIds.isEmpty()) {
            return scheduledMachineIds;
        }

        return product.machinery().stream().map(ProductMachine::id).toList();
    }

    private Product getKnownProduct(int productId) {
        return findProduct(productId)
                .fold(
                        p -> p,
                        ex -> {
                            throw new RuntimeException(ex);
                        },
                        () -> {
                            throw new DataException(
                                    "Failed to find product found with id "
                                            + productId
                            );
                        }
                );
    }

    @Nonnull
    private SelectOnConditionStep<Record> getSchedulableQuery() {
        return outerDsl.select(JOB_PART.fields())
                .select(JOB.ID, JOB.NUMBER, JOB.STATUS, JOB.PARTS, JOB.DUE)
                .select(PRODUCTS.NAME, PRODUCTS.OLD_NAME, PRODUCTS.LENGTH, PRODUCTS.WIDTH,
                        PRODUCTS.THICKNESS, PRODUCTS.EDGE, PRODUCTS.PITCH, PRODUCTS.PROFILE,
                        PRODUCTS.PACK_SIZE)
                .from(JOB_PART)
                .join(JOB).on(JOB_PART.JOB_ID.eq(JOB.ID))
                .join(PRODUCTS).on(JOB_PART.PRODUCT_ID.eq(PRODUCTS.ID));
    }

    private static Carrier getCarrier(CarrierRecord carrierRecord) {
        return new Carrier(carrierRecord.getId(),
                carrierRecord.getCode(),
                carrierRecord.getName(),
                carrierRecord.getEnabled());
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public OptionalResult<Config> findConfig(String config) {
        return Result.toOptionalResult(TryUtils.tryCatch(() ->
                outerDsl.selectFrom(CONFIGURATION).where(CONFIGURATION.ID.eq(config))
                        .fetchOptional(rec ->
                                new Config(rec.getId(),
                                        rec.getType(),
                                        rec.getValue()))));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<List<Config>> getConfigs() {
        return TryUtils.tryCatch(() ->
                outerDsl.selectFrom(CONFIGURATION)
                        .orderBy(CONFIGURATION.ID.asc())
                        .fetch(rec -> new Config(
                                rec.getId(),
                                rec.getType(),
                                rec.getValue()
                        )));
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Config> createConfig(Config config) {
        return TryUtils.tryCatch(() -> {
            outerDsl.insertInto(CONFIGURATION)
                    .set(CONFIGURATION.ID, config.name())
                    .set(CONFIGURATION.TYPE, config.type())
                    .set(CONFIGURATION.VALUE, config.value())
                    .execute();

            return config;
        });
    }

    @Retryable(retryFor = TransientDataAccessException.class, maxAttempts = 5,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    @Override
    public Result<Config> updateConfig(String currentName, Config config) {
        return TryUtils.tryCatch(() -> {
            outerDsl.update(CONFIGURATION)
                    .set(CONFIGURATION.ID, config.name())
                    .set(CONFIGURATION.TYPE, config.type())
                    .set(CONFIGURATION.VALUE, config.value())
                    .where(CONFIGURATION.ID.eq(currentName))
                    .execute();

            return config;
        });
    }

    private static long getNextJobNumber(DSLContext dsl) {

        String nextJob = dsl.select(CONFIGURATION.VALUE)
                .from(CONFIGURATION)
                .where(CONFIGURATION.ID.eq("NEXTJOB"))
                .fetchOne(CONFIGURATION.VALUE);

        long configuredNext = 1L;
        if (nextJob != null && !nextJob.isBlank()) {
            configuredNext = Long.parseLong(nextJob);
        }

        Long maxJobNumber = dsl
                .select(DSL.max(JOB.NUMBER))
                .from(JOB)
                .fetchOne(0, Long.class);

        long sequenceFloor = Math.max(
                maxJobNumber == null ? 1L : maxJobNumber + 1L,
                configuredNext
        );

        dsl.execute(
                """
                select setval(
                    'job_number_seq',
                    greatest(?, (select last_value from job_number_seq)),
                    false
                )
                """, sequenceFloor);

        return dsl.nextval(JOB_NUMBER_SEQ);
    }
}

