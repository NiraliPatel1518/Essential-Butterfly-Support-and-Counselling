package ca.sheridancollege.shtirthb.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import ca.sheridancollege.shtirthb.dto.CustomerAccountResponse;
import ca.sheridancollege.shtirthb.dto.CustomerActionResponse;
import ca.sheridancollege.shtirthb.exception.AppExceptions;

/*
 * The customer-account actions that touch an outside service after the
 * database change has been saved (e-mail, Google Calendar). Deliberately not
 * transactional, exactly like AppointmentWorkflowService: the account change
 * is committed first and stays saved even if the mail server or the calendar
 * is down. The administrator is told in plain words when a follow-up step
 * did not work.
 */
@Service
public class CustomerAccountWorkflowService {

    static final String DISABLE_EMAIL_FAILED =
            "The account is disabled, but the email telling the customer about "
            + "the cancelled appointment could not be sent.";

    static final String CALENDAR_REMOVE_FAILED =
            "A cancelled appointment could not be removed from Google Calendar. "
            + "Please delete it in Google Calendar.";

    static final String NOTIFY_FAILED =
            "The email could not be sent. Please try again later.";

    private final CustomerAccountService accounts;
    private final CustomerAccountMailService mail;
    private final GoogleCalendarService calendar;

    public CustomerAccountWorkflowService(
            CustomerAccountService accounts,
            CustomerAccountMailService mail,
            GoogleCalendarService calendar) {

        this.accounts = accounts;
        this.mail = mail;
        this.calendar = calendar;
    }

    public CustomerActionResponse disable(
            Long id,
            List<Long> agreedAppointmentIds,
            String adminEmail) {

        CustomerAccountService.DisableResult result =
                accounts.disable(id, agreedAppointmentIds, adminEmail);

        List<String> warnings = new ArrayList<>();

        removeEvents(result.removedEventIds(), warnings);

        // No cancelled appointment = no e-mail (the customer sees the
        // "contact the administrator" popup when they try to sign in).
        if (!result.cancelledStarts().isEmpty()
                && !mail.sendAccessDisabled(
                        result.fullName(),
                        result.email(),
                        result.cancelledStarts())) {

            warnings.add(DISABLE_EMAIL_FAILED);
        }

        return new CustomerActionResponse(result.customer(), join(warnings));
    }

    public CustomerActionResponse delete(
            Long id,
            List<Long> agreedAppointmentIds,
            String adminEmail) {

        CustomerAccountService.DeleteResult result =
                accounts.delete(id, agreedAppointmentIds, adminEmail);

        List<String> warnings = new ArrayList<>();

        removeEvents(result.removedEventIds(), warnings);

        return new CustomerActionResponse(null, join(warnings));
    }

    /*
     * "Notify customer": the e-mail is sent first; only when it went out is
     * the button removed. If it fails, nothing changes and it can be tried
     * again.
     */
    public CustomerActionResponse notifyEnabled(Long id, String adminEmail) {

        CustomerAccountService.EnableNotice notice =
                accounts.requireEnableNoticeDue(id);

        if (!mail.sendAccountEnabled(notice.fullName(), notice.email())) {
            throw new AppExceptions.ServiceUnavailableException(NOTIFY_FAILED);
        }

        CustomerAccountResponse updated =
                accounts.markEnableNoticeSent(id, adminEmail);

        return new CustomerActionResponse(updated, null);
    }

    // ------------------------------------------------------------- helpers

    private void removeEvents(List<String> eventIds, List<String> warnings) {

        boolean failed = false;

        for (String eventId : eventIds) {
            if (!calendar.deleteEvent(eventId)) {
                failed = true;
            }
        }

        if (failed) {
            warnings.add(CALENDAR_REMOVE_FAILED);
        }
    }

    private String join(List<String> warnings) {
        return warnings.isEmpty() ? null : String.join(" ", warnings);
    }
}
