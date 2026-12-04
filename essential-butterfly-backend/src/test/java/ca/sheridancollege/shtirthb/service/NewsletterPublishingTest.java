package ca.sheridancollege.shtirthb.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.multipart.MultipartFile;

import ca.sheridancollege.shtirthb.dto.MemoryWallImage;
import ca.sheridancollege.shtirthb.dto.MemoryWallPhotoAdminResponse;
import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.model.MemoryWallPhoto;
import ca.sheridancollege.shtirthb.model.NewsletterCampaign;
import ca.sheridancollege.shtirthb.model.NewsletterDelivery;
import ca.sheridancollege.shtirthb.model.NewsletterSubscriber;
import ca.sheridancollege.shtirthb.repository.FeatureVisibilityRepository;
import ca.sheridancollege.shtirthb.repository.MemoryWallPhotoRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterCampaignRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterDeliveryRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterSubscriberRepository;

/*
 * Unit tests for the Sprint 4 newsletter changes in NewsletterService:
 * sending also publishes the newsletter on every customer's dashboard,
 * deleting (a draft is removed, a sent newsletter is only hidden),
 * photos inside a newsletter, and what customers can read.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NewsletterPublishingTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 3, 10, 0);
    private static final LocalDateTime EARLIER = LocalDateTime.of(2026, 12, 1, 8, 0);
    private static final String ADMIN = "admin@example.com";

    @Mock NewsletterSubscriberRepository subscribers;
    @Mock NewsletterCampaignRepository campaigns;
    @Mock NewsletterDeliveryRepository deliveries;
    @Mock FeatureVisibilityRepository features;
    @Mock NewsletterMailService mail;
    @Mock MemoryWallService memoryWall;
    @Mock MemoryWallPhotoRepository memoryWallPhotos;
    @Mock AuditTrailService auditTrail;
    @Mock AppointmentClock clock;

    NewsletterService service;

    @BeforeEach void setUp() {
        service = new NewsletterService(subscribers, campaigns, deliveries, features, mail,
                memoryWall, memoryWallPhotos, auditTrail, clock);

        when(clock.now()).thenReturn(NOW);
        when(campaigns.save(any(NewsletterCampaign.class))).thenAnswer(call -> call.getArgument(0));
        when(deliveries.save(any(NewsletterDelivery.class))).thenAnswer(call -> call.getArgument(0));
    }

    // ------------------------------------------------------------------ helpers

    private NewsletterCampaign draft(String content) {
        NewsletterCampaign campaign = new NewsletterCampaign("Winter news", content);
        when(campaigns.findActiveById(1L)).thenReturn(Optional.of(campaign));
        return campaign;
    }

    private NewsletterCampaign sent() {
        NewsletterCampaign campaign = draft("Hello");
        campaign.recordOutcome(1, 0, EARLIER);
        return campaign;
    }

    private static MemoryWallPhoto photo(String source, int sizeBytes) {
        MemoryWallPhoto photo = mock(MemoryWallPhoto.class);
        when(photo.getSource()).thenReturn(source);
        when(photo.getSizeBytes()).thenReturn(sizeBytes);
        return photo;
    }

    private static List<NewsletterSubscriber> subscribersOf(String... emails) {
        return java.util.Arrays.stream(emails).map(NewsletterSubscriber::new).toList();
    }

    // -------------------------------------------------------------------- send

    /*
     * Checks: Sending with no subscribers still publishes the newsletter.
     * How:    The subscriber list is empty. The newsletter becomes SENT with today's date as its
     *   published date, and no email and no photo is touched.
     */
    @Test void sendingWithNoSubscribersStillPublishes() {
        NewsletterCampaign campaign = draft("Hello");
        when(subscribers.findAllByActiveTrueOrderByCreatedAtDesc()).thenReturn(List.of());

        Map<String, Object> result = service.send(1L);

        assertEquals("SENT", campaign.getStatus());
        assertEquals(NOW, campaign.getSentAt());
        assertEquals(NOW, result.get("publishedAt"));
        verify(mail, never()).send(any(), any(), any());
        verify(memoryWall, never()).getAdminImage(anyLong());
        verify(campaigns).save(campaign);
    }

    /*
     * Checks: When one email fails and one works, the newsletter is PARTIAL but still published.
     * How:    Two subscribers. The mail service throws for the second. Both are tried.
     */
    @Test void oneFailedEmailMakesTheNewsletterPartial() {
        NewsletterCampaign campaign = draft("Hello");
        List<NewsletterSubscriber> active = subscribersOf("a@example.com", "b@example.com");
        when(subscribers.findAllByActiveTrueOrderByCreatedAtDesc()).thenReturn(active);
        doThrow(new RuntimeException("smtp down")).when(mail).send(any(), eq(active.get(1)), any());

        service.send(1L);

        assertEquals("PARTIAL", campaign.getStatus());
        assertEquals(NOW, campaign.getSentAt());
        verify(mail, times(2)).send(any(), any(), any());
    }

    /*
     * Checks: A newsletter that was already sent cannot be sent again.
     * How:    The newsletter is SENT. The service answers with a conflict and sends nothing.
     */
    @Test void aSentNewsletterCannotBeSentAgain() {
        sent();

        AppExceptions.ConflictException thrown =
                assertThrows(AppExceptions.ConflictException.class, () -> service.send(1L));

        assertEquals("This newsletter has already been processed.", thrown.getMessage());
        verify(mail, never()).send(any(), any(), any());
    }

    /*
     * Checks: An unknown or deleted newsletter cannot be sent.
     * How:    The repository finds no active newsletter with that id. The answer is "not found".
     */
    @Test void sendingAnUnknownNewsletterIsNotFound() {
        when(campaigns.findActiveById(9L)).thenReturn(Optional.empty());

        AppExceptions.ResourceNotFoundException thrown =
                assertThrows(AppExceptions.ResourceNotFoundException.class, () -> service.send(9L));

        assertEquals("Newsletter not found.", thrown.getMessage());
    }

    /*
     * Checks: A photo is loaded once, not once for every subscriber.
     * How:    Two subscribers and one photo marker. getAdminImage(5) is called one time.
     */
    @Test void aPhotoIsLoadedOnceForAllSubscribers() {
        draft("Hi [[photo:5]]");
        List<MemoryWallPhoto> found = List.of(photo("ADMIN_UPLOAD", 1000));
        when(memoryWallPhotos.findAllById(List.of(5L))).thenReturn(found);
        when(memoryWall.getAdminImage(5L)).thenReturn(new MemoryWallImage("image/jpeg", new byte[] {1}));
        when(subscribers.findAllByActiveTrueOrderByCreatedAtDesc())
                .thenReturn(subscribersOf("a@example.com", "b@example.com"));

        service.send(1L);

        verify(memoryWall, times(1)).getAdminImage(5L);
        verify(mail, times(2)).send(any(), any(), any());
    }

    // ------------------------------------------------------------------- retry

    /*
     * Checks: A retry with nothing to retry is refused.
     * How:    There are no failed deliveries. The service answers with a conflict.
     */
    @Test void retryWithNoFailedRecipientsIsRefused() {
        draft("Hello");
        when(deliveries.findAllByCampaignIdAndStatus(1L, "FAILED")).thenReturn(List.of());

        AppExceptions.ConflictException thrown =
                assertThrows(AppExceptions.ConflictException.class, () -> service.retryFailed(1L));

        assertEquals("There are no failed recipients to retry.", thrown.getMessage());
    }

    /*
     * Checks: A successful retry keeps the first published date.
     * How:    The newsletter was first sent on 1 December and failed. The retry works on 3 December.
     *   The status becomes SENT and the published date stays 1 December.
     */
    @Test void aRetryKeepsThePublishedDate() {
        NewsletterCampaign campaign = draft("Hello");
        campaign.recordOutcome(0, 1, EARLIER);
        NewsletterDelivery failed = new NewsletterDelivery(campaign, new NewsletterSubscriber("a@example.com"));
        failed.markFailed("smtp down");
        when(deliveries.findAllByCampaignIdAndStatus(1L, "FAILED")).thenReturn(List.of(failed));
        List<Object[]> counts = new java.util.ArrayList<>();
        counts.add(new Object[] {"SENT", 1L});
        when(deliveries.countStatusesForCampaign(1L)).thenReturn(counts);

        service.retryFailed(1L);

        assertEquals("SENT", campaign.getStatus());
        assertEquals(EARLIER, campaign.getSentAt());
    }

    // ------------------------------------------------------------------ delete

    /*
     * Checks: Deleting a draft removes it from the database.
     * How:    The draft is deleted. The audit trail records the administrator.
     */
    @Test void deletingADraftRemovesIt() {
        NewsletterCampaign campaign = draft("Hello");

        service.deleteCampaign(1L, ADMIN);

        verify(auditTrail).actAs(ADMIN);
        verify(campaigns).delete(campaign);
        verify(campaigns).flush();
    }

    /*
     * Checks: Deleting a sent newsletter only hides it, so the email history is kept.
     * How:    The newsletter gets a deleted time and is saved. It is never removed from the database.
     */
    @Test void deletingASentNewsletterOnlyHidesIt() {
        NewsletterCampaign campaign = sent();

        service.deleteCampaign(1L, ADMIN);

        assertEquals(NOW, campaign.getDeletedAt());
        verify(campaigns, never()).delete(any(NewsletterCampaign.class));
        verify(campaigns).save(campaign);
        verify(auditTrail).actAs(ADMIN);
    }

    /*
     * Checks: Deleting an unknown newsletter is "not found" and nothing is recorded.
     * How:    The repository finds nothing. The audit trail is not used.
     */
    @Test void deletingAnUnknownNewsletterIsNotFound() {
        when(campaigns.findActiveById(9L)).thenReturn(Optional.empty());

        assertThrows(AppExceptions.ResourceNotFoundException.class,
                () -> service.deleteCampaign(9L, ADMIN));

        verify(auditTrail, never()).actAs(any());
    }

    /*
     * Checks: A sent newsletter cannot be edited.
     * How:    updateCampaign on a SENT newsletter answers with a conflict.
     */
    @Test void aSentNewsletterCannotBeEdited() {
        sent();

        AppExceptions.ConflictException thrown = assertThrows(AppExceptions.ConflictException.class,
                () -> service.updateCampaign(1L, "New subject", "New text"));

        assertEquals("Only draft newsletters can be edited.", thrown.getMessage());
    }

    // ------------------------------------------------------------------ photos

    /*
     * Checks: A newsletter without photos does not ask the Memory Wall anything.
     * How:    createCampaign with plain text. The photo repository is never used.
     */
    @Test void aNewsletterWithoutPhotosDoesNotLookThemUp() {
        service.createCampaign("Winter news", "Just text");

        verify(memoryWallPhotos, never()).findAllById(any());
        verify(campaigns).save(any(NewsletterCampaign.class));
    }

    /*
     * Checks: Six photos are allowed.
     * How:    Six markers, and the repository finds six administrator photos.
     */
    @Test void sixPhotosAreAccepted() {
        List<MemoryWallPhoto> found = List.of(
                photo("ADMIN_UPLOAD", 100), photo("ADMIN_UPLOAD", 100), photo("ADMIN_UPLOAD", 100),
                photo("ADMIN_UPLOAD", 100), photo("ADMIN_UPLOAD", 100), photo("ADMIN_UPLOAD", 100));
        when(memoryWallPhotos.findAllById(List.of(1L, 2L, 3L, 4L, 5L, 6L))).thenReturn(found);

        service.createCampaign("Winter news",
                "[[photo:1]][[photo:2]][[photo:3]][[photo:4]][[photo:5]][[photo:6]] text");

        verify(campaigns).save(any(NewsletterCampaign.class));
    }

    /*
     * Checks: A seventh photo is refused.
     * How:    Seven markers. The answer is a validation error and nothing is saved.
     */
    @Test void aSeventhPhotoIsRefused() {
        AppExceptions.ValidationException thrown = assertThrows(AppExceptions.ValidationException.class,
                () -> service.createCampaign("Winter news",
                        "[[photo:1]][[photo:2]][[photo:3]][[photo:4]][[photo:5]][[photo:6]][[photo:7]] text"));

        assertEquals("A newsletter can contain at most 6 photos.", thrown.getMessage());
        verify(campaigns, never()).save(any(NewsletterCampaign.class));
    }

    /*
     * Checks: A photo that no longer exists is refused.
     * How:    Two markers, but the repository finds only one photo.
     */
    @Test void aMissingPhotoIsRefused() {
        List<MemoryWallPhoto> found = List.of(photo("ADMIN_UPLOAD", 100));
        when(memoryWallPhotos.findAllById(List.of(1L, 2L))).thenReturn(found);

        AppExceptions.ValidationException thrown = assertThrows(AppExceptions.ValidationException.class,
                () -> service.createCampaign("Winter news", "[[photo:1]] [[photo:2]] text"));

        assertTrue(thrown.getMessage().startsWith("One of the photos in this newsletter no longer exists."));
        verify(campaigns, never()).save(any(NewsletterCampaign.class));
    }

    /*
     * Checks: Only photos the administrator uploaded can be used. A customer's photo cannot.
     * How:    The repository returns a photo whose source is not ADMIN_UPLOAD.
     */
    @Test void aPhotoThatIsNotFromTheAdministratorIsRefused() {
        List<MemoryWallPhoto> found = List.of(photo("TESTIMONIAL", 100));
        when(memoryWallPhotos.findAllById(List.of(1L))).thenReturn(found);

        assertThrows(AppExceptions.ValidationException.class,
                () -> service.createCampaign("Winter news", "[[photo:1]] text"));
    }

    /*
     * Checks: The photos together may not be larger than 15 MB.
     * How:    Two photos of 10,000,000 bytes each (about 19 MB).
     */
    @Test void photosThatAreTooLargeTogetherAreRefused() {
        List<MemoryWallPhoto> found = List.of(
                photo("ADMIN_UPLOAD", 10_000_000), photo("ADMIN_UPLOAD", 10_000_000));
        when(memoryWallPhotos.findAllById(List.of(1L, 2L))).thenReturn(found);

        AppExceptions.ValidationException thrown = assertThrows(AppExceptions.ValidationException.class,
                () -> service.createCampaign("Winter news", "[[photo:1]] [[photo:2]] text"));

        assertTrue(thrown.getMessage().contains("at most 15 MB"));
    }

    /*
     * Checks: Photos that add up to exactly 15 MB are allowed (the limit is "more than 15 MB").
     * How:    One photo of 15 x 1024 x 1024 bytes.
     */
    @Test void photosOfExactlyFifteenMegabytesAreAccepted() {
        List<MemoryWallPhoto> found = List.of(photo("ADMIN_UPLOAD", 15 * 1024 * 1024));
        when(memoryWallPhotos.findAllById(List.of(1L))).thenReturn(found);

        service.createCampaign("Winter news", "[[photo:1]] text");

        verify(campaigns).save(any(NewsletterCampaign.class));
    }

    /*
     * Checks: A photo for a newsletter is a normal Memory Wall upload. The answer holds its id and marker.
     * How:    The Memory Wall service returns photo 42. The result has the id 42 and the text [[photo:42]].
     */
    @Test void uploadingAPhotoReturnsTheIdAndTheMarker() {
        MultipartFile file = mock(MultipartFile.class);
        MemoryWallPhotoAdminResponse response = mock(MemoryWallPhotoAdminResponse.class);
        when(response.id()).thenReturn(42L);
        when(memoryWall.upload(file, null, ADMIN)).thenReturn(response);

        Map<String, Object> result = service.uploadPhoto(file, ADMIN);

        assertEquals(42L, result.get("id"));
        assertEquals("[[photo:42]]", result.get("marker"));
    }

    // --------------------------------------------------------- what customers read

    /*
     * Checks: Customers get each published newsletter with its subject, text and published date.
     * How:    The repository returns one sent newsletter. The list has one item with these fields.
     */
    @Test void customersSeeTheSubjectTheTextAndThePublishedDate() {
        NewsletterCampaign campaign = new NewsletterCampaign("Winter news", "Hello everyone");
        campaign.recordOutcome(1, 0, EARLIER);
        when(campaigns.findAllPublished()).thenReturn(List.of(campaign));

        List<Map<String, Object>> list = service.publishedNewsletters();

        assertEquals(1, list.size());
        assertEquals("Winter news", list.get(0).get("subject"));
        assertEquals("Hello everyone", list.get(0).get("content"));
        assertEquals(EARLIER, list.get(0).get("publishedAt"));
    }

    /*
     * Checks: Nothing published means an empty list.
     * How:    The repository returns an empty list.
     */
    @Test void customersSeeAnEmptyListWhenNothingIsPublished() {
        when(campaigns.findAllPublished()).thenReturn(List.of());

        assertTrue(service.publishedNewsletters().isEmpty());
    }

    /*
     * Checks: A customer can load a photo that is placed in a published newsletter.
     * How:    Newsletter 1 contains photo 5. The Memory Wall service gives the picture.
     */
    @Test void aPhotoInAPublishedNewsletterCanBeLoaded() {
        NewsletterCampaign campaign = new NewsletterCampaign("Winter news", "Hi [[photo:5]]");
        MemoryWallImage image = new MemoryWallImage("image/png", new byte[] {1, 2});
        when(campaigns.findPublishedById(1L)).thenReturn(Optional.of(campaign));
        when(memoryWall.getAdminImage(5L)).thenReturn(image);

        assertSame(image, service.publishedNewsletterPhoto(1L, 5L));
    }

    /*
     * Checks: A customer cannot use a published newsletter to load some other photo.
     * How:    Newsletter 1 contains photo 5. Asking for photo 6 is "not found" and no picture is read.
     */
    @Test void aPhotoThatIsNotInTheNewsletterIsNotFound() {
        NewsletterCampaign campaign = new NewsletterCampaign("Winter news", "Hi [[photo:5]]");
        when(campaigns.findPublishedById(1L)).thenReturn(Optional.of(campaign));

        AppExceptions.ResourceNotFoundException thrown = assertThrows(
                AppExceptions.ResourceNotFoundException.class,
                () -> service.publishedNewsletterPhoto(1L, 6L));

        assertEquals("Photo not found.", thrown.getMessage());
        verify(memoryWall, never()).getAdminImage(anyLong());
    }

    /*
     * Checks: A draft or a deleted newsletter has no photos for customers.
     * How:    The repository finds no published newsletter. The answer is "not found".
     */
    @Test void aNewsletterThatIsNotPublishedIsNotFound() {
        when(campaigns.findPublishedById(1L)).thenReturn(Optional.empty());

        AppExceptions.ResourceNotFoundException thrown = assertThrows(
                AppExceptions.ResourceNotFoundException.class,
                () -> service.publishedNewsletterPhoto(1L, 5L));

        assertEquals("Newsletter not found.", thrown.getMessage());
    }
}
