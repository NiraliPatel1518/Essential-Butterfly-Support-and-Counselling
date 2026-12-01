package ca.sheridancollege.shtirthb.service;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import ca.sheridancollege.shtirthb.dto.ClientAppointmentResponse;

/*
 * UC-19: the steps after a customer's cancellation has been saved: remove the
 * Google Calendar event and e-mail the administrators. Deliberately not
 * transactional, like AppointmentWorkflowService: the cancellation is
 * committed first and stays saved even if the calendar or the mail server is
 * down. Those problems are logged; the customer always sees their booking as
 * cancelled, and the administrator always sees it in the admin portal.
 */
@Service
public class ClientCancellationWorkflowService {

    private static final Logger log =
            LoggerFactory.getLogger(ClientCancellationWorkflowService.class);

    private final AppointmentService appointments;
    private final GoogleCalendarService calendar;
    private final AppointmentCancellationMailService mail;

    public ClientCancellationWorkflowService(
            AppointmentService appointments,
            GoogleCalendarService calendar,
            AppointmentCancellationMailService mail) {

        this.appointments = appointments;
        this.calendar = calendar;
        this.mail = mail;
    }

    public ClientAppointmentResponse cancel(
            Long id,
            String reason,
            String clientEmail) {

        AppointmentService.ClientCancelResult result =
                appointments.cancelByClient(id, reason, clientEmail);

        String eventId = result.removedEventId();

        if (eventId != null && !eventId.isBlank()
                && !calendar.deleteEvent(eventId)) {

            log.warn("Appointment {} was cancelled by the client, but its "
                    + "Google Calendar event could not be removed.", id);
        }

        ClientAppointmentResponse cancelled = result.appointment();

        boolean sent = mail.notifyAdmins(
                result.clientName(),
                result.clientEmail(),
                LocalDateTime.parse(cancelled.startsAt()),
                LocalDateTime.parse(cancelled.endsAt()),
                result.previousStatus(),
                cancelled.statusReason());

        if (!sent) {
            log.warn("Appointment {} was cancelled by the client, but the "
                    + "administrators could not be e-mailed.", id);
        }

        return cancelled;
    }
}
