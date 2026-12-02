package ca.sheridancollege.shtirthb.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import ca.sheridancollege.shtirthb.dto.CustomerAccountResponse;
import ca.sheridancollege.shtirthb.dto.CustomerUpcomingAppointment;
import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.model.Appointment;
import ca.sheridancollege.shtirthb.model.ClientUser;
import ca.sheridancollege.shtirthb.repository.AppointmentRepository;
import ca.sheridancollege.shtirthb.repository.ClientUserRepository;

/*
 * Unit tests for CustomerAccountService (UC-18, administrator manages customer accounts).
 *
 * It checks that:
 *   - Disabling or deleting an account cancels exactly the upcoming appointments the administrator agreed to.
 *   - If the list changed in the meantime, nothing at all is changed.
 *   - An account cannot be disabled twice or enabled twice.
 *   - After enabling, the "Notify customer" e-mail is due once, and only for an active account.
 *   - The sentence a disabled customer sees names the cancelled appointments.
 *
 * "Now" is fixed to Monday 16 November 2026, 09:00. Mockito fakes replace the database.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerAccountServiceTest {

    private static final String ADMIN = "admin@mail.com";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 16, 9, 0);

    @Mock private ClientUserRepository clients;
    @Mock private AppointmentRepository appointments;
    @Mock private AppointmentScheduleService schedule;
    @Mock private AuditTrailService auditTrail;
    @Mock private AppointmentClock clock;

    private ClientUser client;
    private CustomerAccountService service;

    @BeforeEach
    void setUp() {
        client = new ClientUser("Ava Client", "ava@mail.com", "password");
        ReflectionTestUtils.setField(client, "id", 7L);

        when(clock.now()).thenReturn(NOW);
        when(clients.findById(7L)).thenReturn(Optional.of(client));
        when(appointments.findUpcomingForClient(7L, NOW)).thenReturn(List.of());

        service = new CustomerAccountService(
                clients, appointments, schedule, auditTrail, clock);
    }

    // ------------------------------------------------------------- helpers

    private Appointment upcoming(long id, LocalDateTime start, String eventId) {
        Appointment appointment =
                new Appointment(client, start, start.plusHours(1), NOW.minusDays(1));
        ReflectionTestUtils.setField(appointment, "id", id);
        ReflectionTestUtils.setField(appointment, "googleEventId", eventId);
        return appointment;
    }

    private void clientHasUpcoming(Appointment... list) {
        when(appointments.findUpcomingForClient(7L, NOW)).thenReturn(List.of(list));
    }

    // ================================================================ disable

    /*
     * Checks: Disabling an account cancels the agreed appointments and marks the account disabled.
     * How:    One upcoming appointment with a calendar event. The administrator agrees to its id.
     *   The appointment becomes CANCELLED by the administrator with the standard reason, the account
     *   is disabled, and the calendar event id is handed back so it can be removed afterwards.
     */
    @Test
    void disablingCancelsTheAgreedAppointmentsAndDisablesTheAccount() {
        Appointment appointment = upcoming(1L, NOW.plusDays(2), "event-1");
        clientHasUpcoming(appointment);

        CustomerAccountService.DisableResult result =
                service.disable(7L, List.of(1L), ADMIN);

        assertEquals(Appointment.CANCELLED, appointment.getStatus());
        assertEquals(CustomerAccountService.DISABLED_REASON, appointment.getStatusReason());
        assertEquals(Appointment.BY_ADMIN, appointment.getCancelledBy());
        assertTrue(client.isDisabled());
        assertEquals(NOW, client.getDisabledAt());
        assertEquals(List.of("event-1"), result.removedEventIds());
        assertEquals(List.of(NOW.plusDays(2)), result.cancelledStarts());
        assertEquals("DISABLED", result.customer().status());
        verify(auditTrail).actAs(ADMIN);
        verify(clients).saveAndFlush(client);
    }

    /*
     * Checks: Disabling takes the same lock as a new booking.
     * How:    Disable an account and verify lockForBooking was called, so a customer cannot book a slot
     *   at the same moment their account is being disabled.
     */
    @Test
    void disablingTakesTheBookingLock() {
        service.disable(7L, List.of(), ADMIN);

        verify(schedule).lockForBooking();
    }

    /*
     * Checks: An account with no upcoming appointments can still be disabled.
     * How:    The fake database returns an empty list. The account is disabled and no appointment is saved.
     */
    @Test
    void disablingAnAccountWithNoAppointmentsStillWorks() {
        CustomerAccountService.DisableResult result =
                service.disable(7L, List.of(), ADMIN);

        assertTrue(client.isDisabled());
        assertTrue(result.cancelledStarts().isEmpty());
        verify(appointments, never()).saveAllAndFlush(any());
    }

    /*
     * Checks: An account that is already disabled cannot be disabled again.
     * How:    Disable the client first, then call disable again. A business-rule error comes back.
     */
    @Test
    void disablingTwiceIsRefused() {
        client.disable(NOW.minusDays(1));

        assertThrows(AppExceptions.BusinessRuleException.class,
                () -> service.disable(7L, List.of(), ADMIN));
    }

    /*
     * Checks: If the appointment list changed since the administrator looked, nothing is changed.
     * How:    The customer has appointment 1, but the administrator only agreed to appointment 99.
     *   A conflict error comes back, the appointment stays as it was and the account stays active.
     */
    @Test
    void disablingWithAChangedAppointmentListChangesNothing() {
        Appointment appointment = upcoming(1L, NOW.plusDays(2), null);
        clientHasUpcoming(appointment);

        assertThrows(AppExceptions.ConflictException.class,
                () -> service.disable(7L, List.of(99L), ADMIN));

        assertEquals(Appointment.REQUESTED, appointment.getStatus());
        assertFalse(client.isDisabled());
        verify(appointments, never()).saveAllAndFlush(any());
    }

    /*
     * Checks: Agreeing to nothing is refused when the customer has appointments.
     * How:    The customer has one upcoming appointment, the request has no ids (or null). A conflict error comes back.
     */
    @Test
    void disablingWithoutAgreeingToTheAppointmentsIsRefused() {
        clientHasUpcoming(upcoming(1L, NOW.plusDays(2), null));

        assertThrows(AppExceptions.ConflictException.class,
                () -> service.disable(7L, null, ADMIN));
    }

    /*
     * Checks: A missing account gives "not found".
     * How:    Ask for account 404, which the fake database does not have.
     */
    @Test
    void anUnknownAccountIsNotFound() {
        when(clients.findById(404L)).thenReturn(Optional.empty());

        assertThrows(AppExceptions.ResourceNotFoundException.class,
                () -> service.disable(404L, List.of(), ADMIN));
    }

    // ================================================================= enable

    /*
     * Checks: Enabling a disabled account makes it active and makes the "Notify customer" e-mail due.
     * How:    Disable the client, enable it, and check the account is active and the notice is due.
     *   Cancelled appointments are not brought back.
     */
    @Test
    void enablingReactivatesTheAccountAndMakesTheNoticeDue() {
        client.disable(NOW.minusDays(1));

        CustomerAccountResponse response = service.enable(7L, ADMIN);

        assertFalse(client.isDisabled());
        assertTrue(client.isEnableNoticeDue());
        assertEquals("ACTIVE", response.status());
        assertTrue(response.notifyPending());
        verify(auditTrail).actAs(ADMIN);
        verify(appointments, never()).saveAllAndFlush(any());
    }

    /*
     * Checks: An account that is already active cannot be enabled.
     * How:    Call enable on an active client. A business-rule error comes back.
     */
    @Test
    void enablingAnActiveAccountIsRefused() {
        assertThrows(AppExceptions.BusinessRuleException.class,
                () -> service.enable(7L, ADMIN));
    }

    // ================================================================= delete

    /*
     * Checks: Deleting an account cancels the agreed appointments with the "deleted" reason and removes the account.
     * How:    One upcoming appointment, agreed. The appointment is cancelled with DELETED_REASON, the client is
     *   deleted and flushed, and the calendar event id is handed back.
     */
    @Test
    void deletingCancelsTheAppointmentsAndRemovesTheAccount() {
        Appointment appointment = upcoming(1L, NOW.plusDays(3), "event-9");
        clientHasUpcoming(appointment);

        CustomerAccountService.DeleteResult result =
                service.delete(7L, List.of(1L), ADMIN);

        assertEquals(Appointment.CANCELLED, appointment.getStatus());
        assertEquals(CustomerAccountService.DELETED_REASON, appointment.getStatusReason());
        assertEquals(List.of("event-9"), result.removedEventIds());
        verify(clients).delete(client);
        verify(clients).flush();
        verify(schedule).lockForBooking();
    }

    /*
     * Checks: Deleting is refused, and nothing is deleted, when the appointment list changed.
     * How:    The administrator agreed to no appointments but one exists. A conflict error comes back
     *   and the account is never deleted.
     */
    @Test
    void deletingWithAChangedAppointmentListDeletesNothing() {
        clientHasUpcoming(upcoming(1L, NOW.plusDays(3), null));

        assertThrows(AppExceptions.ConflictException.class,
                () -> service.delete(7L, List.of(), ADMIN));

        verify(clients, never()).delete(any(ClientUser.class));
    }

    /*
     * Checks: The stored reasons never contain the customer's name.
     * How:    Appointments are kept after the account is deleted, so both reason texts must not hold "Ava".
     */
    @Test
    void cancellationReasonsDoNotContainCustomerNames() {
        assertFalse(CustomerAccountService.DISABLED_REASON.contains("Ava"));
        assertFalse(CustomerAccountService.DELETED_REASON.contains("Ava"));
    }

    // =============================================================== notices

    /*
     * Checks: The "Notify customer" e-mail is only due for an enabled account that has not been told yet.
     * How:    Three cases: still disabled (refused), active but never disabled (already notified, refused),
     *   and re-enabled (allowed, returns the name and e-mail).
     */
    @Test
    void theEnableNoticeIsOnlyDueAfterEnabling() {
        client.disable(NOW.minusDays(1));
        assertThrows(AppExceptions.BusinessRuleException.class,
                () -> service.requireEnableNoticeDue(7L));

        client.enable(NOW);
        CustomerAccountService.EnableNotice notice = service.requireEnableNoticeDue(7L);
        assertEquals("Ava Client", notice.fullName());
        assertEquals("ava@mail.com", notice.email());

        client.markEnableNoticeSent();
        assertThrows(AppExceptions.BusinessRuleException.class,
                () -> service.requireEnableNoticeDue(7L));
    }

    /*
     * Checks: Marking the notice as sent makes the "Notify customer" button go away.
     * How:    Enable the client, mark the notice as sent, and check the notice is no longer due.
     */
    @Test
    void markingTheNoticeSentRemovesTheButton() {
        client.disable(NOW.minusDays(1));
        client.enable(NOW);

        CustomerAccountResponse response = service.markEnableNoticeSent(7L, ADMIN);

        assertFalse(response.notifyPending());
        assertFalse(client.isEnableNoticeDue());
    }

    // ================================================================== lists

    /*
     * Checks: The administrator's list shows each account as ACTIVE or DISABLED.
     * How:    The fake database returns one active and one disabled client. The list has both with the right status.
     */
    @Test
    void theListShowsActiveAndDisabledAccounts() {
        ClientUser other = new ClientUser("Ben Client", "ben@mail.com", "password");
        ReflectionTestUtils.setField(other, "id", 8L);
        other.disable(NOW);
        when(clients.findAllForAdmin()).thenReturn(List.of(client, other));

        List<CustomerAccountResponse> list = service.list();

        assertEquals(2, list.size());
        assertEquals("ACTIVE", list.get(0).status());
        assertEquals("DISABLED", list.get(1).status());
        assertNotNull(list.get(1).disabledAt());
        assertNull(list.get(0).disabledAt());
    }

    /*
     * Checks: The "what will be cancelled" list shows the customer's upcoming appointments.
     * How:    One upcoming appointment. The list has its id, status and times.
     */
    @Test
    void theUpcomingListShowsWhatWouldBeCancelled() {
        clientHasUpcoming(upcoming(5L, NOW.plusDays(1), null));

        List<CustomerUpcomingAppointment> list = service.upcoming(7L);

        assertEquals(1, list.size());
        assertEquals(5L, list.get(0).id());
        assertEquals(Appointment.REQUESTED, list.get(0).status());
    }

    // ================================================= text shown at sign-in

    /*
     * Checks: A customer with an active account sees no "disabled" notice.
     * How:    disabledNotice returns null for an active account and for a missing one.
     */
    @Test
    void anActiveAccountHasNoDisabledNotice() {
        assertNull(service.disabledNotice(client));
        assertNull(service.disabledNotice(null));
    }

    /*
     * Checks: A disabled customer is told which appointments were cancelled.
     * How:    One appointment gives "your upcoming appointment ... has been cancelled". Two give
     *   "appointments ... have been cancelled" joined with "and". None gives no text.
     */
    @Test
    void theDisabledNoticeNamesTheCancelledAppointments() {
        LocalDateTime first = LocalDateTime.of(2026, 11, 18, 10, 0);
        LocalDateTime second = LocalDateTime.of(2026, 11, 20, 14, 30);

        String one = CustomerAccountService.disabledNoticeText("Ava Client", List.of(first));
        String two = CustomerAccountService.disabledNoticeText("Ava Client", List.of(first, second));

        assertTrue(one.startsWith("Dear Ava Client, your access has been disabled"));
        assertTrue(one.contains("your upcoming appointment on Wednesday, November 18, 2026 at 10:00 AM has"));
        assertTrue(two.contains("appointments on Wednesday, November 18, 2026 at 10:00 AM and Friday, November 20, 2026 at 2:30 PM have"));
        assertNull(CustomerAccountService.disabledNoticeText("Ava Client", List.of()));
        assertNull(CustomerAccountService.disabledNoticeText("Ava Client", null));
    }
}
