CREATE TABLE job
(
    id                SERIAL PRIMARY KEY,
    number            BIGINT      NOT NULL UNIQUE,
    parts             INTEGER     NOT NULL,
    due               TIMESTAMPTZ NOT NULL,
    customer_id       INTEGER,
    carrier_id        INTEGER,
    call_off          BOOLEAN     NOT NULL DEFAULT FALSE,
    payment_confirmed TIMESTAMPTZ,
    status            INTEGER     NOT NULL,
    started_at        TIMESTAMPTZ,
    completed_at      TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_job_status ON job (status);

CREATE INDEX idx_job_number ON job (number);

CREATE TABLE job_part
(
    id                 SERIAL PRIMARY KEY,
    job_id             INTEGER     NOT NULL,
    part_number        INTEGER     NOT NULL,
    product_id         INTEGER     NOT NULL,
    quantity           INTEGER     NOT NULL,
    from_call_off      BOOLEAN     NOT NULL DEFAULT FALSE,
    material_available BOOLEAN     NOT NULL DEFAULT TRUE,
    status             INTEGER     NOT NULL,
    started_at         TIMESTAMPTZ,
    completed_at       TIMESTAMPTZ,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_job_part_job_id_part_number
        UNIQUE (job_id, part_number)
);

CREATE INDEX idx_job_part_status ON job_part (status);

CREATE INDEX IF NOT EXISTS idx_job_part_completed_at
    ON job_part (completed_at);

CREATE TABLE job_part_phases
(
    id                  SERIAL PRIMARY KEY,
    job_part_id         INTEGER     NOT NULL,
    phase_id            INTEGER     NOT NULL,
    phase_number        INTEGER     NOT NULL,
    special_instruction TEXT,
    status              INTEGER     NOT NULL,
    ready_at            TIMESTAMPTZ,
    started_at          TIMESTAMPTZ,
    completed_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_job_part_phases_params_triplet
        UNIQUE (job_part_id, phase_id, phase_number)
);

CREATE INDEX idx_job_part_phases_status ON job_part_phases (status);

CREATE INDEX IF NOT EXISTS idx_job_part_phases_job_part_phase_number
    ON job_part_phases (job_part_id, phase_number);

CREATE TABLE job_part_params
(
    id                SERIAL PRIMARY KEY,
    job_part_phase_id INTEGER     NOT NULL,
    original_param_id INTEGER     NOT NULL,
    name              TEXT        NOT NULL,
    config            TEXT        NOT NULL,
    input             INTEGER     NOT NULL,
    value             TEXT,
    status            INTEGER     NOT NULL,
    machine_id        INTEGER,
    pack              TEXT,
    "order"           INTEGER     NOT NULL,
    valued_at         TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_job_part_params_phase_order_id
    ON job_part_params (job_part_phase_id, "order", id);


CREATE SEQUENCE job_number_seq
    AS BIGINT
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE CACHE 1;

CREATE TABLE job_part_operation
(
    id                          SERIAL PRIMARY KEY,
    job_part_id                 INTEGER     NOT NULL,
    machine_id                  INTEGER     NOT NULL,
    step_number                 INTEGER     NOT NULL,

    quantity                    INTEGER     NOT NULL,
    planned_start_at            TIMESTAMPTZ,
    planned_finish_at           TIMESTAMPTZ,
    setup_minutes               INTEGER     NOT NULL,
    break_minutes               INTEGER     NOT NULL,
    pack_minutes                INTEGER     NOT NULL,
    planned_minutes             INTEGER     NOT NULL,

    scheduled_for_date          DATE        NOT NULL,
    machine_queue_position      INTEGER,

    status                      INTEGER,

    ready_at                    TIMESTAMPTZ,
    actual_start_at             TIMESTAMPTZ,
    actual_finish_at            TIMESTAMPTZ,
    first_off_at                TIMESTAMPTZ,
    start_job_part_param_id     INTEGER,
    first_off_job_part_param_id INTEGER,
    finish_job_part_param_id    INTEGER,
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    UNIQUE (job_part_id, step_number),
    UNIQUE (scheduled_for_date, machine_id, machine_queue_position)
);

CREATE INDEX IF NOT EXISTS idx_job_part_operation_job_part_id_scheduled_for_date
    ON job_part_operation (job_part_id, scheduled_for_date);

CREATE INDEX IF NOT EXISTS idx_job_part_operation_machine_date_status_queue
    ON job_part_operation (machine_id, scheduled_for_date, status, machine_queue_position);


CREATE TABLE job_part_operation_delay
(
    id                                  SERIAL PRIMARY KEY,
    job_part_operation_id               INTEGER     NOT NULL,
    old_job_part_id                     INTEGER     NOT NULL,
    old_machine_id                      INTEGER     NOT NULL,
    old_step_number                     INTEGER     NOT NULL,
    old_quantity                        INTEGER     NOT NULL,
    old_planned_start_at                TIMESTAMPTZ,
    old_planned_finish_at               TIMESTAMPTZ,
    old_setup_minutes                   INTEGER     NOT NULL,
    old_break_minutes                   INTEGER     NOT NULL,
    old_pack_minutes                    INTEGER     NOT NULL,
    old_planned_minutes                 INTEGER     NOT NULL,
    old_scheduled_for_date              DATE        NOT NULL,
    old_machine_queue_position          INTEGER,
    old_status                          INTEGER,
    old_ready_at                        TIMESTAMPTZ,
    old_actual_start_at                 TIMESTAMPTZ,
    old_actual_finish_at                TIMESTAMPTZ,
    old_first_off_at                    TIMESTAMPTZ,
    old_start_job_part_param_id         INTEGER,
    old_first_off_job_part_param_id     INTEGER,
    old_finish_job_part_param_id        INTEGER,
    old_created_at                      TIMESTAMPTZ NOT NULL,
    new_planned_start_at                TIMESTAMPTZ,
    new_break_minutes                   INTEGER     NOT NULL,
    new_planned_finish_at               TIMESTAMPTZ,
    reason                              TEXT        NOT NULL,
    delayed_by_user_id                  INTEGER     NOT NULL,
    delayed_at                          TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_job_part_operation_delay_delayed_at_old_step_number_old_machine_queue_position
    ON job_part_operation_delay (delayed_at, old_step_number, old_machine_queue_position);

