-- =====================================================================
-- V20  Newsletters on the customer dashboard: deleting a sent newsletter
--
-- A sent newsletter is now also published to every customer's dashboard
-- (newest first, dated by sent_at). The administrator can delete it there.
--
-- A sent newsletter's row can never be removed: its newsletter_deliveries
-- rows point at it (ON DELETE RESTRICT, V7) and that email history must be
-- kept. So deleting a sent newsletter only stamps deleted_at:
--
--   deleted_at IS NULL      shown to the administrator and on every
--                           customer dashboard
--   deleted_at IS NOT NULL  hidden everywhere; delivery history is kept,
--                           and copies already emailed are not affected
--
-- A draft has no deliveries, so deleting a draft removes the row itself.
-- That is why deleted_at may only be set on a newsletter that was sent.
--
-- One nullable column, no new table, V1-V19 untouched (Flyway checksums).
-- =====================================================================

ALTER TABLE newsletter_campaigns
    ADD COLUMN deleted_at timestamp(6);

ALTER TABLE newsletter_campaigns
    ADD CONSTRAINT ck_newsletter_campaigns_deleted_only_when_sent
        CHECK (deleted_at IS NULL OR status <> 'DRAFT'),
    ADD CONSTRAINT ck_newsletter_campaigns_deleted_after_sent
        CHECK (deleted_at IS NULL OR deleted_at >= sent_at);

-- customer dashboard: published newsletters, newest first
CREATE INDEX ix_newsletter_campaigns_published
    ON newsletter_campaigns (sent_at DESC, id DESC)
    WHERE status <> 'DRAFT' AND deleted_at IS NULL;

-- ---------------------------------------------------------------------
-- Audit trail: the existing status-change entry stays exactly as it was;
-- deleting a sent newsletter and deleting a draft are now logged too.
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_audit_campaign() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM fn_audit('NEWSLETTER_DRAFT_DELETED', 'newsletter_campaigns', OLD.id,
                         jsonb_build_object('subject', OLD.subject));
        RETURN NULL;
    END IF;

    IF NEW.status IS DISTINCT FROM OLD.status THEN
        PERFORM fn_audit('NEWSLETTER_STATUS_CHANGED', 'newsletter_campaigns', NEW.id,
                         jsonb_build_object('from', OLD.status, 'to', NEW.status));
    END IF;

    IF NEW.deleted_at IS NOT NULL AND OLD.deleted_at IS NULL THEN
        PERFORM fn_audit('NEWSLETTER_DELETED', 'newsletter_campaigns', NEW.id,
                         jsonb_build_object('subject', NEW.subject));
    END IF;

    RETURN NULL;
END
$$;

DROP TRIGGER trg_audit_campaign ON newsletter_campaigns;

CREATE TRIGGER trg_audit_campaign
    AFTER UPDATE OR DELETE ON newsletter_campaigns
    FOR EACH ROW EXECUTE FUNCTION fn_audit_campaign();
