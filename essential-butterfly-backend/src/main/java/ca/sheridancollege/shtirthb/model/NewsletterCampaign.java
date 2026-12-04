
package ca.sheridancollege.shtirthb.model;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "newsletter_campaigns")
public class NewsletterCampaign {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String subject;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(nullable = false, length = 30)
    private String status = "DRAFT";

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime sentAt;

    // Set when the administrator deletes a sent newsletter (V20). The row
    // stays because its delivery history points at it; drafts are removed.
    private LocalDateTime deletedAt;

    protected NewsletterCampaign() {}

    public NewsletterCampaign(String subject, String content) {
        this.subject = subject;
        this.content = content;
        this.status = "DRAFT";
        this.createdAt = LocalDateTime.now();
    }

    public void update(String subject, String content) {
        if (!"DRAFT".equals(status)) {
            throw new IllegalStateException("Only draft newsletters can be edited.");
        }
        this.subject = subject;
        this.content = content;
    }

    /*
     * Records the outcome of a send or a retry.
     *
     * The counts are NOT stored on the campaign. Callers pass the totals
     * they have just derived from the delivery rows; only the status is
     * kept here.
     *
     * sentAt is the moment the newsletter was first sent. It is also its
     * published date on the customer dashboard, so a retry of failed
     * emails does not change it.
     */
    public void recordOutcome(long successful, long failed) {
        recordOutcome(successful, failed, LocalDateTime.now());
    }

    public void recordOutcome(long successful, long failed, LocalDateTime now) {
        if (this.sentAt == null) {
            this.sentAt = now;
        }

        if (failed == 0) {
            this.status = "SENT";
        } else if (successful == 0) {
            this.status = "FAILED";
        } else {
            this.status = "PARTIAL";
        }
    }

    // A sent newsletter is hidden from the administrator and from every
    // customer dashboard. Copies already emailed are not affected.
    public void markDeleted(LocalDateTime now) {
        if (isDraft()) {
            throw new IllegalStateException("A draft is deleted, not hidden.");
        }
        if (deletedAt == null) {
            // never before the published date (database rule, V20)
            this.deletedAt = now.isBefore(sentAt) ? sentAt : now;
        }
    }

    public boolean isDraft() { return "DRAFT".equals(status); }
    public boolean isDeleted() { return deletedAt != null; }

    public Long getId() { return id; }
    public String getSubject() { return subject; }
    public String getContent() { return content; }
    public String getStatus() { return status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getSentAt() { return sentAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
}
