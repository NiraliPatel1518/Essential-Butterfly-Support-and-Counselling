package ca.sheridancollege.shtirthb.dto;

/*
 * The result of a customer-account action (UC-18).
 *
 * customer  the updated row, or null after the account was deleted
 * warning   null when everything worked; otherwise a plain sentence about a
 *           follow-up step (e-mail or Google Calendar) that did not work. The
 *           account change itself is always saved.
 */
public record CustomerActionResponse(
        CustomerAccountResponse customer,
        String warning) {
}
