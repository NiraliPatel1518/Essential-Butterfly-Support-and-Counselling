package ca.sheridancollege.shtirthb.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import ca.sheridancollege.shtirthb.model.ClientUser;
import ca.sheridancollege.shtirthb.model.NewsletterCampaign;
import ca.sheridancollege.shtirthb.model.NewsletterSubscriber;
import ca.sheridancollege.shtirthb.repository.ClientUserRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterCampaignRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterDeliveryRepository;
import ca.sheridancollege.shtirthb.repository.NewsletterSubscriberRepository;
import ca.sheridancollege.shtirthb.service.JwtService;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/*
 * Integration tests for the Sprint 4 newsletter dashboard:
 *   admin sends a newsletter -> it is published on every signed-in customer's dashboard
 *   -> admin deletes it (a draft is removed, a sent newsletter is only hidden).
 *
 * Real application, real PostgreSQL (Testcontainers), real security rules and the real
 * database rules from migration V20. The mail sender is replaced by a mock, so no real
 * email is sent. Every test is rolled back at the end.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///newsletter_dashboard_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "app.jwt.secret=integration-test-secret-integration-test-secret-1234567890",
        "app.mail.from-address=noreply@butterfly.test"
})
@AutoConfigureMockMvc
@Transactional
class NewsletterDashboardFlowIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired NewsletterSubscriberRepository subscribers;
    @Autowired NewsletterCampaignRepository campaigns;
    @Autowired NewsletterDeliveryRepository deliveries;
    @Autowired ClientUserRepository clients;
    @Autowired JwtService jwt;

    @MockitoBean JavaMailSender mailSender;

    @BeforeEach
    void setUp() throws Exception {
        when(mailSender.createMimeMessage())
                .thenAnswer(call -> new MimeMessage((Session) null));

        // The website asks for /api/features when it opens. This also creates the
        // default settings (all features on), which the newsletter depends on.
        mvc.perform(get("/api/features")).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- helpers

    private String admin() {
        return "Bearer " + jwt.generateToken("admin@test.com", "ADMIN");
    }

    private String client() {
        clients.save(new ClientUser("Jane Lee", "jane@mail.com", "hash"));
        return "Bearer " + jwt.generateToken("jane@mail.com", "CLIENT");
    }

    private ResultActions createDraft(String content) throws Exception {
        return mvc.perform(post("/api/admin/newsletter")
                .header(HttpHeaders.AUTHORIZATION, admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(String.format("{\"subject\":\"December news\",\"content\":\"%s\"}", content)));
    }

    private long newDraft() throws Exception {
        createDraft("Hello everyone, here is our news.").andExpect(status().isCreated());
        return campaigns.findAll().get(0).getId();
    }

    private long newSentNewsletter() throws Exception {
        subscribers.save(new NewsletterSubscriber("one@mail.com"));
        long id = newDraft();

        mvc.perform(post("/api/admin/newsletter/" + id + "/send")
                .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());

        return id;
    }

    private NewsletterCampaign campaign(long id) {
        return campaigns.findById(id).orElseThrow();
    }

    private ResultActions adminDelete(long id) throws Exception {
        return mvc.perform(delete("/api/admin/newsletter/" + id)
                .header(HttpHeaders.AUTHORIZATION, admin()));
    }

    // ------------------------------------------------- what customers can read

    /*
     * Checks: A sent newsletter appears on the dashboard of a signed-in customer who is not a subscriber.
     * How:    The list has one item with the subject, the text and a published date.
     */
    @Test
    void aSentNewsletter_appearsOnTheCustomerDashboard() throws Exception {
        newSentNewsletter();

        mvc.perform(get("/api/newsletters").header(HttpHeaders.AUTHORIZATION, client()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].subject").value("December news"))
                .andExpect(jsonPath("$[0].content").value("Hello everyone, here is our news."))
                .andExpect(jsonPath("$[0].publishedAt").isNotEmpty());
    }

    /*
     * Checks: A newsletter sent to nobody is still published.
     * How:    There are no subscribers. The send answers 200 and the customer still sees it.
     */
    @Test
    void aNewsletterSentToNobody_isStillPublished() throws Exception {
        long id = newDraft();

        mvc.perform(post("/api/admin/newsletter/" + id + "/send")
                .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());

        mvc.perform(get("/api/newsletters").header(HttpHeaders.AUTHORIZATION, client()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    /*
     * Checks: A draft is not shown to customers.
     * How:    The admin has one draft. The customer list is empty.
     */
    @Test
    void aDraft_isNotShownToCustomers() throws Exception {
        newDraft();

        mvc.perform(get("/api/newsletters").header(HttpHeaders.AUTHORIZATION, client()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    /*
     * Checks: Someone who is not signed in cannot read the list.
     * How:    No token. The answer is a 4xx error.
     */
    @Test
    void aVisitorWithoutLogin_cannotReadTheList() throws Exception {
        mvc.perform(get("/api/newsletters"))
                .andExpect(status().is4xxClientError());
    }

    /*
     * Checks: The list is for customers. The administrator's token is refused.
     * How:    The answer is 403.
     */
    @Test
    void theAdminToken_cannotUseTheCustomerList() throws Exception {
        mvc.perform(get("/api/newsletters").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isForbidden());
    }

    /*
     * Checks: A photo of a newsletter that does not exist is "not found".
     * How:    Newsletter 999999 does not exist. The answer is 404.
     */
    @Test
    void aPhotoOfAnUnknownNewsletter_isNotFound() throws Exception {
        mvc.perform(get("/api/newsletters/999999/photos/1/image")
                .header(HttpHeaders.AUTHORIZATION, client()))
                .andExpect(status().isNotFound());
    }

    /*
     * Checks: A newsletter cannot use a photo that does not exist.
     * How:    The draft holds the marker [[photo:999999]]. The answer is 400 and nothing is saved.
     */
    @Test
    void aNewsletterWithAMissingPhoto_isRefused() throws Exception {
        createDraft("Hello [[photo:999999]]").andExpect(status().isBadRequest());

        assertTrue(campaigns.findAll().isEmpty());
    }

    // ---------------------------------------------------------- deleting (the database)

    /*
     * Checks: Deleting a draft removes the row from the database.
     * How:    The answer is 204. The campaign can no longer be found in the table.
     */
    @Test
    void deletingADraft_removesTheRowFromTheDatabase() throws Exception {
        long id = newDraft();

        adminDelete(id).andExpect(status().isNoContent());

        assertTrue(campaigns.findById(id).isEmpty());
    }

    /*
     * Checks: Deleting a sent newsletter only hides it. The row and the email history stay in the
     *   database, and the deleted time is saved.
     * How:    After the delete the campaign row still exists, deletedAt is set, and its delivery row
     *   is still there.
     */
    @Test
    void deletingASentNewsletter_hidesItButKeepsTheRowAndTheEmailHistory() throws Exception {
        long id = newSentNewsletter();
        assertEquals(1, deliveries.findAllByCampaignId(id).size());

        adminDelete(id).andExpect(status().isNoContent());

        NewsletterCampaign kept = campaign(id);
        assertNotNull(kept.getDeletedAt());
        assertTrue(kept.isDeleted());
        assertEquals("SENT", kept.getStatus());
        assertEquals(1, deliveries.findAllByCampaignId(id).size());
    }

    /*
     * Checks: A deleted newsletter disappears from the administrator's list and from every customer's
     *   dashboard.
     * How:    Both lists are empty after the delete.
     */
    @Test
    void aDeletedNewsletter_disappearsFromBothLists() throws Exception {
        long id = newSentNewsletter();

        adminDelete(id).andExpect(status().isNoContent());

        mvc.perform(get("/api/admin/newsletter").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campaigns.length()").value(0));
        mvc.perform(get("/api/newsletters").header(HttpHeaders.AUTHORIZATION, client()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    /*
     * Checks: A customer cannot delete a newsletter.
     * How:    The customer's token gets 403, and the database row is not changed.
     */
    @Test
    void aCustomer_cannotDeleteANewsletter() throws Exception {
        long id = newSentNewsletter();

        mvc.perform(delete("/api/admin/newsletter/" + id)
                .header(HttpHeaders.AUTHORIZATION, client()))
                .andExpect(status().isForbidden());

        assertNull(campaign(id).getDeletedAt());
        assertFalse(campaign(id).isDeleted());
    }

    /*
     * Checks: Deleting a newsletter that does not exist is "not found".
     * How:    Newsletter 999999 does not exist. The answer is 404.
     */
    @Test
    void deletingAnUnknownNewsletter_isNotFound() throws Exception {
        adminDelete(999999L).andExpect(status().isNotFound());
    }

    /*
     * Checks: A deleted newsletter cannot be deleted again, because the admin cannot see it any more.
     * How:    The second delete answers 404.
     */
    @Test
    void deletingTwice_isNotFoundTheSecondTime() throws Exception {
        long id = newSentNewsletter();

        adminDelete(id).andExpect(status().isNoContent());
        adminDelete(id).andExpect(status().isNotFound());
    }
}
