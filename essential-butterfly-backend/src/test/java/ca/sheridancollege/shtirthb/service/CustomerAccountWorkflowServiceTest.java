package ca.sheridancollege.shtirthb.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import ca.sheridancollege.shtirthb.dto.CustomerAccountResponse;
import ca.sheridancollege.shtirthb.dto.CustomerActionResponse;
import ca.sheridancollege.shtirthb.exception.AppExceptions;

/*
 * Unit tests for CustomerAccountWorkflowService (UC-18).
 *
 * The account change is saved first. After that the e-mail and the Google Calendar clean-up happen.
 * It checks that:
 *   - The calendar events of cancelled appointments are removed, and the e-mail is sent only when something was cancelled.
 *   - A failed e-mail or calendar step never undoes the change: the administrator just gets a plain warning.
 *   - "Notify customer" only marks the notice as sent after the e-mail really went out.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerAccountWorkflowServiceTest {

    private static final String ADMIN = "admin@mail.com";
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 18, 10, 0);

    @Mock private CustomerAccountService accounts;
    @Mock private CustomerAccountMailService mail;
    @Mock private GoogleCalendarService calendar;

    private CustomerAccountResponse customer;
    private CustomerAccountWorkflowService workflow;

    @BeforeEach
    void setUp() {
        customer = new CustomerAccountResponse(
                7L, "Ava Client", "ava@mail.com", "2026-11-01T09:00", "DISABLED", true, false, "2026-11-16T09:00");

        when(calendar.deleteEvent(anyString())).thenReturn(true);
        when(mail.sendAccessDisabled(anyString(), anyString(), anyList())).thenReturn(true);
        when(mail.sendAccountEnabled(anyString(), anyString())).thenReturn(true);

        workflow = new CustomerAccountWorkflowService(accounts, mail, calendar);
    }

    private CustomerAccountService.DisableResult disabled(List<LocalDateTime> starts, List<String> events) {
        return new CustomerAccountService.DisableResult(
                customer, "Ava Client", "ava@mail.com", starts, events);
    }

    /*
     * Checks: Disabling removes the calendar events and e-mails the customer, with no warning when all goes well.
     * How:    The fake service reports one cancelled appointment with an event. Calendar and mail both succeed.
     */
    @Test
    void disablingRemovesEventsAndEmailsTheCustomer() {
        when(accounts.disable(7L, List.of(1L), ADMIN))
                .thenReturn(disabled(List.of(START), List.of("event-1")));

        CustomerActionResponse response = workflow.disable(7L, List.of(1L), ADMIN);

        verify(calendar).deleteEvent("event-1");
        verify(mail).sendAccessDisabled("Ava Client", "ava@mail.com", List.of(START));
        assertNull(response.warning());
        assertEquals("DISABLED", response.customer().status());
    }

    /*
     * Checks: No e-mail is sent when no appointment was cancelled.
     * How:    The fake service reports an empty list. The mail service is never called.
     */
    @Test
    void noEmailIsSentWhenNothingWasCancelled() {
        when(accounts.disable(7L, List.of(), ADMIN))
                .thenReturn(disabled(List.of(), List.of()));

        CustomerActionResponse response = workflow.disable(7L, List.of(), ADMIN);

        verify(mail, never()).sendAccessDisabled(anyString(), anyString(), anyList());
        assertNull(response.warning());
    }

    /*
     * Checks: A failed e-mail does not undo the disable; the administrator gets a warning.
     * How:    The mail service returns false. The response still has the disabled account and a non-empty warning.
     */
    @Test
    void aFailedEmailGivesAWarningButKeepsTheChange() {
        when(accounts.disable(7L, List.of(1L), ADMIN))
                .thenReturn(disabled(List.of(START), List.of()));
        when(mail.sendAccessDisabled(anyString(), anyString(), anyList())).thenReturn(false);

        CustomerActionResponse response = workflow.disable(7L, List.of(1L), ADMIN);

        assertNotNull(response.warning());
        assertEquals(CustomerAccountWorkflowService.DISABLE_EMAIL_FAILED, response.warning());
        assertEquals("DISABLED", response.customer().status());
    }

    /*
     * Checks: A failed calendar clean-up gives a warning, and the other events are still tried.
     * How:    Two events; the first fails. Both are attempted and the warning tells the administrator to delete it by hand.
     */
    @Test
    void aFailedCalendarRemovalGivesAWarningAndKeepsGoing() {
        when(accounts.disable(7L, List.of(1L, 2L), ADMIN))
                .thenReturn(disabled(List.of(START, START.plusDays(1)), List.of("event-1", "event-2")));
        when(calendar.deleteEvent("event-1")).thenReturn(false);

        CustomerActionResponse response = workflow.disable(7L, List.of(1L, 2L), ADMIN);

        verify(calendar).deleteEvent("event-1");
        verify(calendar).deleteEvent("event-2");
        assertTrue(response.warning().contains(CustomerAccountWorkflowService.CALENDAR_REMOVE_FAILED));
    }

    /*
     * Checks: Deleting removes the calendar events and returns no customer.
     * How:    The fake service reports one event. The response has no customer (the account is gone) and no warning.
     */
    @Test
    void deletingRemovesEventsAndReturnsNoCustomer() {
        when(accounts.delete(7L, List.of(1L), ADMIN))
                .thenReturn(new CustomerAccountService.DeleteResult(List.of("event-1")));

        CustomerActionResponse response = workflow.delete(7L, List.of(1L), ADMIN);

        verify(calendar).deleteEvent("event-1");
        assertNull(response.customer());
        assertNull(response.warning());
    }

    /*
     * Checks: "Notify customer" sends the e-mail first, then marks the notice as sent.
     * How:    The notice is due and the mail succeeds. markEnableNoticeSent is called and its result is returned.
     */
    @Test
    void notifyingSendsTheEmailThenMarksTheNoticeSent() {
        CustomerAccountResponse updated = new CustomerAccountResponse(
                7L, "Ava Client", "ava@mail.com", "2026-11-01T09:00", "ACTIVE", true, false, null);
        when(accounts.requireEnableNoticeDue(7L))
                .thenReturn(new CustomerAccountService.EnableNotice("Ava Client", "ava@mail.com"));
        when(accounts.markEnableNoticeSent(7L, ADMIN)).thenReturn(updated);

        CustomerActionResponse response = workflow.notifyEnabled(7L, ADMIN);

        verify(mail).sendAccountEnabled("Ava Client", "ava@mail.com");
        verify(accounts).markEnableNoticeSent(7L, ADMIN);
        assertEquals("ACTIVE", response.customer().status());
    }

    /*
     * Checks: If the "account enabled" e-mail fails, nothing is marked as sent so the button can be tried again.
     * How:    The mail service returns false. A service-unavailable error comes back and markEnableNoticeSent is never called.
     */
    @Test
    void aFailedNotifyEmailKeepsTheButton() {
        when(accounts.requireEnableNoticeDue(7L))
                .thenReturn(new CustomerAccountService.EnableNotice("Ava Client", "ava@mail.com"));
        when(mail.sendAccountEnabled(anyString(), anyString())).thenReturn(false);

        assertThrows(AppExceptions.ServiceUnavailableException.class,
                () -> workflow.notifyEnabled(7L, ADMIN));

        verify(accounts, never()).markEnableNoticeSent(any(), anyString());
    }
}
