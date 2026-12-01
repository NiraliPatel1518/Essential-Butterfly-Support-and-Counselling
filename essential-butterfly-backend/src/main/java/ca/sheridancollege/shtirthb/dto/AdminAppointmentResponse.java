package ca.sheridancollege.shtirthb.dto;

/*
 * UC-19: cancelledBy is "CLIENT" or "ADMIN" for a cancelled appointment,
 * otherwise null. A client's reason is shown behind the "Cancellation Reason"
 * link in the admin portal.
 */
public record AdminAppointmentResponse(
    Long id,
    String status,
    String startsAt,
    String endsAt,
    String clientName,
    String clientEmail,
    String clientPhone,
    String statusReason,
    String meetingLink,
    String invitationSentAt,
    boolean calendarEventAdded,
    String feedback,
    String feedbackUpdatedAt,
    String privateNotes,
    String requestedAt,
    boolean started,
    boolean canCancel,
    boolean feedbackDue,
    String cancelledBy
) {

    // The shape before UC-19 (kept so existing callers stay unchanged).
    public AdminAppointmentResponse(
            Long id,
            String status,
            String startsAt,
            String endsAt,
            String clientName,
            String clientEmail,
            String clientPhone,
            String statusReason,
            String meetingLink,
            String invitationSentAt,
            boolean calendarEventAdded,
            String feedback,
            String feedbackUpdatedAt,
            String privateNotes,
            String requestedAt,
            boolean started,
            boolean canCancel,
            boolean feedbackDue) {

        this(id, status, startsAt, endsAt, clientName, clientEmail, clientPhone,
                statusReason, meetingLink, invitationSentAt, calendarEventAdded,
                feedback, feedbackUpdatedAt, privateNotes, requestedAt,
                started, canCancel, feedbackDue, null);
    }
}
