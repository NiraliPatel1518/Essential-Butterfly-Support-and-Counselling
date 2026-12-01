package ca.sheridancollege.shtirthb.dto;

/*
 * What a client may see about their own booking. Private notes are never here.
 *
 * UC-19:
 *   cancelledBy  "CLIENT" or "ADMIN" for a cancelled booking, otherwise null
 *   canCancel    true while the client may still cancel it (requested or
 *                confirmed, and not started yet)
 */
public record ClientAppointmentResponse(
    Long id,
    String status,
    String startsAt,
    String endsAt,
    String statusReason,
    String meetingLink,
    String feedback,
    String feedbackUpdatedAt,
    String requestedAt,
    String cancelledBy,
    boolean canCancel
) {

    // The shape before UC-19 (kept so existing callers stay unchanged).
    public ClientAppointmentResponse(
            Long id,
            String status,
            String startsAt,
            String endsAt,
            String statusReason,
            String meetingLink,
            String feedback,
            String feedbackUpdatedAt,
            String requestedAt) {

        this(id, status, startsAt, endsAt, statusReason, meetingLink,
                feedback, feedbackUpdatedAt, requestedAt, null, false);
    }
}
