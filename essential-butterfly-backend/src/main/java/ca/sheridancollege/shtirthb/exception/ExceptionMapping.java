
package ca.sheridancollege.shtirthb.exception;

import java.util.Map;

import org.springframework.http.HttpStatus;

import ca.sheridancollege.shtirthb.exception.AppExceptions.*;

public final class ExceptionMapping {

    private ExceptionMapping() {
    }

    private static final Map<
            Class<? extends AppBaseException>,
            HttpStatus
    > MAPPINGS = Map.ofEntries(
            // Map.of() takes at most 10 pairs, so the list uses entries.
            Map.entry(DuplicateEmailException.class, HttpStatus.CONFLICT),
            Map.entry(ResourceNotFoundException.class, HttpStatus.NOT_FOUND),
            Map.entry(ValidationException.class, HttpStatus.BAD_REQUEST),
            Map.entry(BusinessRuleException.class, HttpStatus.CONFLICT),
            Map.entry(ConflictException.class, HttpStatus.CONFLICT),
            Map.entry(InvalidCredentialsException.class, HttpStatus.UNAUTHORIZED),
            Map.entry(EmailNotVerifiedException.class, HttpStatus.FORBIDDEN),
            Map.entry(AccountDisabledException.class, HttpStatus.FORBIDDEN),
            Map.entry(AccountLockedException.class, HttpStatus.LOCKED),
            Map.entry(ServiceUnavailableException.class,
                    HttpStatus.SERVICE_UNAVAILABLE),
            Map.entry(PayloadTooLargeException.class,
                    HttpStatus.valueOf(413))
    );

    public static HttpStatus getStatus(
            AppBaseException exception) {

        Class<?> exceptionClass = exception.getClass();

        for (Map.Entry<
                Class<? extends AppBaseException>,
                HttpStatus
        > entry : MAPPINGS.entrySet()) {

            if (entry.getKey().isAssignableFrom(exceptionClass)) {
                return entry.getValue();
            }
        }

        return HttpStatus.BAD_REQUEST;
    }
}
