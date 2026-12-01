package ca.sheridancollege.shtirthb.dto;

/*
 * One row of the administrator's customer table (UC-18).
 *
 * status        "ACTIVE" or "DISABLED"
 * notifyPending the account was enabled again and the "your account is
 *               enabled" e-mail has not been sent yet (shows "Notify customer")
 */
public record CustomerAccountResponse(
        Long id,
        String fullName,
        String email,
        String createdAt,
        String status,
        boolean emailVerified,
        boolean notifyPending,
        String disabledAt) {
}
