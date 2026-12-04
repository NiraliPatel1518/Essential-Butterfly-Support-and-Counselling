package ca.sheridancollege.shtirthb.model;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

/*
 * Unit tests for NewsletterCampaign: draft, sent, and deleted.
 * A sent newsletter is published to the customers' dashboard, dated by sentAt.
 * Deleting a sent newsletter only hides it, so its delivery history is kept.
 */
class NewsletterCampaignTest {

    private static final LocalDateTime FIRST = LocalDateTime.of(2026, 12, 1, 10, 0);
    private static final LocalDateTime LATER = LocalDateTime.of(2026, 12, 3, 9, 30);

    private static NewsletterCampaign draft() {
        return new NewsletterCampaign("Winter news", "Hello everyone");
    }

    /*
     * Checks: A new newsletter is a draft with no sent date and no deleted date.
     * How:    We create one and read its state.
     */
    @Test void aNewNewsletterIsAnUnsentDraft() {
        NewsletterCampaign campaign = draft();

        assertEquals("DRAFT", campaign.getStatus());
        assertTrue(campaign.isDraft());
        assertNull(campaign.getSentAt());
        assertNull(campaign.getDeletedAt());
        assertFalse(campaign.isDeleted());
    }

    /*
     * Checks: When every email was sent, the status is SENT.
     * How:    recordOutcome(3 sent, 0 failed).
     */
    @Test void allEmailsSentMeansSent() {
        NewsletterCampaign campaign = draft();

        campaign.recordOutcome(3, 0, FIRST);

        assertEquals("SENT", campaign.getStatus());
        assertFalse(campaign.isDraft());
    }

    /*
     * Checks: When every email failed, the status is FAILED.
     * How:    recordOutcome(0 sent, 2 failed).
     */
    @Test void allEmailsFailedMeansFailed() {
        NewsletterCampaign campaign = draft();

        campaign.recordOutcome(0, 2, FIRST);

        assertEquals("FAILED", campaign.getStatus());
    }

    /*
     * Checks: When some emails failed and some were sent, the status is PARTIAL.
     * How:    recordOutcome(1 sent, 1 failed).
     */
    @Test void someEmailsFailedMeansPartial() {
        NewsletterCampaign campaign = draft();

        campaign.recordOutcome(1, 1, FIRST);

        assertEquals("PARTIAL", campaign.getStatus());
    }

    /*
     * Checks: A newsletter with no subscribers is still published.
     * How:    recordOutcome(0 sent, 0 failed) gives SENT and sets the sent date.
     */
    @Test void aNewsletterWithNoRecipientsIsStillPublished() {
        NewsletterCampaign campaign = draft();

        campaign.recordOutcome(0, 0, FIRST);

        assertEquals("SENT", campaign.getStatus());
        assertEquals(FIRST, campaign.getSentAt());
    }

    /*
     * Checks: The published date is the first send. A retry does not change it.
     * How:    First send fails everywhere on 1 December. The retry on 3 December works.
     *   The status becomes SENT and the date stays 1 December.
     */
    @Test void aRetryDoesNotChangeThePublishedDate() {
        NewsletterCampaign campaign = draft();

        campaign.recordOutcome(0, 2, FIRST);
        campaign.recordOutcome(2, 0, LATER);

        assertEquals(FIRST, campaign.getSentAt());
        assertEquals("SENT", campaign.getStatus());
    }

    /*
     * Checks: Only a draft can be edited.
     * How:    Editing a draft works. After sending, the edit is refused.
     */
    @Test void onlyADraftCanBeEdited() {
        NewsletterCampaign campaign = draft();

        campaign.update("New subject", "New text");
        assertEquals("New subject", campaign.getSubject());

        campaign.recordOutcome(1, 0, FIRST);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> campaign.update("Again", "Again"));
        assertEquals("Only draft newsletters can be edited.", thrown.getMessage());
    }

    /*
     * Checks: A draft cannot be hidden. It is deleted from the database instead.
     * How:    markDeleted on a draft throws.
     */
    @Test void aDraftCannotBeMarkedDeleted() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> draft().markDeleted(LATER));

        assertEquals("A draft is deleted, not hidden.", thrown.getMessage());
    }

    /*
     * Checks: Deleting a sent newsletter stamps the time and keeps the row.
     * How:    Sent on 1 December, deleted on 3 December.
     */
    @Test void deletingASentNewsletterStampsTheTime() {
        NewsletterCampaign campaign = draft();
        campaign.recordOutcome(1, 0, FIRST);

        campaign.markDeleted(LATER);

        assertTrue(campaign.isDeleted());
        assertEquals(LATER, campaign.getDeletedAt());
        assertEquals("SENT", campaign.getStatus());
    }

    /*
     * Checks: The deleted time is never before the sent time (a database rule).
     * How:    The clock says a time before the sent date. The sent date is used.
     */
    @Test void theDeletedTimeIsNeverBeforeTheSentTime() {
        NewsletterCampaign campaign = draft();
        campaign.recordOutcome(1, 0, LATER);

        campaign.markDeleted(FIRST);

        assertEquals(LATER, campaign.getDeletedAt());
    }

    /*
     * Checks: Deleting twice keeps the first deleted time.
     * How:    Two calls with different times. The first time stays.
     */
    @Test void deletingTwiceKeepsTheFirstTime() {
        NewsletterCampaign campaign = draft();
        campaign.recordOutcome(1, 0, FIRST);

        campaign.markDeleted(FIRST.plusDays(1));
        campaign.markDeleted(LATER);

        assertEquals(FIRST.plusDays(1), campaign.getDeletedAt());
    }
}
