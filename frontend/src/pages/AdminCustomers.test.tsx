import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { screen, within, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import AdminCustomers from "./AdminCustomers";
import { renderApp, jsonResponse } from "../test/render";

/*
 * Tests for the "Manage Customers" page (UC-18).
 *
 * The administrator sees every customer account and can disable, enable, delete or notify. It checks that:
 *   - The list shows name, email, status and the small notes, and handles loading, empty, error and expired sign-in.
 *   - The dropdown offers the right choices for an active and a disabled account.
 *   - Every change is confirmed first, and Cancel changes nothing.
 *   - When the customer has upcoming appointments, a second alert lists them and nothing changes until it is confirmed.
 *   - The success messages, the warning about a failed e-mail or calendar step, and a changed appointment list (409).
 */

type Customer = {
  id: number;
  fullName: string;
  email: string;
  createdAt: string;
  status: "ACTIVE" | "DISABLED";
  emailVerified: boolean;
  notifyPending: boolean;
  disabledAt: string | null;
};

function customer(overrides: Partial<Customer> = {}): Customer {
  return {
    id: 7,
    fullName: "Ava Client",
    email: "ava@mail.com",
    createdAt: "2026-10-01T09:00:00",
    status: "ACTIVE",
    emailVerified: true,
    notifyPending: false,
    disabledAt: null,
    ...overrides,
  };
}

const APPOINTMENT = {
  id: 11,
  status: "CONFIRMED",
  startsAt: "2026-11-18T10:00:00",
  endsAt: "2026-11-18T11:00:00",
};

type Call = { url: string; method: string; body?: string };

// A fake backend: the list, the upcoming appointments and the answers to each action.
function backend(options: {
  list?: Customer[];
  upcoming?: unknown[];
  action?: () => Promise<unknown>;
  upcomingAfter?: unknown[];
} = {}) {
  const calls: Call[] = [];
  const list = options.list ?? [customer()];
  let upcomingCalls = 0;

  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const method = init?.method ?? "GET";
    calls.push({ url, method, body: init?.body as string | undefined });

    if (url.includes("/upcoming-appointments")) {
      upcomingCalls += 1;
      const second = options.upcomingAfter !== undefined && upcomingCalls > 1;
      return jsonResponse(second ? options.upcomingAfter : options.upcoming ?? []);
    }

    if (method !== "GET") {
      return options.action ? options.action() : jsonResponse({ customer: list[0], warning: null });
    }

    return jsonResponse(list);
  });

  vi.stubGlobal("fetch", fetchMock);
  return calls;
}

const actions = (calls: Call[]) => calls.filter((call) => call.method !== "GET" && !call.url.includes("upcoming"));

type ActionKind = "disable" | "enable" | "notify" | "delete";

// The button reads "Review" followed by a screen-reader-only "action for <name>".
const reviewName = (name: string) => new RegExp(`^Review\\s*action for ${name}$`);

// Picks the action in the customer's dropdown and presses "Review".
async function openAction(kind: ActionKind, name = "Ava Client") {
  const user = userEvent.setup();
  const select = await screen.findByLabelText(`Manage account for ${name}`);
  await user.selectOptions(select, kind);
  await user.click(screen.getByRole("button", { name: reviewName(name) }));
  return user;
}

beforeEach(() => {
  localStorage.setItem("adminToken", "admin-token");
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  localStorage.clear();
});

describe("AdminCustomers: the list", () => {
  /*
   * Checks: Every customer is shown in a table with name, email, created date and status.
   * How:    Two customers, one active and one disabled. The table has both rows with the right status words.
   */
  it("shows every customer with their status", async () => {
    backend({
      list: [
        customer(),
        customer({ id: 8, fullName: "Ben Client", email: "ben@mail.com", status: "DISABLED" }),
      ],
    });
    renderApp("/admin-customers", <AdminCustomers />);

    expect(await screen.findByRole("heading", { level: 1, name: "Manage Customers" })).toBeInTheDocument();
    const table = screen.getByRole("table", { name: "Customer accounts" });
    expect(within(table).getByRole("rowheader", { name: "Ava Client" })).toBeInTheDocument();
    expect(within(table).getByText("ava@mail.com")).toBeInTheDocument();
    expect(within(table).getByText(/Active/)).toBeInTheDocument();
    expect(within(table).getByText(/Disabled/)).toBeInTheDocument();
  });

  /*
   * Checks: The small notes show an unverified e-mail and a customer who is not notified yet.
   * How:    One customer with an unverified e-mail and one active customer with a pending notice.
   */
  it("shows the notes for an unverified e-mail and a pending notice", async () => {
    backend({
      list: [
        customer({ emailVerified: false }),
        customer({ id: 8, fullName: "Ben Client", notifyPending: true }),
      ],
    });
    renderApp("/admin-customers", <AdminCustomers />);

    expect(await screen.findByText("Email not verified")).toBeInTheDocument();
    expect(screen.getByText("Not notified yet")).toBeInTheDocument();
  });

  /*
   * Checks: An empty list says so.
   * How:    The backend returns no customers.
   */
  it("says when there are no customer accounts", async () => {
    backend({ list: [] });
    renderApp("/admin-customers", <AdminCustomers />);

    expect(await screen.findByText("There are no customer accounts yet.")).toBeInTheDocument();
  });

  /*
   * Checks: Loading is announced.
   * How:    The backend has not answered yet. "Loading customers…" is shown.
   */
  it("shows a loading text while the list loads", () => {
    vi.stubGlobal("fetch", vi.fn(() => new Promise(() => {})));
    renderApp("/admin-customers", <AdminCustomers />);

    expect(screen.getByText("Loading customers…")).toBeInTheDocument();
  });

  /*
   * Checks: A server problem shows a friendly error banner, not the technical text.
   * How:    The backend answers 500.
   */
  it("shows an error when the list cannot be loaded", async () => {
    vi.stubGlobal("fetch", vi.fn(() => jsonResponse("boom", false, 500)));
    renderApp("/admin-customers", <AdminCustomers />);

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(/something went wrong|try again|server/i);
    expect(alert).not.toHaveTextContent("boom");
  });

  /*
   * Checks: An expired administrator sign-in sends the administrator to the login page.
   * How:    The backend answers 401. The page lands on /login?sessionExpired=true and the token is removed.
   */
  it("goes to the login page when the sign-in has expired", async () => {
    vi.stubGlobal("fetch", vi.fn(() => jsonResponse("", false, 401)));
    renderApp("/admin-customers", <AdminCustomers />);

    expect(await screen.findByText("Landed on /login?sessionExpired=true")).toBeInTheDocument();
    expect(localStorage.getItem("adminToken")).toBeNull();
  });

  /*
   * Checks: Refresh loads the list again.
   * How:    Click Refresh and count the list requests: 2.
   */
  it("reloads the list when Refresh is clicked", async () => {
    const calls = backend();
    renderApp("/admin-customers", <AdminCustomers />);

    await userEvent.setup().click(await screen.findByRole("button", { name: "Refresh" }));

    await waitFor(() =>
      expect(calls.filter((call) => call.url.endsWith("/api/admin/customers"))).toHaveLength(2)
    );
  });
});

describe("AdminCustomers: choosing an action", () => {
  /*
   * Checks: An active account offers Disable and Delete in its dropdown, not Enable.
   * How:    Open the dropdown of an active customer and look at the options.
   */
  it("offers Disable and Delete for an active account", async () => {
    backend();
    renderApp("/admin-customers", <AdminCustomers />);

    const select = await screen.findByLabelText("Manage account for Ava Client");
    expect(within(select).getByRole("option", { name: "Disable account" })).toBeInTheDocument();
    expect(within(select).getByRole("option", { name: "Delete account" })).toBeInTheDocument();
    expect(within(select).queryByRole("option", { name: "Enable account" })).not.toBeInTheDocument();
    expect(within(select).queryByRole("option", { name: "Notify customer" })).not.toBeInTheDocument();
  });

  /*
   * Checks: A disabled account offers Enable and Delete, not Disable.
   * How:    Open the dropdown of a disabled customer and look at the options.
   */
  it("offers Enable and Delete for a disabled account", async () => {
    backend({ list: [customer({ status: "DISABLED" })] });
    renderApp("/admin-customers", <AdminCustomers />);

    const select = await screen.findByLabelText("Manage account for Ava Client");
    expect(within(select).getByRole("option", { name: "Enable account" })).toBeInTheDocument();
    expect(within(select).getByRole("option", { name: "Delete account" })).toBeInTheDocument();
    expect(within(select).queryByRole("option", { name: "Disable account" })).not.toBeInTheDocument();
  });

  /*
   * Checks: "Notify customer" is offered only for an active account that has not been told yet.
   * How:    Open the dropdown of an active customer with notifyPending.
   */
  it("offers Notify customer after an account was enabled", async () => {
    backend({ list: [customer({ notifyPending: true })] });
    renderApp("/admin-customers", <AdminCustomers />);

    const select = await screen.findByLabelText("Manage account for Ava Client");
    expect(within(select).getByRole("option", { name: "Notify customer" })).toBeInTheDocument();
  });

  /*
   * Checks: Review without choosing an action opens nothing.
   * How:    Click Review while the dropdown still says "Choose an action".
   */
  it("opens nothing until an action is chosen", async () => {
    const calls = backend();
    renderApp("/admin-customers", <AdminCustomers />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: reviewName("Ava Client") }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(actions(calls)).toHaveLength(0);
  });

  /*
   * Checks: Cancel closes the confirmation and changes nothing.
   * How:    Choose Disable, press Review, click Cancel, and check no change request was sent.
   */
  it("changes nothing when Cancel is clicked", async () => {
    const calls = backend();
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");

    await user.click(screen.getByRole("button", { name: "Cancel" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(actions(calls)).toHaveLength(0);
  });
});

describe("AdminCustomers: disable", () => {
  /*
   * Checks: Disabling asks for confirmation first, and nothing is sent before it.
   * How:    Choose Disable and press Review. The confirmation shows and no change request was sent yet.
   */
  it("asks to confirm before disabling", async () => {
    const calls = backend();
    renderApp("/admin-customers", <AdminCustomers />);
    await openAction("disable");

    expect(screen.getByRole("dialog", { name: "Disable this account?" })).toBeInTheDocument();
    expect(screen.getByText(/will not be able to sign in or use their portal/)).toBeInTheDocument();
    expect(actions(calls)).toHaveLength(0);
  });

  /*
   * Checks: A customer with no upcoming appointments is disabled after one confirmation.
   * How:    Confirm. A POST to /disable with an empty id list is sent and the success message is shown.
   */
  it("disables an account that has no upcoming appointments", async () => {
    const calls = backend({ upcoming: [] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    expect(await screen.findByText(/Ava Client's account is disabled\. They can no longer sign in\./)).toBeInTheDocument();
    const [disable] = actions(calls);
    expect(disable.url).toMatch(/\/api\/admin\/customers\/7\/disable$/);
    expect(disable.method).toBe("POST");
    expect(JSON.parse(disable.body ?? "{}")).toEqual({ appointmentIds: [] });
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  /*
   * Checks: With one upcoming appointment, a second alert names it and nothing changes until it is confirmed.
   * How:    Confirm the first popup. The alert shows the appointment and no change request was sent yet.
   */
  it("shows a second alert when an appointment would be cancelled", async () => {
    const calls = backend({ upcoming: [APPOINTMENT] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    const alert = await screen.findByRole("dialog", { name: "Upcoming appointments will be cancelled" });
    expect(alert).toHaveTextContent(/a confirmed appointment on .*November 18, 2026/);
    expect(alert).toHaveTextContent("Would you like to confirm?");
    expect(alert).toHaveTextContent("will be emailed that the appointment is cancelled");
    expect(actions(calls)).toHaveLength(0);
  });

  /*
   * Checks: Confirming the second alert sends the appointment ids and reports the cancellation.
   * How:    Confirm twice. The POST carries the id 11 and the message says 1 appointment was cancelled.
   */
  it("sends the agreed appointment ids after the second confirmation", async () => {
    const calls = backend({ upcoming: [APPOINTMENT] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));
    await user.click(await screen.findByRole("button", { name: "Confirm" }));

    expect(await screen.findByText(/1 upcoming appointment was cancelled\./)).toBeInTheDocument();
    expect(JSON.parse(actions(calls)[0].body ?? "{}")).toEqual({ appointmentIds: [11] });
  });

  /*
   * Checks: With several appointments they are listed and the message says "were cancelled".
   * How:    Two upcoming appointments. The alert has a list of 2 and the result says 2 were cancelled.
   */
  it("lists several appointments", async () => {
    backend({
      upcoming: [APPOINTMENT, { ...APPOINTMENT, id: 12, status: "REQUESTED", startsAt: "2026-11-20T14:00:00" }],
    });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    const alert = await screen.findByRole("dialog", { name: "Upcoming appointments will be cancelled" });
    expect(within(alert).getAllByRole("listitem")).toHaveLength(2);
    expect(alert).toHaveTextContent("an appointment requested for");

    await user.click(within(alert).getByRole("button", { name: "Confirm" }));
    expect(await screen.findByText(/2 upcoming appointments were cancelled\./)).toBeInTheDocument();
  });

  /*
   * Checks: Cancel on the second alert changes nothing.
   * How:    Open the second alert, click Cancel. No change request was sent.
   */
  it("changes nothing when the second alert is cancelled", async () => {
    const calls = backend({ upcoming: [APPOINTMENT] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));
    await user.click(await screen.findByRole("button", { name: "Cancel" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(actions(calls)).toHaveLength(0);
  });

  /*
   * Checks: A warning about a failed follow-up step is shown next to the success message.
   * How:    The backend says the account is disabled but the e-mail failed (warning text).
   */
  it("shows the warning when an e-mail or calendar step failed", async () => {
    backend({
      action: () => jsonResponse({ customer: customer(), warning: "The email could not be sent." }),
    });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    expect(await screen.findByText("The email could not be sent.")).toBeInTheDocument();
    expect(screen.getByText(/account is disabled/)).toBeInTheDocument();
  });

  /*
   * Checks: If the appointments changed after the alert (409), the new list is shown with the reason.
   * How:    The first upcoming list is empty, the POST answers 409, the next list has one appointment.
   *   The alert opens with the server's message and nothing was changed.
   */
  it("shows the new appointment list when it changed meanwhile", async () => {
    backend({
      upcoming: [],
      upcomingAfter: [APPOINTMENT],
      action: () => jsonResponse({ message: "This customer's upcoming appointments have changed." }, false, 409),
    });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    const alert = await screen.findByRole("dialog", { name: "Upcoming appointments will be cancelled" });
    expect(within(alert).getByRole("alert")).toHaveTextContent("This customer's upcoming appointments have changed.");
  });

  /*
   * Checks: A server problem inside the popup is shown there and the popup stays open.
   * How:    The POST answers 500. The popup shows a friendly error.
   */
  it("keeps the popup open and shows an error when the change fails", async () => {
    backend({ action: () => jsonResponse("boom", false, 500) });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("disable");
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    const dialog = await screen.findByRole("dialog", { name: "Disable this account?" });
    expect(within(dialog).getByRole("alert")).not.toHaveTextContent("boom");
  });
});

describe("AdminCustomers: enable, notify and delete", () => {
  /*
   * Checks: Enabling needs one confirmation, sends POST /enable and explains that cancelled appointments are not restored.
   * How:    Open a disabled customer, choose Enable Account, confirm.
   */
  it("enables a disabled account", async () => {
    const calls = backend({ list: [customer({ status: "DISABLED" })] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("enable");
    expect(screen.getByRole("dialog", { name: "Enable this account?" })).toHaveTextContent(
      "Appointments cancelled while the account was disabled are not restored."
    );
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    expect(await screen.findByText(/account is enabled\. Cancelled appointments are not restored\./)).toBeInTheDocument();
    expect(actions(calls)[0].url).toMatch(/\/customers\/7\/enable$/);
    expect(calls.some((call) => call.url.includes("upcoming"))).toBe(false);
  });

  /*
   * Checks: "Notify customer" asks first, then sends POST /notify-enabled, and "No" changes nothing.
   * How:    Click Notify customer, then No (nothing sent). Open again, confirm, and check the message.
   */
  it("notifies the customer after confirmation", async () => {
    const calls = backend({ list: [customer({ notifyPending: true })] });
    renderApp("/admin-customers", <AdminCustomers />);
    let user = await openAction("notify");
    expect(screen.getByRole("dialog", { name: "Notify the customer?" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "No" }));
    expect(actions(calls)).toHaveLength(0);

    user = await openAction("notify");
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Notify customer" }));

    expect(await screen.findByText("Ava Client was emailed that their account is enabled.")).toBeInTheDocument();
    expect(actions(calls)[0].url).toMatch(/\/customers\/7\/notify-enabled$/);
  });

  /*
   * Checks: Deleting warns that it cannot be undone and sends DELETE with the agreed appointment ids.
   * How:    One upcoming appointment. Delete, confirm twice. The address has appointmentIds=11 and the message says deleted.
   */
  it("deletes an account and cancels its upcoming appointments", async () => {
    const calls = backend({ upcoming: [APPOINTMENT] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("delete");
    expect(screen.getByRole("dialog", { name: "Delete this account?" })).toHaveTextContent("This cannot be undone.");
    await user.click(screen.getByRole("button", { name: "Confirm delete" }));

    const alert = await screen.findByRole("dialog", { name: "Upcoming appointments will be cancelled" });
    expect(alert).toHaveTextContent("No email is sent, because the account is removed.");
    await user.click(within(alert).getByRole("button", { name: "Confirm" }));

    expect(await screen.findByText(/account was permanently deleted\. 1 upcoming appointment was cancelled\./)).toBeInTheDocument();
    const [deleted] = actions(calls);
    expect(deleted.method).toBe("DELETE");
    expect(deleted.url).toMatch(/\/customers\/7\?appointmentIds=11$/);
  });

  /*
   * Checks: Deleting an account with no appointments needs only one confirmation.
   * How:    No upcoming appointments. Delete, confirm once, and the DELETE has no query.
   */
  it("deletes an account with no appointments after one confirmation", async () => {
    const calls = backend({ upcoming: [] });
    renderApp("/admin-customers", <AdminCustomers />);
    const user = await openAction("delete");
    await user.click(screen.getByRole("button", { name: "Confirm delete" }));

    expect(await screen.findByText(/account was permanently deleted\./)).toBeInTheDocument();
    expect(actions(calls)[0].url).toMatch(/\/customers\/7$/);
  });
});
