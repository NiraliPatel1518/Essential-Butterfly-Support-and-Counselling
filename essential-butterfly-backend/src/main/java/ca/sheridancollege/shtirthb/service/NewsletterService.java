
package ca.sheridancollege.shtirthb.service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import ca.sheridancollege.shtirthb.dto.MemoryWallImage;
import ca.sheridancollege.shtirthb.dto.MemoryWallPhotoAdminResponse;
import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.model.FeatureVisibility;
import ca.sheridancollege.shtirthb.model.MemoryWallPhoto;
import ca.sheridancollege.shtirthb.model.NewsletterCampaign;
import ca.sheridancollege.shtirthb.model.NewsletterDelivery;
import ca.sheridancollege.shtirthb.model.NewsletterSubscriber;
import ca.sheridancollege.shtirthb.repository.FeatureVisibilityRepository;
import ca.sheridancollege.shtirthb.repository.MemoryWallPhotoRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterCampaignRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterDeliveryRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterSubscriberRepository;

@Service
public class NewsletterService {

    private final NewsletterSubscriberRepository subscribers;
    private final NewsletterCampaignRepository campaigns;
    private final NewsletterDeliveryRepository deliveries;
    private final FeatureVisibilityRepository features;
    private final NewsletterMailService mailService;
    private final MemoryWallService memoryWall;
    private final MemoryWallPhotoRepository memoryWallPhotos;
    private final AuditTrailService auditTrail;
    // the clinic's time zone, so the published date is the date in Ontario
    private final AppointmentClock clock;

    // Pictures travel inside every email, so their total is kept well under
    // what Gmail accepts for one message (25 MB including encoding).
    static final long MAX_PHOTO_BYTES = 15L * 1024 * 1024;

    public NewsletterService(
            NewsletterSubscriberRepository subscribers,
            NewsletterCampaignRepository campaigns,
            NewsletterDeliveryRepository deliveries,
            FeatureVisibilityRepository features,
            NewsletterMailService mailService,
            MemoryWallService memoryWall,
            MemoryWallPhotoRepository memoryWallPhotos,
            AuditTrailService auditTrail,
            AppointmentClock clock) {

        this.subscribers = subscribers;
        this.campaigns = campaigns;
        this.deliveries = deliveries;
        this.features = features;
        this.mailService = mailService;
        this.memoryWall = memoryWall;
        this.memoryWallPhotos = memoryWallPhotos;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    // PUBLIC: subscribe to newsletter
    @Transactional
    public Map<String, Object> subscribe(
            String email,
            Boolean consent) {

        if (!newsletterEnabled()) {
            throw new AppExceptions.ResourceNotFoundException(
                    "Newsletter subscriptions"
            );
        }

        if (email == null || !email.trim().matches(
                "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+$")
                || email.length() > 254) {

            throw new AppExceptions.ValidationException(
                    "Enter a valid email address."
            );
        }

        if (!Boolean.TRUE.equals(consent)) {
            throw new AppExceptions.ValidationException(
                    "Consent is required to subscribe."
            );
        }

        String normalized = email.trim().toLowerCase();

        NewsletterSubscriber existing = subscribers
                .findByEmailIgnoreCase(normalized)
                .orElse(null);

        if (existing != null) {

            if (!existing.isActive()) {
                existing.resubscribe();
                subscribers.save(existing);
            }

            return Map.of(
                    "success", true,
                    "message",
                    "If this address is eligible, it is subscribed to the newsletter."
            );
        }

        subscribers.save(new NewsletterSubscriber(normalized));

        return Map.of(
                "success", true,
                "message",
                "You have successfully subscribed to the newsletter."
        );
    }

    // PUBLIC: unsubscribe using token
    @Transactional
    public Map<String, Object> unsubscribe(String token) {

        if (token == null || token.isBlank()) {
            throw new AppExceptions.ValidationException(
                    "Unsubscribe token is required."
            );
        }

        NewsletterSubscriber subscriber = subscribers
                .findByUnsubscribeToken(token)
                .orElseThrow(() ->
                        new AppExceptions.ResourceNotFoundException(
                                "Unsubscribe link"
                        )
                );

        subscriber.unsubscribe();

        return Map.of(
                "success", true,
                "message",
                "You have been unsubscribed and will not receive future newsletters."
        );
    }

    // ADMIN: overview and active subscribers
    @Transactional(readOnly = true)
    public Map<String, Object> getAdminOverview() {

        List<NewsletterSubscriber> active =
                subscribers.findAllByActiveTrueOrderByCreatedAtDesc();

        return Map.of(
                "activeSubscribers", active.size(),

                "subscribers", active.stream()
                        .map(s -> Map.of(
                                "id", s.getId(),
                                "email", s.getEmail(),
                                "createdAt", s.getCreatedAt()
                        ))
                        .toList(),

                "campaigns", overviewCampaigns()
        );
    }

    // ADMIN: create a newsletter draft
    @Transactional
    public Map<String, Object> createCampaign(
            String subject,
            String content) {

        validateCampaign(subject, content);
        validatePhotos(content);

        NewsletterCampaign campaign = campaigns.save(
                new NewsletterCampaign(
                        subject.trim(),
                        content.trim()
                )
        );

        return campaignMap(campaign);
    }

    // ADMIN: update an existing draft
    @Transactional
    public Map<String, Object> updateCampaign(
            Long id,
            String subject,
            String content) {

        validateCampaign(subject, content);

        NewsletterCampaign campaign = getCampaign(id);

        if (!campaign.isDraft()) {
            throw new AppExceptions.ConflictException(
                    "Only draft newsletters can be edited.");
        }

        validatePhotos(content);

        try {
            campaign.update(subject.trim(), content.trim());

        } catch (IllegalStateException ex) {

            throw new AppExceptions.ConflictException(
                    ex.getMessage()
            );
        }

        return campaignMap(campaigns.save(campaign));
    }

    // ADMIN: preview a newsletter before sending
    @Transactional(readOnly = true)
    public Map<String, Object> preview(Long id) {

        NewsletterCampaign campaign = getCampaign(id);

        return Map.of(
                "campaign", campaignMap(campaign),
                "activeRecipientCount", subscribers.countByActiveTrue()
        );
    }

    // ADMIN: send newsletter to active subscribers
    @Transactional
    public Map<String, Object> send(Long id) {

        NewsletterCampaign campaign = getCampaign(id);

        if (!"DRAFT".equals(campaign.getStatus())) {
            throw new AppExceptions.ConflictException(
                    "This newsletter has already been processed."
            );
        }

        validatePhotos(campaign.getContent());

        /*
         * Sending also publishes the newsletter on every customer's
         * dashboard (sentAt is its published date). With no active
         * subscribers it is still published; nobody gets an email.
         */
        List<NewsletterSubscriber> active =
                subscribers.findAllByActiveTrueOrderByCreatedAtDesc();

        Map<Long, MemoryWallImage> photos = active.isEmpty()
                ? Map.of()
                : loadPhotos(campaign.getContent());

        int success = 0;
        int failed = 0;

        for (NewsletterSubscriber subscriber : active) {

            NewsletterDelivery delivery =
                    deliveries.save(
                            new NewsletterDelivery(campaign, subscriber)
                    );

            try {
                mailService.send(campaign, subscriber, photos);
                delivery.markSent();
                success++;

            } catch (Exception ex) {
                delivery.markFailed(ex.getMessage());
                failed++;
            }

            deliveries.save(delivery);
        }

        campaign.recordOutcome(success, failed, clock.now());
        campaigns.save(campaign);

        return campaignMap(campaign);
    }

    // ADMIN: retry only failed deliveries
    @Transactional
    public Map<String, Object> retryFailed(Long id) {

        NewsletterCampaign campaign = getCampaign(id);

        List<NewsletterDelivery> failedDeliveries =
                deliveries.findAllByCampaignIdAndStatus(id, "FAILED");

        if (failedDeliveries.isEmpty()) {
            throw new AppExceptions.ConflictException(
                    "There are no failed recipients to retry."
            );
        }

        Map<Long, MemoryWallImage> photos = loadPhotos(campaign.getContent());

        int success = 0;
        int failed = 0;

        for (NewsletterDelivery delivery : failedDeliveries) {

            if (!delivery.getSubscriber().isActive()) {
                delivery.markFailed("Subscriber has unsubscribed.");
                failed++;
                continue;
            }

            try {
                mailService.send(
                        campaign,
                        delivery.getSubscriber(),
                        photos
                );

                delivery.markSent();
                success++;

            } catch (Exception ex) {
                delivery.markFailed(ex.getMessage());
                failed++;
            }

            deliveries.save(delivery);
        }

        // The campaign status follows the delivery rows, so derive the
        // totals from them instead of keeping running counters.
        deliveries.flush();

        Map<String, Long> totals = statusCounts(id);

        campaign.recordOutcome(
                totals.getOrDefault("SENT", 0L),
                totals.getOrDefault("FAILED", 0L),
                clock.now()
        );
        campaigns.save(campaign);

        return campaignMap(campaign);
    }

    // ADMIN: get campaign and individual delivery results
    @Transactional(readOnly = true)
    public Map<String, Object> getCampaignDetails(Long id) {

        NewsletterCampaign campaign = getCampaign(id);

        List<Map<String, Object>> recipientResults =
                deliveries.findAllByCampaignId(id)
                        .stream()
                        .map(d -> {

                            Map<String, Object> item =
                                    new LinkedHashMap<>();

                            item.put(
                                    "email",
                                    d.getSubscriber().getEmail()
                            );

                            item.put("status", d.getStatus());
                            item.put("errorMessage", d.getErrorMessage());
                            item.put("sentAt", d.getSentAt());

                            return item;
                        })
                        .toList();

        return Map.of(
                "campaign", campaignMap(campaign),
                "deliveries", recipientResults
        );
    }

    // ADMIN: delete. A draft is removed; a sent newsletter disappears from
    // the admin list and every customer dashboard, while its delivery
    // history is kept and copies already emailed are untouched. Its photos
    // stay on the Memory Wall, where they can now be deleted.
    @Transactional
    public void deleteCampaign(Long id, String adminEmail) {

        NewsletterCampaign campaign = getCampaign(id);

        auditTrail.actAs(adminEmail);

        if (campaign.isDraft()) {
            campaigns.delete(campaign);
        } else {
            campaign.markDeleted(clock.now());
            campaigns.save(campaign);
        }

        campaigns.flush();
    }

    /*
     * ADMIN: a photo for a newsletter. It is an ordinary Memory Wall upload,
     * so it appears on Manage Memory Wall as pending and is public on the
     * wall only once the administrator selects it and saves. The newsletter
     * shows it either way.
     */
    @Transactional
    public Map<String, Object> uploadPhoto(MultipartFile file, String adminEmail) {

        MemoryWallPhotoAdminResponse photo =
                memoryWall.upload(file, null, adminEmail);

        return Map.of(
                "id", photo.id(),
                "marker", NewsletterContent.marker(photo.id())
        );
    }

    // CUSTOMER: every published newsletter, newest first.
    @Transactional(readOnly = true)
    public List<Map<String, Object>> publishedNewsletters() {

        return campaigns.findAllPublished()
                .stream()
                .map(campaign -> {

                    Map<String, Object> item = new LinkedHashMap<>();

                    item.put("id", campaign.getId());
                    item.put("subject", campaign.getSubject());
                    item.put("content", campaign.getContent());
                    item.put("publishedAt", campaign.getSentAt());

                    return item;
                })
                .toList();
    }

    // CUSTOMER: a picture placed in a published newsletter (anything else 404).
    @Transactional(readOnly = true)
    public MemoryWallImage publishedNewsletterPhoto(Long newsletterId, Long photoId) {

        NewsletterCampaign campaign = campaigns.findPublishedById(newsletterId)
                .orElseThrow(() ->
                        new AppExceptions.ResourceNotFoundException("Newsletter"));

        if (!NewsletterContent.photoIds(campaign.getContent()).contains(photoId)) {
            throw new AppExceptions.ResourceNotFoundException("Photo");
        }

        return memoryWall.getAdminImage(photoId);
    }

    /*
     * Every photo marker must be an administrator's Memory Wall upload, at
     * most MAX_PHOTOS per newsletter and MAX_PHOTO_BYTES in total.
     */
    private void validatePhotos(String content) {

        List<Long> ids = NewsletterContent.photoIds(content);

        if (ids.isEmpty()) {
            return;
        }

        if (ids.size() > NewsletterContent.MAX_PHOTOS) {
            throw new AppExceptions.ValidationException(
                    "A newsletter can contain at most "
                    + NewsletterContent.MAX_PHOTOS + " photos.");
        }

        List<MemoryWallPhoto> found = memoryWallPhotos.findAllById(ids);

        if (found.size() != ids.size()
                || found.stream().anyMatch(p -> !"ADMIN_UPLOAD".equals(p.getSource()))) {
            throw new AppExceptions.ValidationException(
                    "One of the photos in this newsletter no longer exists. "
                    + "Remove it and upload the photo again.");
        }

        long total = 0;

        for (MemoryWallPhoto photo : found) {
            total += photo.getSizeBytes();
        }

        if (total > MAX_PHOTO_BYTES) {
            throw new AppExceptions.ValidationException(
                    "The photos in this newsletter are too large together "
                    + "(at most 15 MB). Remove a photo or use smaller ones.");
        }
    }

    private Map<Long, MemoryWallImage> loadPhotos(String content) {

        Map<Long, MemoryWallImage> photos = new LinkedHashMap<>();

        for (Long id : NewsletterContent.photoIds(content)) {
            photos.put(id, memoryWall.getAdminImage(id));
        }

        return photos;
    }

    private NewsletterCampaign getCampaign(Long id) {

        return campaigns.findActiveById(id)
                .orElseThrow(() ->
                        new AppExceptions.ResourceNotFoundException(
                                "Newsletter"
                        )
                );
    }

    private boolean newsletterEnabled() {

        return features.findByFeatureKey("NEWSLETTER")
                .map(FeatureVisibility::isEnabled)
                .orElse(false);
    }

    private void validateCampaign(
            String subject,
            String content) {

        if (subject == null
                || subject.isBlank()
                || subject.length() > 200) {

            throw new AppExceptions.ValidationException(
                    "Subject is required and must be 200 characters or fewer."
            );
        }

        if (content == null || content.isBlank()) {
            throw new AppExceptions.ValidationException(
                    "Newsletter content is required."
            );
        }
    }

    // All campaigns, with statistics calculated from their deliveries
    // in a single query.
    private List<Map<String, Object>> overviewCampaigns() {

        Map<Long, Map<String, Long>> countsByCampaign = new HashMap<>();

        for (Object[] row : deliveries.countStatusesForAllCampaigns()) {

            countsByCampaign
                    .computeIfAbsent(
                            (Long) row[0],
                            key -> new HashMap<>())
                    .put((String) row[1], (Long) row[2]);
        }

        return campaigns.findAllForAdmin()
                .stream()
                .map(campaign -> campaignMap(
                        campaign,
                        countsByCampaign.getOrDefault(
                                campaign.getId(),
                                Map.of())))
                .toList();
    }

    // Delivery counts per status for one campaign.
    private Map<String, Long> statusCounts(Long campaignId) {

        Map<String, Long> counts = new HashMap<>();

        for (Object[] row : deliveries.countStatusesForCampaign(campaignId)) {
            counts.put((String) row[0], (Long) row[1]);
        }

        return counts;
    }

    private Map<String, Object> campaignMap(
            NewsletterCampaign campaign) {

        return campaignMap(campaign, statusCounts(campaign.getId()));
    }

    /*
     * recipientCount, successCount and failedCount are not stored
     * anywhere: they are calculated from the delivery rows every time,
     * so they can never disagree with what was actually sent.
     */
    private Map<String, Object> campaignMap(
            NewsletterCampaign campaign,
            Map<String, Long> counts) {

        long recipients = 0;

        for (long count : counts.values()) {
            recipients += count;
        }

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("id", campaign.getId());
        result.put("subject", campaign.getSubject());
        result.put("content", campaign.getContent());
        result.put("status", campaign.getStatus());
        result.put("recipientCount", recipients);
        result.put("successCount", counts.getOrDefault("SENT", 0L));
        result.put("failedCount", counts.getOrDefault("FAILED", 0L));
        result.put("createdAt", campaign.getCreatedAt());
        result.put("sentAt", campaign.getSentAt());
        // the date shown with the newsletter (admin list and customer popup)
        result.put("publishedAt", campaign.getSentAt());

        return result;
    }
}
