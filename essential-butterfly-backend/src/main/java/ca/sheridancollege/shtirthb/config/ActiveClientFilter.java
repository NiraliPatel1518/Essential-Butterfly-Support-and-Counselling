package ca.sheridancollege.shtirthb.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import ca.sheridancollege.shtirthb.exception.AppExceptions;
import ca.sheridancollege.shtirthb.repository.ClientUserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/*
 * UC-18: a client sign-in token is valid for 24 hours, so blocking only the
 * login is not enough. This filter runs on every request right after the
 * token has been checked: when the token belongs to a client whose account is
 * disabled, the request stops here with 403 (error name
 * AccountDisabledException), and the website shows the "Please contact the
 * administrator" popup.
 *
 * Administrators, visitors and active clients pass straight through; a token
 * whose account no longer exists also passes, and every client endpoint
 * already answers "not found" for it (it looks the account up first).
 *
 * Not a @Component on purpose: Spring Boot would also register a component
 * filter outside the security chain, where it would run before the token is
 * read. SecurityConfig adds it to the security chain only.
 */
public class ActiveClientFilter extends OncePerRequestFilter {

    private final ClientUserRepository clients;

    public ActiveClientFilter(ClientUserRepository clients) {
        this.clients = clients;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (isClient(authentication)
                && clients.findDisabledFlagByEmail(authentication.getName())
                        .orElse(false)) {

            writeDisabled(request, response);
            return;
        }

        chain.doFilter(request, response);
    }

    private boolean isClient(Authentication authentication) {

        return authentication != null
                && authentication.isAuthenticated()
                && authentication.getName() != null
                && authentication.getAuthorities().stream()
                        .anyMatch(a -> "ROLE_CLIENT".equals(a.getAuthority()));
    }

    // The same JSON shape as GlobalExceptionHandler (ErrorResponse).
    private void writeDisabled(
            HttpServletRequest request,
            HttpServletResponse response) throws IOException {

        String body = "{"
                + "\"success\":false,"
                + "\"statusCode\":" + HttpStatus.FORBIDDEN.value() + ","
                + "\"message\":\"" + json(AppExceptions.AccountDisabledException.MESSAGE) + "\","
                + "\"data\":null,"
                + "\"timestamp\":\"" + Instant.now() + "\","
                + "\"error\":{"
                + "\"name\":\"AccountDisabledException\","
                + "\"path\":\"" + json(request.getRequestURI()) + "\","
                + "\"method\":\"" + json(request.getMethod()) + "\","
                + "\"stack\":null}"
                + "}";

        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(body);
    }

    private static String json(String value) {

        if (value == null) {
            return "";
        }

        StringBuilder out = new StringBuilder(value.length());

        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }

        return out.toString();
    }
}
