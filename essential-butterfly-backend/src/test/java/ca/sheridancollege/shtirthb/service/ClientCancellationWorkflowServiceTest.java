package ca.sheridancollege.shtirthb.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import ca.sheridancollege.shtirthb.dto.ClientAppointmentResponse;

/*
 * Unit tests for ClientCancellationWorkflowService (UC-19).
 *
 * The cancellation is saved first. After that the Google Calendar event is removed and the administrators are e-mailed.
 * It checks that:
 *   - The calendar event is removed and the administrators are told, with the right booking details.
 *   - A calendar or e-mail problem never undoes the cancellation: the client still sees the cancelled booking.
 *   - No calendar call is made for a booking that never had an event.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ClientCancellationWorkflowServiceTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 16, 10, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 11, 16, 11, 0);

    @Mock private AppointmentService appointments;
    @Mock private GoogleCalendarService calendar;
    @Mock private AppointmentCancellationMailService mail;

    private ClientAppointmentResponse cancelled;
    private ClientCancellationWorkflowService workflow;

    @BeforeEach
    void setUp() {
        cancelled = new ClientAppointmentResponse(
                1L, "CANCELLED", START.toString(), END.toString(), "Plans changed",
                null, null, null, "2026-11-15T09:00", "CLIENT", false);

        when(calendar.deleteEvent(anyString())).thenReturn(true);
        when(mail.notifyAdmins(anyString(), anyString(), any(), any(), anyString(), anyString()))
                .thenReturn(true);

        workflow = new ClientCancellationWorkflowService(appointments, calendar, mail);
    }

    private void result(String eventId) {
        when(appointments.cancelByClient(1L, "Plans changed", "ava@mail.com"))
                .thenReturn(new AppointmentService.ClientCancelResult(
                        cancelled, eventId, "Ava Client", "ava@mail.com", "CONFIRMED"));
    }

    /*
     * Checks: The calendar event is removed and the administrators are e-mailed with the booking details.
     * How:    The fake service returns a cancelled booking with an event. The calendar deletes that event and the
     *   mail service gets the client's name and e-mail, the times, the old status and the reason.
     */
    @Test
    void removesTheEventAndTellsTheAdministrators() {
        result("event-1");

        ClientAppointmentResponse response = workflow.cancel(1L, "Plans changed", "ava@mail.com");

        verify(calendar).deleteEvent("event-1");
        verify(mail).notifyAdmins(
                "Ava Client", "ava@mail.com", START, END, "CONFIRMED", "Plans changed");
        assertEquals("CANCELLED", response.status());
    }

    /*
     * Checks: A booking that never had a calendar event makes no calendar call.
     * How:    The result has no event id (null, then blank). The calendar is never called but the administrators are still told.
     */
    @Test
    void noCalendarCallWithoutAnEvent() {
        result(null);
        workflow.cancel(1L, "Plans changed", "ava@mail.com");

        result(" ");
        workflow.cancel(1L, "Plans changed", "ava@mail.com");

        verify(calendar, never()).deleteEvent(anyString());
    }

    /*
     * Checks: A calendar failure does not undo the cancellation.
     * How:    The calendar returns false. The client still gets the cancelled booking back.
     */
    @Test
    void aCalendarFailureStillReturnsTheCancelledBooking() {
        result("event-1");
        when(calendar.deleteEvent("event-1")).thenReturn(false);

        ClientAppointmentResponse response = workflow.cancel(1L, "Plans changed", "ava@mail.com");

        assertEquals("CANCELLED", response.status());
        verify(mail).notifyAdmins(anyString(), anyString(), any(), any(), anyString(), anyString());
    }

    /*
     * Checks: An e-mail failure does not undo the cancellation.
     * How:    The mail service returns false. The client still gets the cancelled booking back.
     */
    @Test
    void anEmailFailureStillReturnsTheCancelledBooking() {
        result("event-1");
        when(mail.notifyAdmins(anyString(), anyString(), any(), any(), anyString(), anyString()))
                .thenReturn(false);

        ClientAppointmentResponse response = workflow.cancel(1L, "Plans changed", "ava@mail.com");

        assertEquals("CANCELLED", response.status());
        verify(calendar).deleteEvent("event-1");
    }
}
