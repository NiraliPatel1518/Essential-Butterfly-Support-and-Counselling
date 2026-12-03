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

import ca.sheridancollege.shtirthb.dto.CustomerAccountActionRequest;
import ca.sheridancollege.shtirthb.dto.CustomerAccountResponse;
import ca.sheridancollege.shtirthb.dto.CustomerActionResponse;
import ca.sheridancollege.shtirthb.dto.CustomerUpcomingAppointment;
import ca.sheridancollege.shtirthb.service.CustomerAccountService;
import ca.sheridancollege.shtirthb.service.CustomerAccountWorkflowService;

/*
 * Unit tests for AdminCustomerController (UC-18).
 * The controller only passes the request on to the services, so these tests check
 * that the right service is called with the right values and that the answer is 200.
 */
@ExtendWith(MockitoExtension.class)
class AdminCustomerControllerTest {

    @Mock CustomerAccountService accounts;
    @Mock CustomerAccountWorkflowService workflow;
    @Mock Authentication authentication;
    @InjectMocks AdminCustomerController controller;

    /*
     * Checks: The customer list is returned with status 200.
     * How:    The fake service returns one customer. The controller returns the same list.
     */
    @Test void listReturnsTheCustomersWithOkStatus() {
        List<CustomerAccountResponse> customers = List.of(mock(CustomerAccountResponse.class));
        when(accounts.list()).thenReturn(customers);

        var response = controller.list();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(customers, response.getBody());
    }

    /*
     * Checks: An empty list is returned when there are no customers.
     * How:    The fake service returns an empty list. The controller's body is empty.
     */
    @Test void listReturnsAnEmptyListWhenThereAreNoCustomers() {
        when(accounts.list()).thenReturn(List.of());

        assertTrue(controller.list().getBody().isEmpty());
    }

    /*
     * Checks: The upcoming appointments of one customer are returned.
     * How:    The service is asked for customer 7. The controller returns its answer.
     */
    @Test void upcomingReturnsTheAppointmentsOfThatCustomer() {
        List<CustomerUpcomingAppointment> upcoming =
                List.of(new CustomerUpcomingAppointment(11L, "CONFIRMED", "2026-12-10T10:00", "2026-12-10T11:00"));
        when(accounts.upcoming(7L)).thenReturn(upcoming);

        var response = controller.upcoming(7L);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(upcoming, response.getBody());
        verify(accounts).upcoming(7L);
    }

    /*
     * Checks: Disable passes the chosen appointment ids and the admin's email on.
     * How:    The fake Authentication gives admin@example.com. The workflow is verified with the
     *   same ids.
     */
    @Test void disablePassesTheAppointmentIdsAndTheAdminOn() {
        CustomerActionResponse expected = mock(CustomerActionResponse.class);
        when(authentication.getName()).thenReturn("admin@example.com");
        when(workflow.disable(7L, List.of(11L, 12L), "admin@example.com")).thenReturn(expected);

        var response = controller.disable(7L, new CustomerAccountActionRequest(List.of(11L, 12L)), authentication);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(expected, response.getBody());
        verify(workflow).disable(7L, List.of(11L, 12L), "admin@example.com");
    }

    /*
     * Checks: Disable works without a request body.
     * How:    The request is null. The workflow is called with an empty list of ids.
     */
    @Test void disableWithoutABodyCancelsNoAppointments() {
        CustomerActionResponse expected = mock(CustomerActionResponse.class);
        when(authentication.getName()).thenReturn("admin@example.com");
        when(workflow.disable(7L, List.of(), "admin@example.com")).thenReturn(expected);

        var response = controller.disable(7L, null, authentication);

        assertSame(expected, response.getBody());
        verify(workflow).disable(7L, List.of(), "admin@example.com");
    }

    /*
     * Checks: Enable returns the customer with no warning.
     * How:    The service returns the enabled customer. The response holds it and a null warning.
     */
    @Test void enableReturnsTheCustomerWithNoWarning() {
        CustomerAccountResponse customer = mock(CustomerAccountResponse.class);
        when(authentication.getName()).thenReturn("admin@example.com");
        when(accounts.enable(7L, "admin@example.com")).thenReturn(customer);

        var response = controller.enable(7L, authentication);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(customer, response.getBody().customer());
        assertNull(response.getBody().warning());
        verifyNoInteractions(workflow);
    }

    /*
     * Checks: "Notify customer" calls the workflow with the admin's email.
     * How:    The workflow is verified for customer 7 and admin@example.com.
     */
    @Test void notifyEnabledUsesTheWorkflow() {
        CustomerActionResponse expected = mock(CustomerActionResponse.class);
        when(authentication.getName()).thenReturn("admin@example.com");
        when(workflow.notifyEnabled(7L, "admin@example.com")).thenReturn(expected);

        var response = controller.notifyEnabled(7L, authentication);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(expected, response.getBody());
        verify(workflow).notifyEnabled(7L, "admin@example.com");
    }

    /*
     * Checks: Delete passes the chosen appointment ids and the admin's email on.
     * How:    The workflow is verified with the same ids.
     */
    @Test void deletePassesTheAppointmentIdsAndTheAdminOn() {
        CustomerActionResponse expected = mock(CustomerActionResponse.class);
        when(authentication.getName()).thenReturn("admin@example.com");
        when(workflow.delete(7L, List.of(11L), "admin@example.com")).thenReturn(expected);

        var response = controller.delete(7L, List.of(11L), authentication);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(expected, response.getBody());
        verify(workflow).delete(7L, List.of(11L), "admin@example.com");
    }

    /*
     * Checks: Delete works when no appointment ids are sent.
     * How:    The ids are null. The workflow is called with an empty list.
     */
    @Test void deleteWithoutIdsCancelsNoAppointments() {
        CustomerActionResponse expected = mock(CustomerActionResponse.class);
        when(authentication.getName()).thenReturn("admin@example.com");
        when(workflow.delete(7L, List.of(), "admin@example.com")).thenReturn(expected);

        controller.delete(7L, null, authentication);

        verify(workflow).delete(7L, List.of(), "admin@example.com");
    }

    /*
     * Checks: A service error, such as an unknown customer, is passed on.
     * How:    The service throws IllegalStateException. The controller throws it with the same
     *   message.
     */
    @Test void serviceErrorsArePassedOn() {
        when(accounts.upcoming(99L)).thenThrow(new IllegalStateException("Customer not found."));

        var thrown = assertThrows(IllegalStateException.class, () -> controller.upcoming(99L));

        assertEquals("Customer not found.", thrown.getMessage());
    }
}
