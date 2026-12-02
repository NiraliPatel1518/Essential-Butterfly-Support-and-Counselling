package ca.sheridancollege.shtirthb.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.model.Appointment;
import ca.sheridancollege.shtirthb.model.ClientUser;
import ca.sheridancollege.shtirthb.repository.AppointmentFeedbackRepository;
import ca.sheridancollege.shtirthb.repository.AppointmentRepository;
import ca.sheridancollege.shtirthb.repository.ClientUserRepository;

/*
 * Unit tests for AppointmentService.cancelByClient (UC-19, customer cancels a booking).
 *
 * It checks that:
 *   - A client can cancel a requested or confirmed booking that has not started, and must give a reason.
 *   - The booking is marked as cancelled by the client and the calendar event id is handed back for removal.
 *   - A client cannot cancel someone else's booking (it looks like a missing one).
 *   - Finished, declined, cancelled or already-started bookings cannot be cancelled.
 *   - A client can cancel at most 2 bookings a day.
 *
 * "Now" is fixed to Monday 16 November 2026, 09:00. The booking in most tests starts at 10:00 the same day.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ClientCancelBookingTest {

    private static final String CLIENT_EMAIL = "ava@mail.com";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 16, 9, 0);
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 16, 10, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 11, 16, 11, 0);

    @Mock private AppointmentRepository appointments;
    @Mock private AppointmentFeedbackRepository feedbacks;
    @Mock private ClientUserRepository clients;
    @Mock private AppointmentScheduleService schedule;
    @Mock private AuditTrailService auditTrail;
    @Mock private AppointmentClock clock;

    private ClientUser client;
    private AppointmentService service;

    @BeforeEach
    void setUp() {
        client = new ClientUser("Ava Client", CLIENT_EMAIL, "password");
        ReflectionTestUtils.setField(client, "id", 7L);

        when(clock.now()).thenReturn(NOW);
        when(clients.findByEmail(CLIENT_EMAIL)).thenReturn(Optional.of(client));
        when(appointments.countClientCancellationsBetween(anyLong(), any(), any())).thenReturn(0L);
        when(appointments.saveAndFlush(any(Appointment.class)))
                .thenAnswer(call -> call.getArgument(0));

        service = new AppointmentService(
                appointments, feedbacks, clients, schedule, auditTrail, clock);
    }

    // ------------------------------------------------------------- helpers

    private Appointment booking(long id, ClientUser owner, LocalDateTime start, String status) {
        Appointment appointment = new Appointment(owner, start, start.plusHours(1), NOW.minusDays(1));
        ReflectionTestUtils.setField(appointment, "id", id);
        ReflectionTestUtils.setField(appointment, "status", status);
        ReflectionTestUtils.setField(appointment, "googleEventId", "event-" + id);
        when(appointments.findById(id)).thenReturn(Optional.of(appointment));
        return appointment;
    }

    private Appointment requested() {
        return booking(1L, client, START, Appointment.REQUESTED);
    }

    // ================================================================ success

    /*
     * Checks: A client can cancel a requested booking and it is marked as cancelled by the client.
     * How:    A requested booking that starts in an hour. After cancelling, the status is CANCELLED, the
     *   cancelled-by value is CLIENT, the reason is saved, and the response says the client can no longer cancel it.
     */
    @Test
    void aClientCanCancelARequestedBooking() {
        Appointment booking = requested();

        AppointmentService.ClientCancelResult result =
                service.cancelByClient(1L, "  I am sick  ", CLIENT_EMAIL);

        assertEquals(Appointment.CANCELLED, booking.getStatus());
        assertEquals(Appointment.BY_CLIENT, booking.getCancelledBy());
        assertEquals("I am sick", booking.getStatusReason());
        assertEquals(Appointment.REQUESTED, result.previousStatus());
        assertEquals("CLIENT", result.appointment().cancelledBy());
        assertFalse(result.appointment().canCancel());
        verify(appointments).saveAndFlush(booking);
        verify(auditTrail).actAsClient(7L);
    }

    /*
     * Checks: A confirmed booking can also be cancelled, and its calendar event id is returned for removal.
     * How:    A confirmed booking with a calendar event. The result keeps the event id and the old status CONFIRMED,
     *   plus the client's name and e-mail for the administrator e-mail.
     */
    @Test
    void aConfirmedBookingCanBeCancelledAndItsCalendarEventIsReturned() {
        booking(2L, client, START, Appointment.CONFIRMED);

        AppointmentService.ClientCancelResult result =
                service.cancelByClient(2L, "Plans changed", CLIENT_EMAIL);

        assertEquals("event-2", result.removedEventId());
        assertEquals(Appointment.CONFIRMED, result.previousStatus());
        assertEquals("Ava Client", result.clientName());
        assertEquals(CLIENT_EMAIL, result.clientEmail());
    }

    /*
     * Checks: The cancelled booking loses its calendar event and meeting link.
     * How:    Cancel a confirmed booking and check the stored googleEventId is gone.
     */
    @Test
    void theCancelledBookingForgetsItsCalendarEvent() {
        Appointment booking = booking(2L, client, START, Appointment.CONFIRMED);

        service.cancelByClient(2L, "Plans changed", CLIENT_EMAIL);

        assertNull(booking.getGoogleEventId());
    }

    /*
     * Checks: Cancelling takes the same lock as a new booking.
     * How:    Cancel a booking and verify lockForBooking was called, so the daily limit is counted safely.
     */
    @Test
    void cancellingTakesTheBookingLock() {
        requested();

        service.cancelByClient(1L, "Plans changed", CLIENT_EMAIL);

        verify(schedule).lockForBooking();
    }

    // ============================================================= validation

    /*
     * Checks: A reason is required.
     * How:    Cancel with null, an empty text and spaces only. Each gives a validation error and nothing is saved.
     */
    @Test
    void aReasonIsRequired() {
        requested();

        assertThrows(AppExceptions.ValidationException.class,
                () -> service.cancelByClient(1L, null, CLIENT_EMAIL));
        assertThrows(AppExceptions.ValidationException.class,
                () -> service.cancelByClient(1L, "", CLIENT_EMAIL));
        assertThrows(AppExceptions.ValidationException.class,
                () -> service.cancelByClient(1L, "   ", CLIENT_EMAIL));

        verify(appointments, never()).saveAndFlush(any(Appointment.class));
    }

    /*
     * Checks: A reason longer than 500 characters is refused.
     * How:    Send 501 characters. A validation error comes back.
     */
    @Test
    void aTooLongReasonIsRefused() {
        requested();

        assertThrows(AppExceptions.ValidationException.class,
                () -> service.cancelByClient(1L, "x".repeat(501), CLIENT_EMAIL));
    }

    // ============================================================== ownership

    /*
     * Checks: A client cannot cancel someone else's booking.
     * How:    The booking belongs to another client (id 8). The answer is "not found", exactly like a missing booking,
     *   and the booking is unchanged.
     */
    @Test
    void anotherClientsBookingLooksMissing() {
        ClientUser other = new ClientUser("Ben Client", "ben@mail.com", "password");
        ReflectionTestUtils.setField(other, "id", 8L);
        Appointment booking = booking(3L, other, START, Appointment.REQUESTED);

        assertThrows(AppExceptions.ResourceNotFoundException.class,
                () -> service.cancelByClient(3L, "Plans changed", CLIENT_EMAIL));

        assertEquals(Appointment.REQUESTED, booking.getStatus());
        verify(appointments, never()).saveAndFlush(any(Appointment.class));
    }

    /*
     * Checks: A booking that does not exist, or an unknown client, gives "not found".
     * How:    Ask for booking 404 and for an e-mail that has no account.
     */
    @Test
    void missingBookingsAndMissingAccountsAreNotFound() {
        when(appointments.findById(404L)).thenReturn(Optional.empty());
        requested();

        assertThrows(AppExceptions.ResourceNotFoundException.class,
                () -> service.cancelByClient(404L, "Plans changed", CLIENT_EMAIL));
        assertThrows(AppExceptions.ResourceNotFoundException.class,
                () -> service.cancelByClient(1L, "Plans changed", "nobody@mail.com"));
    }

    // =========================================================== business rules

    /*
     * Checks: Only requested or confirmed bookings can be cancelled.
     * How:    Declined, cancelled and completed bookings each give a business-rule error and stay as they were.
     */
    @Test
    void finishedOrDeclinedBookingsCannotBeCancelled() {
        for (String status : new String[] {
                Appointment.DECLINED, Appointment.CANCELLED, Appointment.COMPLETED}) {

            Appointment booking = booking(10L, client, START, status);

            assertThrows(AppExceptions.BusinessRuleException.class,
                    () -> service.cancelByClient(10L, "Plans changed", CLIENT_EMAIL));
            assertEquals(status, booking.getStatus());
        }
    }

    /*
     * Checks: A booking that has already started cannot be cancelled.
     * How:    One started an hour ago, and one that starts exactly now. Both give a business-rule error.
     */
    @Test
    void aBookingThatHasStartedCannotBeCancelled() {
        booking(4L, client, NOW.minusHours(1), Appointment.CONFIRMED);
        booking(5L, client, NOW, Appointment.CONFIRMED);

        assertThrows(AppExceptions.BusinessRuleException.class,
                () -> service.cancelByClient(4L, "Plans changed", CLIENT_EMAIL));
        assertThrows(AppExceptions.BusinessRuleException.class,
                () -> service.cancelByClient(5L, "Plans changed", CLIENT_EMAIL));
    }

    // ============================================================ daily limit

    /*
     * Checks: A client can cancel 2 bookings a day, but not a third.
     * How:    The fake database says the client already cancelled 1 today (allowed), then 2 (refused).
     *   The refused booking stays as it was and nothing is saved.
     */
    @Test
    void aClientCanCancelTwoBookingsADayButNotThree() {
        Appointment booking = requested();

        when(appointments.countClientCancellationsBetween(anyLong(), any(), any())).thenReturn(1L);
        service.cancelByClient(1L, "Plans changed", CLIENT_EMAIL);
        assertEquals(Appointment.CANCELLED, booking.getStatus());

        Appointment third = booking(6L, client, START.plusHours(3), Appointment.REQUESTED);
        when(appointments.countClientCancellationsBetween(anyLong(), any(), any())).thenReturn(2L);

        AppExceptions.BusinessRuleException error = assertThrows(
                AppExceptions.BusinessRuleException.class,
                () -> service.cancelByClient(6L, "Plans changed", CLIENT_EMAIL));

        assertTrue(error.getMessage().contains("up to 2 bookings per day"));
        assertEquals(Appointment.REQUESTED, third.getStatus());
    }

    /*
     * Checks: The daily count covers the clinic day that contains "now".
     * How:    Cancel once and capture the dates passed to the count: from midnight today to midnight tomorrow.
     */
    @Test
    void theDailyCountCoversTheWholeDay() {
        requested();

        service.cancelByClient(1L, "Plans changed", CLIENT_EMAIL);

        verify(appointments).countClientCancellationsBetween(
                7L, LocalDateTime.of(2026, 11, 16, 0, 0), LocalDateTime.of(2026, 11, 17, 0, 0));
    }
}
