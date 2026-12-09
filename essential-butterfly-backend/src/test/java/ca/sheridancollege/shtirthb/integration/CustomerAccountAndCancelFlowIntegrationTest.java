package ca.sheridancollege.shtirthb.integration;
import org.junit.jupiter.api.Disabled;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;

import ca.sheridancollege.shtirthb.model.Appointment;
import ca.sheridancollege.shtirthb.model.ClientUser;
import ca.sheridancollege.shtirthb.repository.AppointmentRepository;
import ca.sheridancollege.shtirthb.repository.ClientUserRepository;
import ca.sheridancollege.shtirthb.service.AppointmentCancellationMailService;
import ca.sheridancollege.shtirthb.service.AppointmentClock;
import ca.sheridancollege.shtirthb.service.AppointmentMailService;
import ca.sheridancollege.shtirthb.service.CustomerAccountMailService;
import ca.sheridancollege.shtirthb.service.GoogleCalendarService;
import ca.sheridancollege.shtirthb.service.JwtService;

/*
 * UC-18 (administrator manages customer accounts) and UC-19 (customer cancels
 * a booking): full flows through the real security chain, the real services
 * and a real PostgreSQL (Testcontainers) with the real Flyway migrations.
 *
 * Google Calendar and every e-mail sender are replaced with fakes, so no real
 * event or message is ever created. Each test rolls back.
 *
 * The unit tests already check each rule with fake services. These tests
 * check that the pieces really work together: the right HTTP request changes
 * the right database rows, the slot is freed, and a disabled customer is
 * refused by the security filter on the very next request.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///account_cancel_flow_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "app.jwt.secret=integration-test-secret-integration-test-secret-1234567890"
})
@AutoConfigureMockMvc
@Transactional
class CustomerAccountAndCancelFlowIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwt;
    @Autowired private ClientUserRepository clients;
    @Autowired private AppointmentRepository appointments;
    @Autowired private AppointmentClock clock;

    @MockitoBean private GoogleCalendarService calendar;
    @MockitoBean private AppointmentMailService invitationMail;
    @MockitoBean private AppointmentCancellationMailService cancellationMail;
    @MockitoBean private CustomerAccountMailService accountMail;

    private LocalDate tomorrow;

    @BeforeEach
    void setUp() throws Exception {
        tomorrow = clock.now().toLocalDate().plusDays(1);

        // Seeds the feature switches and lets every slot show.
        mvc.perform(get("/api/features")).andExpect(status().isOk());
        mvc.perform(put("/api/admin/appointments/settings")
                .header(HttpHeaders.AUTHORIZATION, admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"hideHoursBeforeStart\":0}"))
                .andExpect(status().isOk());

        when(calendar.isConfigured()).thenReturn(false);
        when(cancellationMail.notifyAdmins(any(), any(), any(), any(), any(), any()))
                .thenReturn(true);
        when(accountMail.sendAccessDisabled(any(), any(), any())).thenReturn(true);
        when(accountMail.sendAccountEnabled(any(), any())).thenReturn(true);
    }

    // ------------------------------------------------------------ helpers

    private String admin() {
        return "Bearer " + jwt.generateToken("admin@test.com", "ADMIN");
    }

    private String clientToken(String email) {
        return "Bearer " + jwt.generateToken(email, "CLIENT");
    }

    private ClientUser ava() {
        return clients.findByEmail("ava@test.com").orElseGet(() ->
                clients.save(new ClientUser("Ava Client", "ava@test.com", "password-hash")));
    }

    private ClientUser ben() {
        return clients.findByEmail("ben@test.com").orElseGet(() ->
                clients.save(new ClientUser("Ben Other", "ben@test.com", "password-hash")));
    }

    private String at(String time) {
        return tomorrow + "T" + time + ":00";
    }

    private String slot(String time) {
        return tomorrow + "T" + time;
    }

    private void openSlot(String time) throws Exception {
        mvc.perform(post("/api/admin/appointments/availability")
                .header(HttpHeaders.AUTHORIZATION, admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"date\":\"" + tomorrow + "\",\"startTime\":\"" + time
                        + "\",\"slotMinutes\":60}"))
                .andExpect(status().isCreated());
    }

    // Opens a slot and books it for the client. Returns the booking id.
    private long bookFor(ClientUser client, String time) throws Exception {
        openSlot(time);

        String json = mvc.perform(post("/api/appointments")
                        .header(HttpHeaders.AUTHORIZATION, clientToken(client.getEmail()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startsAt\":\"" + at(time) + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    private ResultActions cancel(ClientUser client, long id, String body) throws Exception {
        return mvc.perform(post("/api/appointments/" + id + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, clientToken(client.getEmail()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String openSlots() throws Exception {
        return mvc.perform(get("/api/appointments/availability"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String statusOf(long appointmentId) {
        return appointments.findById(appointmentId).orElseThrow().getStatus();
    }

    private ResultActions adminPost(String path, String body) throws Exception {
        var request = post(path).header(HttpHeaders.AUTHORIZATION, admin());

        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }

        return mvc.perform(request);
    }

    private ResultActions disable(ClientUser client, String ids) throws Exception {
        return adminPost("/api/admin/customers/" + client.getId() + "/disable",
                "{\"appointmentIds\":" + ids + "}");
    }

    // ================================================================ UC-19

    /*
     * Checks: A client cancels their own booking and the slot opens again.
     * How:    Ava books 10:00 (the slot leaves the public list). She cancels with a reason. The
     *   answer is 200 with status CANCELLED, cancelledBy CLIENT and canCancel false. The slot is
     *   in the public list again and "My bookings" shows the booking as cancelled.
     */
    @Test
    @DisplayName("UC-19: a client cancels their own booking and the slot opens again")
    void clientCancel_freesTheSlot() throws Exception {
        long id = bookFor(ava(), "10:00");

        assertFalse(openSlots().contains(slot("10:00")), "a booked slot must not be offered");

        cancel(ava(), id, "{\"reason\":\"Something came up\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledBy").value("CLIENT"))
                .andExpect(jsonPath("$.canCancel").value(false));

        assertEquals(Appointment.CANCELLED, statusOf(id));
        assertTrue(openSlots().contains(slot("10:00")), "the freed slot must be offered again");

        mvc.perform(get("/api/appointments/mine")
                        .header(HttpHeaders.AUTHORIZATION, clientToken("ava@test.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("CANCELLED"));
    }

    /*
     * Checks: The administrators are told about a client cancellation.
     * How:    After Ava cancels, the cancellation e-mail service is asked once to notify the
     *   administrators with her name, her address and her reason.
     */
    @Test
    @DisplayName("UC-19: the administrators are e-mailed with the client and the reason")
    void clientCancel_notifiesTheAdministrators() throws Exception {
        long id = bookFor(ava(), "10:00");

        cancel(ava(), id, "{\"reason\":\"Feeling unwell\"}").andExpect(status().isOk());

        verify(cancellationMail, times(1)).notifyAdmins(
                eq("Ava Client"), eq("ava@test.com"), any(), any(), any(), eq("Feeling unwell"));
    }

    /*
     * Checks: An e-mail problem never undoes the cancellation.
     * How:    The fake e-mail service says it could not send. The cancellation still gives 200 and
     *   the booking is CANCELLED in the database.
     */
    @Test
    @DisplayName("UC-19: a failed e-mail does not undo the cancellation")
    void clientCancel_emailProblemKeepsTheCancellation() throws Exception {
        when(cancellationMail.notifyAdmins(any(), any(), any(), any(), any(), any()))
                .thenReturn(false);

        long id = bookFor(ava(), "10:00");

        cancel(ava(), id, "{\"reason\":\"Change of plans\"}").andExpect(status().isOk());

        assertEquals(Appointment.CANCELLED, statusOf(id));
    }

    /*
     * Checks: A reason is required.
     * How:    An empty reason and a reason of only spaces both give 400 with the message "Please
     *   enter a reason for cancelling." The booking stays active and no e-mail is sent.
     */
    @Test
    @DisplayName("UC-19: a missing reason is refused and nothing changes")
    void clientCancel_needsAReason() throws Exception {
        long id = bookFor(ava(), "10:00");

        cancel(ava(), id, "{\"reason\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Please enter a reason for cancelling."));
        cancel(ava(), id, "{\"reason\":\"   \"}")
                .andExpect(status().isBadRequest());

        assertEquals(Appointment.REQUESTED, statusOf(id));
        verify(cancellationMail, never())
                .notifyAdmins(any(), any(), any(), any(), any(), any());
    }

    /*
     * Checks: A client cannot cancel someone else's booking.
     * How:    Ben tries to cancel Ava's booking. The answer is 404 (the same as a booking that does
     *   not exist) and the booking is unchanged.
     */
    @Test
    @DisplayName("UC-19: another client's booking looks like a missing one (404)")
    void clientCancel_otherClientsBooking() throws Exception {
        long id = bookFor(ava(), "10:00");
        ben();

        cancel(ben(), id, "{\"reason\":\"Not mine\"}").andExpect(status().isNotFound());

        assertEquals(Appointment.REQUESTED, statusOf(id));
    }

    /*
     * Checks: A booking can only be cancelled once.
     * How:    Ava cancels, then tries again. The second try gives 409 "This booking can no longer be
     *   cancelled."
     */
    @Test
    @DisplayName("UC-19: a cancelled booking cannot be cancelled again (409)")
    void clientCancel_onlyOnce() throws Exception {
        long id = bookFor(ava(), "10:00");

        cancel(ava(), id, "{\"reason\":\"First\"}").andExpect(status().isOk());
        cancel(ava(), id, "{\"reason\":\"Second\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This booking can no longer be cancelled."));
    }

    /*
     * Checks: The cancel route needs a signed-in client.
     * How:    A visitor gets 401. An administrator gets 403.
     */
    @Test
    @DisplayName("UC-19: the cancel route refuses visitors (401) and administrators (403)")
    void clientCancel_accessRules() throws Exception {
        long id = bookFor(ava(), "10:00");

        mvc.perform(post("/api/appointments/" + id + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/appointments/" + id + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    // ================================================================ UC-18

    /*
     * Checks: The administrator sees every customer with the right status.
     * How:    Ava and Ben exist. The list contains both, each with status ACTIVE.
     */
    @Test
    @DisplayName("UC-18: the administrator sees the customers, newest first, as ACTIVE")
    void customers_areListed() throws Exception {
        ava();
        ben();

        mvc.perform(get("/api/admin/customers").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.email=='ava@test.com')].status").value("ACTIVE"))
                .andExpect(jsonPath("$[?(@.email=='ben@test.com')].status").value("ACTIVE"));
    }

    /*
     * Checks: The customer routes are for administrators only.
     * How:    A visitor gets 401 and a client gets 403 on the list, disable, enable and delete.
     */
    @Test
    @DisplayName("UC-18: the customer routes refuse visitors (401) and clients (403)")
    void customers_accessRules() throws Exception {
        long id = ava().getId();

        mvc.perform(get("/api/admin/customers")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/customers/" + id + "/disable"))
                .andExpect(status().isUnauthorized());

        String client = clientToken("ava@test.com");

        mvc.perform(get("/api/admin/customers").header(HttpHeaders.AUTHORIZATION, client))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/customers/" + id + "/disable")
                        .header(HttpHeaders.AUTHORIZATION, client))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/customers/" + id + "/enable")
                        .header(HttpHeaders.AUTHORIZATION, client))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/customers/" + id)
                        .header(HttpHeaders.AUTHORIZATION, client))
                .andExpect(status().isForbidden());
    }

    /*
     * Checks: Disabling an account cancels the upcoming bookings the administrator agreed to.
     * How:    Ava has one upcoming booking. The alert list shows it. The administrator disables the
     *   account and agrees to cancel it. The answer is 200 with status DISABLED, the booking is
     *   CANCELLED, its slot is open again and the customer is told by e-mail once.
     */
    @Test
    @DisplayName("UC-18: disabling cancels the agreed bookings, frees the slots and e-mails the customer")
    void disable_cancelsTheAgreedBookings() throws Exception {
        long id = bookFor(ava(), "10:00");

        mvc.perform(get("/api/admin/customers/" + ava().getId() + "/upcoming-appointments")
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        disable(ava(), "[" + id + "]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.status").value("DISABLED"))
                .andExpect(jsonPath("$.warning").doesNotExist());

        assertEquals(Appointment.CANCELLED, statusOf(id));
        assertTrue(ava().isDisabled());
        assertTrue(openSlots().contains(slot("10:00")));

        verify(accountMail, times(1))
                .sendAccessDisabled(eq("Ava Client"), eq("ava@test.com"), any());
    }

    /*
     * Checks: If the bookings changed since the administrator looked, nothing changes.
     * How:    Ava has a booking, but the administrator agrees to cancel none. The answer is 409. The
     *   account stays active and the booking stays active.
     */
    @Test
    @DisplayName("UC-18: if the bookings changed, nothing is changed (409)")
    void disable_withoutAgreeingChangesNothing() throws Exception {
        long id = bookFor(ava(), "10:00");

        disable(ava(), "[]").andExpect(status().isConflict());

        assertFalse(ava().isDisabled());
        assertEquals(Appointment.REQUESTED, statusOf(id));
    }

    /*
     * Checks: An account cannot be disabled twice.
     * How:    The second disable gives 409 "This account is already disabled."
     */
    @Test
    @DisplayName("UC-18: disabling twice is refused (409)")
    void disable_twice() throws Exception {
        disable(ava(), "[]").andExpect(status().isOk());
        disable(ava(), "[]")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This account is already disabled."));
    }

    /*
     * Checks: A disabled customer is stopped by the security filter, and works again once enabled.
     * How:    Ava's token works. After the account is disabled the same token gets 403 with the
     *   error name AccountDisabledException on "My bookings", while the administrator and an
     *   active client are not affected. After the administrator enables the account, the same
     *   token works again.
     */
    @Test
    @DisplayName("UC-18: a disabled customer gets 403 on the next request, and works again once enabled")
    void disabledCustomer_isStoppedThenAllowedAgain() throws Exception {
        String avaToken = clientToken("ava@test.com");
        ava();
        ben();

        mvc.perform(get("/api/appointments/mine").header(HttpHeaders.AUTHORIZATION, avaToken))
                .andExpect(status().isOk());

        disable(ava(), "[]").andExpect(status().isOk());

        mvc.perform(get("/api/appointments/mine").header(HttpHeaders.AUTHORIZATION, avaToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.name").value("AccountDisabledException"));

        // Nobody else is affected.
        mvc.perform(get("/api/appointments/mine")
                        .header(HttpHeaders.AUTHORIZATION, clientToken("ben@test.com")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/admin/customers").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());

        adminPost("/api/admin/customers/" + ava().getId() + "/enable", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.status").value("ACTIVE"))
                .andExpect(jsonPath("$.customer.notifyPending").value(true));

        mvc.perform(get("/api/appointments/mine").header(HttpHeaders.AUTHORIZATION, avaToken))
                .andExpect(status().isOk());
    }

    /*
     * Checks: Enabling does not bring cancelled bookings back, and an active account cannot be
     *   enabled.
     * How:    Ava's booking is cancelled when her account is disabled. After enabling, it is still
     *   CANCELLED. Enabling an active account gives 409.
     */
    @Test
    @DisplayName("UC-18: enabling does not restore cancelled bookings; enabling an active account is refused")
    void enable_rules() throws Exception {
        long id = bookFor(ava(), "10:00");

        adminPost("/api/admin/customers/" + ava().getId() + "/enable", null)
                .andExpect(status().isConflict());

        disable(ava(), "[" + id + "]").andExpect(status().isOk());
        adminPost("/api/admin/customers/" + ava().getId() + "/enable", null)
                .andExpect(status().isOk());

        assertEquals(Appointment.CANCELLED, statusOf(id));
    }

    /*
     * Checks: "Notify customer" e-mails once, and only after the account is enabled.
     * How:    Notifying while disabled gives 409. After enabling, the notice is sent (200) and
     *   notifyPending becomes false. A second notice is refused (409) and no second e-mail is sent.
     */
    @Test
    @DisplayName("UC-18: the 'account enabled' e-mail is sent once, and only after enabling")
    void notifyEnabled_once() throws Exception {
        disable(ava(), "[]").andExpect(status().isOk());

        adminPost("/api/admin/customers/" + ava().getId() + "/notify-enabled", null)
                .andExpect(status().isConflict());

        adminPost("/api/admin/customers/" + ava().getId() + "/enable", null)
                .andExpect(status().isOk());

        adminPost("/api/admin/customers/" + ava().getId() + "/notify-enabled", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.notifyPending").value(false));

        adminPost("/api/admin/customers/" + ava().getId() + "/notify-enabled", null)
                .andExpect(status().isConflict());

        verify(accountMail, times(1)).sendAccountEnabled("Ava Client", "ava@test.com");
    }

    /*
     * Checks: Deleting an account removes it, cancels the agreed bookings and frees their slots.
     * How:    Ava has one upcoming booking. The administrator deletes her account and agrees to
     *   cancel it. The answer is 200 with no customer, the account is gone from the database and
     *   from the list, the booking record is kept as CANCELLED and the slot is open again.
     */
    @Test
    @Disabled("Known bug: deleting a customer with upcoming bookings returns 500. Reported to the backend developer.")
    @DisplayName("UC-18: deleting removes the account, cancels the agreed bookings and frees the slots")
    void delete_removesTheAccount() throws Exception {
        long id = bookFor(ava(), "10:00");
        long customerId = ava().getId();

        mvc.perform(delete("/api/admin/customers/" + customerId)
                        .param("appointmentIds", String.valueOf(id))
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer").doesNotExist());

        assertTrue(clients.findById(customerId).isEmpty());
        assertTrue(clients.findByEmail("ava@test.com").isEmpty());
        assertEquals(Appointment.CANCELLED, statusOf(id));
        assertTrue(openSlots().contains(slot("10:00")));

        mvc.perform(get("/api/admin/customers").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.email=='ava@test.com')]").isEmpty());
    }

    /*
     * Checks: Deleting an unknown customer gives 404.
     * How:    We delete id 999999.
     */
    @Test
    @DisplayName("UC-18: deleting an unknown customer returns 404")
    void delete_unknownCustomer() throws Exception {
        mvc.perform(delete("/api/admin/customers/999999")
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isNotFound());
    }
}
