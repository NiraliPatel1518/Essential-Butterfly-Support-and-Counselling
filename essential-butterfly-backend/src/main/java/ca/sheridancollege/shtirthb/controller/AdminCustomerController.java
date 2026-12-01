package ca.sheridancollege.shtirthb.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ca.sheridancollege.shtirthb.dto.CustomerAccountActionRequest;
import ca.sheridancollege.shtirthb.dto.CustomerAccountResponse;
import ca.sheridancollege.shtirthb.dto.CustomerActionResponse;
import ca.sheridancollege.shtirthb.dto.CustomerUpcomingAppointment;
import ca.sheridancollege.shtirthb.service.CustomerAccountService;
import ca.sheridancollege.shtirthb.service.CustomerAccountWorkflowService;

/*
 * UC-18 Administrator manages customer accounts.
 * Everything under /api/admin/** already requires the ADMIN role
 * (SecurityConfig), so a client or a visitor can never reach these.
 */
@RestController
public class AdminCustomerController {

    private final CustomerAccountService accounts;
    private final CustomerAccountWorkflowService workflow;

    public AdminCustomerController(
            CustomerAccountService accounts,
            CustomerAccountWorkflowService workflow) {

        this.accounts = accounts;
        this.workflow = workflow;
    }

    // Every customer account, newest first.
    @GetMapping("/api/admin/customers")
    public ResponseEntity<List<CustomerAccountResponse>> list() {
        return ResponseEntity.ok(accounts.list());
    }

    // What disabling or deleting would cancel (for the alert).
    @GetMapping("/api/admin/customers/{id}/upcoming-appointments")
    public ResponseEntity<List<CustomerUpcomingAppointment>> upcoming(
            @PathVariable Long id) {

        return ResponseEntity.ok(accounts.upcoming(id));
    }

    @PostMapping("/api/admin/customers/{id}/disable")
    public ResponseEntity<CustomerActionResponse> disable(
            @PathVariable Long id,
            @RequestBody(required = false) CustomerAccountActionRequest request,
            Authentication authentication) {

        return ResponseEntity.ok(workflow.disable(
                id,
                request == null ? List.of() : request.appointmentIds(),
                authentication.getName()));
    }

    @PostMapping("/api/admin/customers/{id}/enable")
    public ResponseEntity<CustomerActionResponse> enable(
            @PathVariable Long id,
            Authentication authentication) {

        return ResponseEntity.ok(new CustomerActionResponse(
                accounts.enable(id, authentication.getName()), null));
    }

    // "Notify customer": e-mails that the account is enabled again.
    @PostMapping("/api/admin/customers/{id}/notify-enabled")
    public ResponseEntity<CustomerActionResponse> notifyEnabled(
            @PathVariable Long id,
            Authentication authentication) {

        return ResponseEntity.ok(
                workflow.notifyEnabled(id, authentication.getName()));
    }

    // appointmentIds: the upcoming appointments the administrator agreed to cancel.
    @DeleteMapping("/api/admin/customers/{id}")
    public ResponseEntity<CustomerActionResponse> delete(
            @PathVariable Long id,
            @RequestParam(value = "appointmentIds", required = false) List<Long> appointmentIds,
            Authentication authentication) {

        return ResponseEntity.ok(workflow.delete(
                id,
                appointmentIds == null ? List.of() : appointmentIds,
                authentication.getName()));
    }
}
