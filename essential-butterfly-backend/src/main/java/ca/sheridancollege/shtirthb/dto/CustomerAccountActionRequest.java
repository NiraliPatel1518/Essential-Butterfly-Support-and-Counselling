package ca.sheridancollege.shtirthb.dto;

import java.util.List;

/*
 * Disable request (UC-18). appointmentIds are the upcoming appointments the
 * administrator was shown and agreed to cancel. If the list no longer matches
 * (for example a new request arrived meanwhile) nothing is changed and the
 * administrator is asked to look again.
 */
public record CustomerAccountActionRequest(List<Long> appointmentIds) {
}
