package ca.sheridancollege.shtirthb.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ca.sheridancollege.shtirthb.dto.CustomerAccountResponse;
import ca.sheridancollege.shtirthb.dto.CustomerUpcomingAppointment;
import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.model.Appointment;
import ca.sheridancollege.shtirthb.model.ClientUser;
import ca.sheridancollege.shtirthb.repository.AppointmentRepository;
import ca.sheridancollege.shtirthb.repository.ClientUserRepository;

/*
 * UC-18 Administrator manages customer accounts: list, disable, enable,
 * delete. Everything here is one database transaction per call. E-mail and
 * Google Calendar happen afterwards in CustomerAccountWorkflowService, so a
 * slow or failing outside service can never leave a half-changed account.
 *
 * Disabling or deleting cancels the customer's upcoming (requested or
 * confirmed) appointments, which frees their slots on the public website
 * (subject to the "hide before start" setting, as for any free slot).
 *
 * Every change takes the same database lock as a new booking
 * (AppointmentScheduleService.lockForBooking), so a customer can never book
 * a slot while their account is being disabled or deleted.
 */
@Service
public class CustomerAccountService {

    // Stored as the cancellation reason. Never contains the customer's name:
    // appointments are kept for ever, even after the account is deleted.
    public static final String DISABLED_REASON =
            "Your access has been disabled, so this appointment has been "
            + "cancelled. Please contact us.";

    public static final String DELETED_REASON =
            "The client account was deleted, so this appointment has been "
            + "cancelled.";

    static final String ACTIVE = "ACTIVE";
    static final String DISABLED = "DISABLED";

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern(
                    "EEEE, MMMM d, yyyy 'at' h:mm a", Locale.ENGLISH);

    private final ClientUserRepository clients;
    private final AppointmentRepository appointments;
    private final AppointmentScheduleService schedule;
    private final AuditTrailService auditTrail;
    private final AppointmentClock clock;

    public CustomerAccountService(
            ClientUserRepository clients,
            AppointmentRepository appointments,
            AppointmentScheduleService schedule,
            AuditTrailService auditTrail,
            AppointmentClock clock) {

        this.clients = clients;
        this.appointments = appointments;
        this.schedule = schedule;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- read

    @Transactional(readOnly = true)
    public List<CustomerAccountResponse> list() {

        return clients.findAllForAdmin().stream()
                .map(this::toResponse)
                .toList();
    }

    // What disabling or deleting this account would cancel.
    @Transactional(readOnly = true)
    public List<CustomerUpcomingAppointment> upcoming(Long id) {

        ClientUser client = find(id);

        return appointments.findUpcomingForClient(client.getId(), clock.now())
                .stream()
                .map(a -> new CustomerUpcomingAppointment(
                        a.getId(),
                        a.getStatus(),
                        a.getStartsAt().toString(),
                        a.getEndsAt().toString()))
                .toList();
    }

    // -------------------------------------------------------------- change

    @Transactional
    public DisableResult disable(
            Long id,
            List<Long> agreedAppointmentIds,
            String adminEmail) {

        schedule.lockForBooking();

        ClientUser client = find(id);

        if (client.isDisabled()) {
            throw new AppExceptions.BusinessRuleException(
                    "This account is already disabled.");
        }

        LocalDateTime now = clock.now();

        List<Appointment> upcoming =
                appointments.findUpcomingForClient(client.getId(), now);

        requireAgreed(upcoming, agreedAppointmentIds);

        auditTrail.actAs(adminEmail);

        List<String> eventIds = cancelAll(upcoming, DISABLED_REASON, now);

        client.disable(now);
        clients.saveAndFlush(client);

        return new DisableResult(
                toResponse(client),
                client.getFullName(),
                client.getEmail(),
                upcoming.stream().map(Appointment::getStartsAt).toList(),
                eventIds);
    }

    @Transactional
    public CustomerAccountResponse enable(Long id, String adminEmail) {

        schedule.lockForBooking();

        ClientUser client = find(id);

        if (!client.isDisabled()) {
            throw new AppExceptions.BusinessRuleException(
                    "This account is already active.");
        }

        auditTrail.actAs(adminEmail);

        // Appointments cancelled while it was disabled are not restored.
        client.enable(clock.now());
        clients.saveAndFlush(client);

        return toResponse(client);
    }

    /*
     * Permanently removes the account. The database removes its e-mail
     * addresses, phone verification and reset tokens, and keeps its intake
     * forms, contact messages, testimonials and appointments without the link
     * to the account (existing foreign keys).
     */
    @Transactional
    public DeleteResult delete(
            Long id,
            List<Long> agreedAppointmentIds,
            String adminEmail) {

        schedule.lockForBooking();

        ClientUser client = find(id);
        LocalDateTime now = clock.now();

        List<Appointment> upcoming =
                appointments.findUpcomingForClient(client.getId(), now);

        requireAgreed(upcoming, agreedAppointmentIds);

        auditTrail.actAs(adminEmail);

        List<String> eventIds = cancelAll(upcoming, DELETED_REASON, now);

        /*
         * Hibernate 7 refuses to delete an account that a loaded appointment
         * still points to (TransientObjectException, which was a 500). So
         * every appointment of this customer is unlinked first, the same as
         * the database's ON DELETE SET NULL would do.
         */
        List<Appointment> history = appointments.findAllForClient(client.getId());

        if (!history.isEmpty()) {
            history.forEach(Appointment::unlinkClient);
            appointments.saveAllAndFlush(history);
        }

        clients.delete(client);
        clients.flush();

        return new DeleteResult(eventIds);
    }

    // For the "Notify customer" e-mail: who to write to, if it is still due.
    @Transactional(readOnly = true)
    public EnableNotice requireEnableNoticeDue(Long id) {

        ClientUser client = find(id);

        if (client.isDisabled()) {
            throw new AppExceptions.BusinessRuleException(
                    "Enable the account before notifying the customer.");
        }

        if (!client.isEnableNoticeDue()) {
            throw new AppExceptions.BusinessRuleException(
                    "This customer has already been notified.");
        }

        return new EnableNotice(client.getFullName(), client.getEmail());
    }

    // After the e-mail went out: the "Notify customer" button disappears.
    @Transactional
    public CustomerAccountResponse markEnableNoticeSent(
            Long id,
            String adminEmail) {

        schedule.lockForBooking();

        ClientUser client = find(id);

        if (client.isEnableNoticeDue()) {

            auditTrail.actAs(adminEmail);

            client.markEnableNoticeSent();
            clients.saveAndFlush(client);
        }

        return toResponse(client);
    }

    // --------------------------------------------------------------- login

    /*
     * The text a disabled customer sees when they try to sign in: which
     * appointments were cancelled when the account was disabled. null when
     * none were.
     */
    @Transactional(readOnly = true)
    public String disabledNotice(ClientUser client) {

        if (client == null || !client.isDisabled()) {
            return null;
        }

        List<LocalDateTime> cancelled = appointments
                .findCancelledForClientSince(
                        client.getId(), DISABLED_REASON, client.getDisabledAt())
                .stream()
                .map(Appointment::getStartsAt)
                .toList();

        return disabledNoticeText(client.getFullName(), cancelled);
    }

    // Shared by the login popup and the e-mail, so both say the same thing.
    public static String disabledNoticeText(
            String fullName,
            List<LocalDateTime> cancelledStarts) {

        if (cancelledStarts == null || cancelledStarts.isEmpty()) {
            return null;
        }

        List<String> times = cancelledStarts.stream()
                .map(WHEN::format)
                .toList();

        String list = times.size() == 1
                ? times.get(0)
                : String.join(", ", times.subList(0, times.size() - 1))
                        + " and " + times.get(times.size() - 1);

        String which = times.size() == 1
                ? "your upcoming appointment on " + list + " has"
                : "your upcoming appointments on " + list + " have";

        return "Dear " + fullName + ", your access has been disabled and "
                + which + " been cancelled.";
    }

    // ------------------------------------------------------------- helpers

    public record DisableResult(
            CustomerAccountResponse customer,
            String fullName,
            String email,
            List<LocalDateTime> cancelledStarts,
            List<String> removedEventIds) {
    }

    public record DeleteResult(List<String> removedEventIds) {
    }

    public record EnableNotice(String fullName, String email) {
    }

    private ClientUser find(Long id) {

        return clients.findById(id)
                .orElseThrow(() ->
                        new AppExceptions.ResourceNotFoundException(
                                "Customer account"));
    }

    /*
     * The administrator must have seen exactly the appointments that will be
     * cancelled. If one was added or ended meanwhile, nothing is changed.
     */
    private void requireAgreed(
            List<Appointment> upcoming,
            List<Long> agreedIds) {

        Set<Long> current = new HashSet<>();
        upcoming.forEach(a -> current.add(a.getId()));

        Set<Long> agreed = new HashSet<>();

        if (agreedIds != null) {
            agreedIds.stream().filter(Objects::nonNull).forEach(agreed::add);
        }

        if (!current.equals(agreed)) {
            throw new AppExceptions.ConflictException(
                    "This customer's upcoming appointments have changed. "
                    + "Nothing was changed. Please review them and try again.");
        }
    }

    // Cancels each one; returns the Google Calendar events to remove.
    private List<String> cancelAll(
            List<Appointment> upcoming,
            String reason,
            LocalDateTime now) {

        List<String> eventIds = upcoming.stream()
                .map(Appointment::getGoogleEventId)
                .filter(eventId -> eventId != null && !eventId.isBlank())
                .toList();

        if (!upcoming.isEmpty()) {
            upcoming.forEach(a -> a.cancel(reason, now));
            appointments.saveAllAndFlush(upcoming);
        }

        return eventIds;
    }

    private CustomerAccountResponse toResponse(ClientUser client) {

        return new CustomerAccountResponse(
                client.getId(),
                client.getFullName(),
                client.getEmail(),
                client.getCreatedAt().toString(),
                client.isDisabled() ? DISABLED : ACTIVE,
                client.isEmailVerified(),
                client.isEnableNoticeDue(),
                client.getDisabledAt() == null
                        ? null
                        : client.getDisabledAt().toString());
    }
}
