package ca.sheridancollege.shtirthb.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import ca.sheridancollege.shtirthb.repository.ClientUserRepository;

/*
 * Unit tests for ActiveClientFilter (UC-18).
 *
 * A sign-in token lasts 24 hours, so blocking only the login is not enough. This filter stops every request from a
 * client whose account was disabled. It checks that:
 *   - A disabled client gets 403 with the error name AccountDisabledException, and the request goes no further.
 *   - An active client, an administrator, a visitor and a deleted account pass straight through.
 *   - Administrators and visitors never cause a database lookup.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ActiveClientFilterTest {

    @Mock private ClientUserRepository clients;

    private ActiveClientFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new ActiveClientFilter(clients);
        request = new MockHttpServletRequest("GET", "/api/appointments/mine");
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void signedInAs(String email, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        email, null, List.of(new SimpleGrantedAuthority(role))));
    }

    /*
     * Checks: A disabled client is stopped with 403 and the error name AccountDisabledException.
     * How:    The client has a valid sign-in, but the fake database says the account is disabled. The answer is 403
     *   with the JSON error, and the next step in the chain is never reached.
     */
    @Test
    void aDisabledClientIsStopped() throws Exception {
        signedInAs("ava@mail.com", "ROLE_CLIENT");
        when(clients.findDisabledFlagByEmail("ava@mail.com")).thenReturn(Optional.of(true));

        filter.doFilter(request, response, chain);

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentType().startsWith("application/json"));
        String body = response.getContentAsString();
        assertTrue(body.contains("\"name\":\"AccountDisabledException\""));
        assertTrue(body.contains("Please contact the administrator."));
        assertTrue(body.contains("\"path\":\"/api/appointments/mine\""));
        assertNull(chain.getRequest());
    }

    /*
     * Checks: An active client passes through.
     * How:    The fake database says the account is not disabled. The request reaches the next step.
     */
    @Test
    void anActiveClientPassesThrough() throws Exception {
        signedInAs("ava@mail.com", "ROLE_CLIENT");
        when(clients.findDisabledFlagByEmail("ava@mail.com")).thenReturn(Optional.of(false));

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest());
    }

    /*
     * Checks: A token whose account no longer exists passes through (the endpoints then answer "not found").
     * How:    The fake database has no account for the e-mail. The request reaches the next step.
     */
    @Test
    void aDeletedAccountPassesThrough() throws Exception {
        signedInAs("gone@mail.com", "ROLE_CLIENT");
        when(clients.findDisabledFlagByEmail("gone@mail.com")).thenReturn(Optional.empty());

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
    }

    /*
     * Checks: An administrator passes through without any lookup.
     * How:    Sign in with ROLE_ADMIN. The request reaches the next step and the database is never asked.
     */
    @Test
    void anAdministratorPassesThroughWithoutALookup() throws Exception {
        signedInAs("admin@mail.com", "ROLE_ADMIN");

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        verify(clients, never()).findDisabledFlagByEmail(anyString());
    }

    /*
     * Checks: A visitor who is not signed in passes through without any lookup.
     * How:    No sign-in at all. The request reaches the next step and the database is never asked.
     */
    @Test
    void aVisitorPassesThroughWithoutALookup() throws Exception {
        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        verify(clients, never()).findDisabledFlagByEmail(anyString());
    }
}
