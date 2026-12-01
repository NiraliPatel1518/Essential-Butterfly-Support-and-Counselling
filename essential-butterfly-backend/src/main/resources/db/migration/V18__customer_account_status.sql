-- =====================================================================
-- V18  UC-18 Administrator manages customer accounts
--
--   1. client_users.disabled_at   when the administrator disabled the
--                                 account; NULL = the account is active.
--                                 A disabled customer cannot sign in or use
--                                 any client page.
--   2. client_users.reenabled_at  when the administrator enabled the account
--                                 again and has not yet sent the "your
--                                 account is enabled" e-mail. NULL once that
--                                 e-mail is sent (or the account is disabled
--                                 again). It drives the "Notify customer"
--                                 button.
--   3. audit trail                disabling, enabling, the enable e-mail and
--                                 deleting an account are written to the
--                                 existing append-only audit_log through
--                                 fn_audit(), like every other change. The
--                                 deleted account is recorded by id only: no
--                                 name or e-mail address is kept.
--
-- Additive only: two nullable columns, one CHECK, one replaced audit function
-- and one new audit trigger. Existing rows keep NULL in both columns, which
-- means "active, nothing to notify", so every current account behaves
-- exactly as before. Deleting an account needs no change: the existing
-- foreign keys already delete its e-mail addresses, phone verification and
-- reset tokens (CASCADE) and keep intake forms, contact messages,
-- testimonials, newsletter subscriptions and appointments with the client
-- link set to NULL (SET NULL).
-- =====================================================================

ALTER TABLE client_users
    ADD COLUMN disabled_at  timestamp(6),
    ADD COLUMN reenabled_at timestamp(6);

-- an account is never "disabled" and "waiting for the enable e-mail" at once
ALTER TABLE client_users
    ADD CONSTRAINT ck_client_users_disabled_or_reenabled
        CHECK (disabled_at IS NULL OR reenabled_at IS NULL);

-- ---------------------------------------------------------------------
-- audit: the V9 function plus the three new events
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_audit_client_users() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.password IS DISTINCT FROM OLD.password THEN
        PERFORM fn_audit('CLIENT_PASSWORD_CHANGED', 'client_users', NEW.id, '{}');
    END IF;
    IF NEW.phone_number IS DISTINCT FROM OLD.phone_number THEN
        PERFORM fn_audit('CLIENT_PHONE_CHANGED', 'client_users', NEW.id,
                         jsonb_build_object('old', OLD.phone_number, 'new', NEW.phone_number));
    END IF;
    IF NEW.disabled_at IS DISTINCT FROM OLD.disabled_at THEN
        PERFORM fn_audit(
            CASE WHEN NEW.disabled_at IS NULL
                 THEN 'CLIENT_ENABLED'
                 ELSE 'CLIENT_DISABLED' END,
            'client_users', NEW.id, '{}');
    END IF;
    IF OLD.reenabled_at IS NOT NULL
       AND NEW.reenabled_at IS NULL
       AND NEW.disabled_at IS NULL THEN
        PERFORM fn_audit('CLIENT_ENABLED_NOTIFIED', 'client_users', NEW.id, '{}');
    END IF;
    RETURN NULL;
END
$$;

CREATE FUNCTION fn_audit_client_users_delete() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM fn_audit('CLIENT_DELETED', 'client_users', OLD.id, '{}');
    RETURN NULL;
END
$$;

CREATE TRIGGER trg_audit_client_users_delete
    AFTER DELETE ON client_users
    FOR EACH ROW EXECUTE FUNCTION fn_audit_client_users_delete();
