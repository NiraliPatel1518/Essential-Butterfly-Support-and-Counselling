-- =====================================================================
-- V19  UC-19 Customer cancels an appointment booking
--
--   1. appointments.cancelled_by  who cancelled: 'CLIENT' (the customer, from
--                                 My Bookings) or 'ADMIN' (the administrator,
--                                 including cancellations caused by disabling
--                                 or deleting an account). Set only when the
--                                 status is CANCELLED, NULL otherwise.
--                                 It is needed for the "2 cancellations per
--                                 day" rule and for the "Cancellation Reason"
--                                 link in the admin portal.
--   2. existing rows              before this version only administrators
--                                 could cancel, so every existing CANCELLED
--                                 row gets 'ADMIN'. No other row is touched.
--   3. rules                      the database itself refuses a CANCELLED row
--                                 without cancelled_by (and the reverse), and
--                                 a customer cancellation without a reason.
--   4. audit                      the status-change audit entry now also says
--                                 who cancelled.
--
-- No cancelled_at column: CANCELLED is final, so updated_at of a cancelled
-- row already is the moment it was cancelled (no duplicated data).
-- Additive only: one nullable column, two CHECKs, one replaced audit function.
-- =====================================================================

ALTER TABLE appointments
    ADD COLUMN cancelled_by varchar(10);

UPDATE appointments
   SET cancelled_by = 'ADMIN'
 WHERE status = 'CANCELLED';

ALTER TABLE appointments
    ADD CONSTRAINT ck_appointments_cancelled_by
        CHECK (
            -- COALESCE: a NULL must fail the rule, not slip through as "unknown"
            (status = 'CANCELLED' AND COALESCE(cancelled_by, '') IN ('CLIENT', 'ADMIN'))
         OR (status <> 'CANCELLED' AND cancelled_by IS NULL)
        );

ALTER TABLE appointments
    ADD CONSTRAINT ck_appointments_client_cancel_reason
        CHECK (
            cancelled_by IS DISTINCT FROM 'CLIENT'
         OR (status_reason IS NOT NULL AND btrim(status_reason) <> '')
        );

-- ---------------------------------------------------------------------
-- audit: the V13 function, with "cancelled_by" in the status details
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_audit_appointments() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_audit('APPOINTMENT_REQUESTED', 'appointments', NEW.id,
                         jsonb_build_object('client_id', NEW.client_id,
                                            'starts_at', NEW.starts_at));
        RETURN NULL;
    END IF;

    IF NEW.status IS DISTINCT FROM OLD.status THEN
        PERFORM fn_audit('APPOINTMENT_' || NEW.status, 'appointments', NEW.id,
                         jsonb_strip_nulls(
                             jsonb_build_object('from', OLD.status,
                                                'to', NEW.status,
                                                'starts_at', NEW.starts_at,
                                                'cancelled_by', NEW.cancelled_by)));
    END IF;

    IF NEW.meeting_link IS DISTINCT FROM OLD.meeting_link THEN
        PERFORM fn_audit('APPOINTMENT_LINK_SAVED', 'appointments', NEW.id, '{}');
    END IF;

    IF NEW.meeting_link_sent_at IS DISTINCT FROM OLD.meeting_link_sent_at
       AND NEW.meeting_link_sent_at IS NOT NULL THEN
        PERFORM fn_audit('APPOINTMENT_INVITATION_SENT', 'appointments', NEW.id, '{}');
    END IF;

    IF NEW.google_event_id IS DISTINCT FROM OLD.google_event_id THEN
        PERFORM fn_audit(
            CASE WHEN NEW.google_event_id IS NULL
                 THEN 'APPOINTMENT_CALENDAR_REMOVED'
                 ELSE 'APPOINTMENT_CALENDAR_ADDED' END,
            'appointments', NEW.id, '{}');
    END IF;

    RETURN NULL;
END
$$;
