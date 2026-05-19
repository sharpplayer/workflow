CREATE INDEX IF NOT EXISTS idx_job_part_completed_at
    ON job_part (completed_at);

CREATE INDEX IF NOT EXISTS idx_job_part_operation_job_part_id_scheduled_for_date
    ON job_part_operation (job_part_id, scheduled_for_date);

CREATE INDEX IF NOT EXISTS idx_job_part_operation_machine_date_status_queue
    ON job_part_operation (machine_id, scheduled_for_date, status, machine_queue_position);

CREATE INDEX IF NOT EXISTS idx_job_part_phases_job_part_phase_number
    ON job_part_phases (job_part_id, phase_number);

CREATE INDEX IF NOT EXISTS idx_job_part_params_phase_order_id
    ON job_part_params (job_part_phase_id, "order", id);
