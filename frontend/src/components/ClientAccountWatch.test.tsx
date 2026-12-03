import { describe, it, expect, beforeEach } from "vitest";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import ClientAccountWatch from "./ClientAccountWatch";
import { ACCOUNT_DISABLED_EVENT } from "../api/accountStatus";
import { renderPage, mockFetchSequence, mockFetchNetworkError } from "../test/helpers";

/*
 * Tests for ClientAccountWatch (UC-18).
 *
 * A customer who is signed in when the administrator disables their account must be told. It checks that:
 *   - The popup appears when any request reports "account disabled" (the event), with the notice.
 *   - Opening a client portal page asks /api/auth/me, and a disabled answer shows the popup and signs the client out.
 *   - Other pages, a missing token, a normal answer and a network problem show nothing.
 *   - OK opens the Contact page.
 */

const DISABLED_BODY = {
  message: "Please contact the administrator.",
  data: { notice: "Dear Ava, your access has been disabled." },
  error: { name: "AccountDisabledException" },
};

beforeEach(() => {
  localStorage.clear();
});

describe("ClientAccountWatch", () => {
  /*
   * Checks: Nothing is shown at first.
   * How:    Render on the home page with no sign-in. There is no dialog and no request.
   */
  it("shows nothing when the account is fine", () => {
    const fetchMock = mockFetchSequence();
    renderPage("/", <ClientAccountWatch />);

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  /*
   * Checks: The "account-disabled" event opens the popup with the notice.
   * How:    Send the event with a notice. The popup shows the title and the notice.
   */
  it("opens the popup when a request reports a disabled account", () => {
    renderPage("/", <ClientAccountWatch />);

    act(() => {
      window.dispatchEvent(
        new CustomEvent(ACCOUNT_DISABLED_EVENT, {
          detail: { notice: "Dear Ava, your access has been disabled." },
        })
      );
    });

    expect(screen.getByRole("dialog", { name: "Please contact the administrator." })).toBeInTheDocument();
    expect(screen.getByText("Dear Ava, your access has been disabled.")).toBeInTheDocument();
  });

  /*
   * Checks: OK closes the popup and opens the Contact page.
   * How:    Show the popup with the event, click OK, and check the page is now /contact.
   */
  it("opens the Contact page when OK is clicked", async () => {
    renderPage("/my-bookings", <ClientAccountWatch />);

    act(() => {
      window.dispatchEvent(new CustomEvent(ACCOUNT_DISABLED_EVENT, { detail: { notice: null } }));
    });
    await userEvent.setup().click(screen.getByRole("button", { name: "OK" }));

    expect(await screen.findByText("Landed on /contact")).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  /*
   * Checks: Opening a client portal page asks the backend who is signed in, with the token.
   * How:    Sign in as a client and open /client-dashboard. A call to /api/auth/me carries the Bearer token.
   */
  it("checks the account when a client portal page opens", async () => {
    localStorage.setItem("authToken", "client-token");
    const fetchMock = mockFetchSequence({ ok: true, body: {} });
    renderPage("/client-dashboard", <ClientAccountWatch />);

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [url, init] = fetchMock.mock.calls[0];
    expect(String(url)).toMatch(/\/api\/auth\/me$/);
    const headers = (init?.headers ?? {}) as Record<string, string>;
    expect(headers.Authorization).toBe("Bearer client-token");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  /*
   * Checks: A disabled answer from /api/auth/me shows the popup with the notice and signs the client out.
   * How:    The fake backend answers 403 AccountDisabledException with a notice on /my-bookings.
   */
  it("shows the popup and signs out when the backend says the account is disabled", async () => {
    localStorage.setItem("authToken", "client-token");
    mockFetchSequence({ ok: false, status: 403, body: DISABLED_BODY });
    renderPage("/my-bookings", <ClientAccountWatch />);

    expect(await screen.findByRole("dialog", { name: "Please contact the administrator." })).toBeInTheDocument();
    expect(screen.getByText("Dear Ava, your access has been disabled.")).toBeInTheDocument();
    expect(localStorage.getItem("authToken")).toBeNull();
  });

  /*
   * Checks: The intake page is a client portal page too.
   * How:    Open /intake with a token. The backend is asked once.
   */
  it("also checks on the intake page", async () => {
    localStorage.setItem("authToken", "client-token");
    const fetchMock = mockFetchSequence({ ok: true, body: {} });
    renderPage("/intake", <ClientAccountWatch />);

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  });

  /*
   * Checks: Public pages are not checked, even with a token.
   * How:    Open /contact with a token. No request is sent.
   */
  it("does not check on a public page", () => {
    localStorage.setItem("authToken", "client-token");
    const fetchMock = mockFetchSequence();
    renderPage("/contact", <ClientAccountWatch />);

    expect(fetchMock).not.toHaveBeenCalled();
  });

  /*
   * Checks: A portal page without a sign-in is not checked.
   * How:    Open /my-bookings with no token. No request is sent.
   */
  it("does not check when nobody is signed in", () => {
    const fetchMock = mockFetchSequence();
    renderPage("/my-bookings", <ClientAccountWatch />);

    expect(fetchMock).not.toHaveBeenCalled();
  });

  /*
   * Checks: A 403 that is not about a disabled account shows nothing and keeps the sign-in.
   * How:    The backend answers 403 with another error name.
   */
  it("ignores other 403 answers", async () => {
    localStorage.setItem("authToken", "client-token");
    const fetchMock = mockFetchSequence({ ok: false, status: 403, body: { error: { name: "AccessDenied" } } });
    renderPage("/client-dashboard", <ClientAccountWatch />);

    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    await act(async () => {});
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(localStorage.getItem("authToken")).toBe("client-token");
  });

  /*
   * Checks: A network problem shows no popup (the page shows its own error).
   * How:    The fake fetch fails like a stopped backend.
   */
  it("shows nothing when the backend cannot be reached", async () => {
    localStorage.setItem("authToken", "client-token");
    const fetchMock = mockFetchNetworkError();
    renderPage("/client-dashboard", <ClientAccountWatch />);

    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    await act(async () => {});
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  /*
   * Checks: The popup survives only one OK: after OK it is gone.
   * How:    Click OK once; the popup is removed.
   */
  it("removes the popup after OK", async () => {
    renderPage("/my-bookings", <ClientAccountWatch />);
    act(() => {
      window.dispatchEvent(new CustomEvent(ACCOUNT_DISABLED_EVENT, { detail: { notice: null } }));
    });

    await userEvent.setup().click(screen.getByRole("button", { name: "OK" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });
});
