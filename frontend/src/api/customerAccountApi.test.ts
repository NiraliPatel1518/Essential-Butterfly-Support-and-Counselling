import { describe, it, expect, beforeEach } from "vitest";
import {
  ApiError,
  deleteCustomer,
  disableCustomer,
  enableCustomer,
  fetchCustomers,
  fetchUpcomingAppointments,
  notifyCustomerEnabled,
} from "./customerAccountApi";
import { FRIENDLY_SERVER_ERROR, SESSION_EXPIRED_MESSAGE } from "./contentApi";
import { mockFetch, mockFetchNetworkError, mockFetchSequence } from "../test/helpers";

/*
 * Tests for customerAccountApi.ts (UC-18).
 *
 * Everything the "Manage Customers" screen says to the backend. It checks that:
 *   - Each call uses the right address, method, administrator token and body.
 *   - The deleted appointment ids are sent as a query, the disable ids in the body.
 *   - Errors are turned into safe messages: expired sign-in, server problem, no connection, and the server's own text.
 */

function lastCall(fetchMock: ReturnType<typeof mockFetch>) {
  const [url, init] = fetchMock.mock.calls[fetchMock.mock.calls.length - 1];
  return { url: String(url), init: (init ?? {}) as RequestInit };
}

const headersOf = (init: RequestInit) => init.headers as Record<string, string>;

const RESULT = { customer: null, warning: null };

beforeEach(() => {
  localStorage.setItem("adminToken", "admin-token");
});

describe("fetchCustomers", () => {
  /*
   * Checks: The list is read from /api/admin/customers with the administrator's token.
   * How:    Fake one customer. The call uses GET (no method) and the Bearer token, and returns the list.
   */
  it("reads the list with the administrator token", async () => {
    const customers = [{ id: 1, fullName: "Ava", email: "ava@mail.com" }];
    const fetchMock = mockFetch(true, JSON.stringify(customers));

    await expect(fetchCustomers()).resolves.toEqual(customers);

    const { url, init } = lastCall(fetchMock);
    expect(url).toMatch(/\/api\/admin\/customers$/);
    expect(init.method).toBeUndefined();
    expect(headersOf(init).Authorization).toBe("Bearer admin-token");
  });
});

describe("fetchUpcomingAppointments", () => {
  /*
   * Checks: The upcoming list of one customer is read from the right address.
   * How:    Ask for customer 7 and check the address.
   */
  it("reads what would be cancelled for one customer", async () => {
    const fetchMock = mockFetch(true, "[]");

    await expect(fetchUpcomingAppointments(7)).resolves.toEqual([]);

    expect(lastCall(fetchMock).url).toMatch(/\/api\/admin\/customers\/7\/upcoming-appointments$/);
  });
});

describe("disableCustomer", () => {
  /*
   * Checks: Disabling sends POST with the agreed appointment ids in the body.
   * How:    Disable customer 7 with ids 3 and 4. Method, content type, token and body are checked.
   */
  it("sends the agreed appointment ids", async () => {
    const fetchMock = mockFetch(true, JSON.stringify(RESULT));

    await disableCustomer(7, [3, 4]);

    const { url, init } = lastCall(fetchMock);
    expect(url).toMatch(/\/api\/admin\/customers\/7\/disable$/);
    expect(init.method).toBe("POST");
    expect(headersOf(init)["Content-Type"]).toBe("application/json");
    expect(headersOf(init).Authorization).toBe("Bearer admin-token");
    expect(JSON.parse(String(init.body))).toEqual({ appointmentIds: [3, 4] });
  });
});

describe("enableCustomer and notifyCustomerEnabled", () => {
  /*
   * Checks: Enabling sends POST with no body.
   * How:    Enable customer 7.
   */
  it("enables with POST", async () => {
    const fetchMock = mockFetch(true, JSON.stringify(RESULT));

    await enableCustomer(7);

    const { url, init } = lastCall(fetchMock);
    expect(url).toMatch(/\/api\/admin\/customers\/7\/enable$/);
    expect(init.method).toBe("POST");
    expect(init.body).toBeUndefined();
  });

  /*
   * Checks: Notifying sends POST to notify-enabled.
   * How:    Notify customer 7.
   */
  it("notifies with POST", async () => {
    const fetchMock = mockFetch(true, JSON.stringify(RESULT));

    await notifyCustomerEnabled(7);

    const { url, init } = lastCall(fetchMock);
    expect(url).toMatch(/\/api\/admin\/customers\/7\/notify-enabled$/);
    expect(init.method).toBe("POST");
  });
});

describe("deleteCustomer", () => {
  /*
   * Checks: Deleting sends DELETE and the agreed ids as a query.
   * How:    Delete customer 7 with ids 3 and 4. The address ends with ?appointmentIds=3&appointmentIds=4.
   */
  it("sends the agreed appointment ids in the address", async () => {
    const fetchMock = mockFetch(true, JSON.stringify(RESULT));

    await deleteCustomer(7, [3, 4]);

    const { url, init } = lastCall(fetchMock);
    expect(url).toMatch(/\/api\/admin\/customers\/7\?appointmentIds=3&appointmentIds=4$/);
    expect(init.method).toBe("DELETE");
    expect(headersOf(init).Authorization).toBe("Bearer admin-token");
  });

  /*
   * Checks: With no appointments there is no query.
   * How:    Delete customer 7 with an empty list. The address ends with the id.
   */
  it("sends no query when nothing is cancelled", async () => {
    const fetchMock = mockFetch(true, JSON.stringify(RESULT));

    await deleteCustomer(7, []);

    expect(lastCall(fetchMock).url).toMatch(/\/api\/admin\/customers\/7$/);
  });
});

describe("errors", () => {
  /*
   * Checks: An expired sign-in gives status 401 and the session-expired message.
   * How:    The fake backend answers 401.
   */
  it("reports an expired sign-in", async () => {
    mockFetchSequence({ ok: false, status: 401 });

    const error = await fetchCustomers().catch((caught) => caught);

    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(401);
    expect(error.message).toBe(SESSION_EXPIRED_MESSAGE);
  });

  /*
   * Checks: A server failure gives the friendly message, never the server's text.
   * How:    The fake backend answers 500 with a technical text.
   */
  it("hides server details on a 500", async () => {
    mockFetchSequence({ ok: false, status: 500, body: "NullPointerException at ..." });

    const error = await disableCustomer(7, []).catch((caught) => caught);

    expect(error.message).toBe(FRIENDLY_SERVER_ERROR);
  });

  /*
   * Checks: The server's own message is shown for a conflict.
   * How:    The fake backend answers 409 with a message (the appointment list changed).
   */
  it("passes on the server message for a 409", async () => {
    mockFetchSequence({
      ok: false,
      status: 409,
      body: { message: "This customer's upcoming appointments have changed. Nothing was changed." },
    });

    const error = await disableCustomer(7, [1]).catch((caught) => caught);

    expect(error.status).toBe(409);
    expect(error.message).toContain("Nothing was changed.");
  });

  /*
   * Checks: A stopped backend gives the friendly message and status 0.
   * How:    The fake fetch fails like a network error.
   */
  it("reports no connection", async () => {
    mockFetchNetworkError();

    const error = await enableCustomer(7).catch((caught) => caught);

    expect(error.status).toBe(0);
    expect(error.message).toBe(FRIENDLY_SERVER_ERROR);
  });
});
