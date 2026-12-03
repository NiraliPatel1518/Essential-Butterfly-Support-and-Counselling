package ca.sheridancollege.shtirthb.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

import ca.sheridancollege.shtirthb.dto.AppointmentReasonRequest;
import ca.sheridancollege.shtirthb.dto.ClientAppointmentResponse;
import ca.sheridancollege.shtirthb.service.AppointmentScheduleService;
import ca.sheridancollege.shtirthb.service.AppointmentService;
import ca.sheridancollege.shtirthb.service.AppointmentWorkflowService;
import ca.sheridancollege.shtirthb.service.ClientCancellationWorkflowService;

/*
 * Unit tests for the UC-19 endpoints: the client cancel in AppointmentController and the
 * cancellation badge list in AdminAppointmentController.
 */
@ExtendWith(MockitoExtension.class)
class ClientCancelControllerTest {

    @Mock AppointmentScheduleService schedule;
    @Mock AppointmentService appointments;
    @Mock AppointmentWorkflowService adminWorkflow;
    @Mock ClientCancellationWorkflowService cancellations;
    @Mock Authentication authentication;

    /*
     * Checks: The client cancel passes the booking id, the reason and the client's email on.
     * How:    The fake Authentication gives client@example.com. The cancel workflow is verified
     *   with the same values, and the answer is 200.
     */
    @Test void cancelPassesTheBookingTheReasonAndTheClientOn() {
        var controller = new AppointmentController(schedule, appointments, cancellations);
        ClientAppointmentResponse expected = mock(ClientAppointmentResponse.class);
        when(authentication.getName()).thenReturn("client@example.com");
        when(cancellations.cancel(5L, "I am sick", "client@example.com")).thenReturn(expected);

        var response = controller.cancel(5L, new AppointmentReasonRequest("I am sick"), authentication);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(expected, response.getBody());
        verify(cancellations).cancel(5L, "I am sick", "client@example.com");
    }

    /*
     * Checks: A missing request body is sent on as an empty reason, so the service can refuse it.
     * How:    The request is null. The workflow is called with a null reason.
     */
    @Test void cancelWithoutABodyPassesANullReason() {
        var controller = new AppointmentController(schedule, appointments, cancellations);
        ClientAppointmentResponse expected = mock(ClientAppointmentResponse.class);
        when(authentication.getName()).thenReturn("client@example.com");
        when(cancellations.cancel(5L, null, "client@example.com")).thenReturn(expected);

        controller.cancel(5L, null, authentication);

        verify(cancellations).cancel(5L, null, "client@example.com");
    }

    /*
     * Checks: A refusal from the service, such as the daily limit, is passed on.
     * How:    The workflow throws IllegalStateException. The controller throws it with the same
     *   message.
     */
    @Test void cancelPassesServiceErrorsOn() {
        var controller = new AppointmentController(schedule, appointments, cancellations);
        when(authentication.getName()).thenReturn("client@example.com");
        when(cancellations.cancel(5L, "Busy", "client@example.com"))
                .thenThrow(new IllegalStateException("You can cancel at most 2 bookings a day."));

        var thrown = assertThrows(IllegalStateException.class,
                () -> controller.cancel(5L, new AppointmentReasonRequest("Busy"), authentication));

        assertEquals("You can cancel at most 2 bookings a day.", thrown.getMessage());
    }

    /*
     * Checks: The admin dashboard gets the ids of the newest client cancellations.
     * How:    The fake service returns ids 4 and 9. The admin controller returns the same list
     *   with status 200.
     */
    @Test void adminGetsTheIdsOfTheNewestClientCancellations() {
        var controller = new AdminAppointmentController(schedule, appointments, adminWorkflow);
        when(appointments.clientCancellationIds()).thenReturn(List.of(4L, 9L));

        var response = controller.clientCancellations();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(List.of(4L, 9L), response.getBody());
    }
}
