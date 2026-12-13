-- H2 2.x. Creación de las tablas de payment-store.
-- El CHECK de estado documenta los valores persistidos. La aplicación aplica
-- las transiciones y sus escrituras asociadas en una sola transacción.

CREATE TABLE IF NOT EXISTS payment_order (
    payment_id UUID NOT NULL,
    source_account VARCHAR NOT NULL,
    destination_account VARCHAR NOT NULL,
    destination_bank_code VARCHAR,
    amount DECIMAL(19, 2) NOT NULL,
    currency CHAR(3) NOT NULL,
    payment_status VARCHAR(24) NOT NULL DEFAULT 'APPROVED',
    state_version BIGINT NOT NULL DEFAULT 1,
    retry_at TIMESTAMP(9) WITH TIME ZONE,
    created_at TIMESTAMP(9) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP(9) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_payment_order PRIMARY KEY (payment_id),
    CONSTRAINT ck_payment_accounts CHECK (
        REGEXP_LIKE(source_account, '^[0-9]+$')
        AND REGEXP_LIKE(destination_account, '^[0-9]+$')
        AND (destination_bank_code IS NULL OR REGEXP_LIKE(destination_bank_code, '\S'))
    ),
    CONSTRAINT ck_payment_amount CHECK (amount > 0 AND currency = 'USD'),
    CONSTRAINT ck_payment_status CHECK (
        payment_status IN ('APPROVED', 'PROCESSING', 'DEFERRED', 'EXECUTED', 'FAILED', 'PENDING_RECONCILIATION')
    ),
    CONSTRAINT ck_payment_version CHECK (state_version >= 1),
    CONSTRAINT ck_payment_retry_at CHECK (
        (payment_status = 'DEFERRED' AND retry_at IS NOT NULL)
        OR (payment_status <> 'DEFERRED' AND retry_at IS NULL)
    ),
    CONSTRAINT ck_payment_dates CHECK (updated_at >= created_at)
);

-- Reserva. En una transacción, actualizar la orden a PROCESSING, limpiar retry_at
-- e incrementar state_version con la condición
-- payment_status = 'APPROVED' OR (payment_status = 'DEFERRED' AND retry_at <= :now).
-- Si la actualización para ese payment_id afecta una fila, insertar su intento
-- con el siguiente attempt_number y confirmar antes de devolver la reserva.
CREATE TABLE IF NOT EXISTS payment_attempt (
    attempt_id UUID NOT NULL,
    payment_id UUID NOT NULL,
    attempt_number INTEGER NOT NULL,
    correlation_id VARCHAR NOT NULL,
    reserved_at TIMESTAMP(9) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    possible_send_at TIMESTAMP(9) WITH TIME ZONE,
    completed_at TIMESTAMP(9) WITH TIME ZONE,
    resulting_status VARCHAR(24),
    outcome VARCHAR(24),
    reason_code VARCHAR(64),
    core_code CHAR(2),
    core_reference VARCHAR,
    retry_at TIMESTAMP(9) WITH TIME ZONE,
    CONSTRAINT pk_payment_attempt PRIMARY KEY (attempt_id),
    CONSTRAINT fk_attempt_payment FOREIGN KEY (payment_id) REFERENCES payment_order (payment_id),
    CONSTRAINT uq_payment_attempt_number UNIQUE (payment_id, attempt_number),
    CONSTRAINT ck_attempt_number CHECK (attempt_number >= 1),
    CONSTRAINT ck_attempt_correlation CHECK (REGEXP_LIKE(correlation_id, '\S')),
    CONSTRAINT ck_attempt_dates CHECK (
        (possible_send_at IS NULL OR possible_send_at >= reserved_at)
        AND (completed_at IS NULL OR (possible_send_at IS NOT NULL AND completed_at >= possible_send_at))
    ),
    CONSTRAINT ck_attempt_completion CHECK (
        (completed_at IS NULL AND outcome IS NULL AND resulting_status IS NULL
            AND reason_code IS NULL AND core_code IS NULL AND core_reference IS NULL AND retry_at IS NULL)
        OR (completed_at IS NOT NULL AND outcome IS NOT NULL AND resulting_status IS NOT NULL)
    ),
    CONSTRAINT ck_attempt_result CHECK (
        outcome IS NULL
        OR (
            outcome = 'EXECUTION_CONFIRMED' AND resulting_status = 'EXECUTED'
            AND core_code IS NOT NULL AND core_code = '00'
            AND (core_reference IS NULL OR CHAR_LENGTH(core_reference) > 0)
            AND reason_code IS NULL AND retry_at IS NULL
        )
        OR (
            outcome = 'NOT_SENT' AND resulting_status = 'DEFERRED'
            AND reason_code IS NOT NULL AND reason_code IN ('CORE_NIGHT_WINDOW', 'CORE_TPS_QUOTA_EXCEEDED')
            AND retry_at IS NOT NULL AND core_code IS NULL AND core_reference IS NULL
        )
        OR (
            outcome = 'NOT_SENT' AND resulting_status = 'FAILED'
            AND reason_code IS NOT NULL AND reason_code = 'INVALID_SOAP_OPERATION'
            AND retry_at IS NULL AND core_code IS NULL AND core_reference IS NULL
        )
        OR (
            outcome = 'UNKNOWN' AND resulting_status = 'PENDING_RECONCILIATION'
            AND reason_code IS NOT NULL AND REGEXP_LIKE(reason_code, '^[A-Z][A-Z0-9_]*$')
            AND reason_code NOT IN ('CORE_NIGHT_WINDOW', 'CORE_TPS_QUOTA_EXCEEDED', 'INVALID_SOAP_OPERATION')
            AND core_reference IS NULL AND retry_at IS NULL
            AND (
                (reason_code = 'CORE_GENERAL_ERROR' AND core_code IS NOT NULL AND core_code = '99')
                OR (reason_code <> 'CORE_GENERAL_ERROR' AND core_code IS NULL)
            )
        )
    )
);

-- Cierre. Guardar el resultado del intento activo, actualizar payment_order
-- e insertar este evento con la nueva versión en la misma transacción.
-- Ante una repetición del mismo resultado, devolver el intento existente.
CREATE TABLE IF NOT EXISTS outbox_event (
    event_id UUID NOT NULL,
    payment_id UUID NOT NULL,
    payment_version BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL DEFAULT 'PAYMENT_STATUS_CHANGED',
    payment_status VARCHAR(24) NOT NULL,
    reason_code VARCHAR(64),
    retry_at TIMESTAMP(9) WITH TIME ZONE,
    correlation_id VARCHAR NOT NULL,
    occurred_at TIMESTAMP(9) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_outbox_event PRIMARY KEY (event_id),
    CONSTRAINT fk_outbox_payment FOREIGN KEY (payment_id) REFERENCES payment_order (payment_id),
    CONSTRAINT uq_outbox_payment_version UNIQUE (payment_id, payment_version),
    CONSTRAINT ck_outbox_version CHECK (payment_version >= 1),
    CONSTRAINT ck_outbox_event_type CHECK (event_type = 'PAYMENT_STATUS_CHANGED'),
    CONSTRAINT ck_outbox_status CHECK (
        payment_status IN ('DEFERRED', 'EXECUTED', 'FAILED', 'PENDING_RECONCILIATION')
    ),
    CONSTRAINT ck_outbox_retry_at CHECK (
        (payment_status = 'DEFERRED' AND retry_at IS NOT NULL)
        OR (payment_status <> 'DEFERRED' AND retry_at IS NULL)
    ),
    CONSTRAINT ck_outbox_correlation CHECK (REGEXP_LIKE(correlation_id, '\S'))
);
