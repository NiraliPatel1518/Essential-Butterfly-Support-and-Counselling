package ca.sheridancollege.shtirthb.dto;

/*
 * A requested or confirmed appointment that has not started yet. The
 * administrator sees these in the alert before disabling or deleting an
 * account, because they will be cancelled (UC-18).
 */
public record CustomerUpcomingAppointment(
        Long id,
        String status,
        String startsAt,
        String endsAt) {
}
