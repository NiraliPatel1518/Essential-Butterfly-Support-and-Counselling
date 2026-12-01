package ca.sheridancollege.shtirthb.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import ca.sheridancollege.shtirthb.dto.AppointmentBookingRequest;
import ca.sheridancollege.shtirthb.dto.AppointmentReasonRequest;
import ca.sheridancollege.shtirthb.dto.AppointmentSlotResponse;
import ca.sheridancollege.shtirthb.dto.ClientAppointmentResponse;
import ca.sheridancollege.shtirthb.service.AppointmentScheduleService;
import ca.sheridancollege.shtirthb.service.AppointmentService;
import ca.sheridancollege.shtirthb.service.ClientCancellationWorkflowService;

@RestController
public class AppointmentController {

    private final AppointmentScheduleService schedule;
    private final AppointmentService appointments;
    private final ClientCancellationWorkflowService cancellations;

    public AppointmentController(
            AppointmentScheduleService schedule,
            AppointmentService appointments,
            ClientCancellationWorkflowService cancellations) {

        this.schedule = schedule;
        this.appointments = appointments;
        this.cancellations = cancellations;
    }

    // ------------------------------------------------------------- public

    // Visitors: the open slots only. No booking or client information.
    @GetMapping("/api/appointments/availability")
    public ResponseEntity<List<AppointmentSlotResponse>> getOpenSlots() {
        return ResponseEntity.ok(schedule.getOpenSlots());
    }

    // ------------------------------------------------------------- client

    @PostMapping("/api/appointments")
    public ResponseEntity<ClientAppointmentResponse> request(
            @RequestBody AppointmentBookingRequest request,
            Authentication authentication) {

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(appointments.request(authentication.getName(), request));
    }

    @GetMapping("/api/appointments/mine")
    public ResponseEntity<List<ClientAppointmentResponse>> mine(
            Authentication authentication) {

        return ResponseEntity.ok(appointments.mine(authentication.getName()));
    }

    // UC-19: the client cancels their own booking (a reason is required).
    @PostMapping("/api/appointments/{id}/cancel")
    public ResponseEntity<ClientAppointmentResponse> cancel(
            @PathVariable Long id,
            @RequestBody AppointmentReasonRequest request,
            Authentication authentication) {

        return ResponseEntity.ok(cancellations.cancel(
                id,
                request == null ? null : request.reason(),
                authentication.getName()));
    }
}
