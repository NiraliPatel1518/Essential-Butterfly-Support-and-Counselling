import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { screen, within, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import MyBookings from "./MyBookings";
import { renderApp, jsonResponse } from "../test/render";
import type { ClientAppointment } from "../api/appointmentApi";
import { formatDateTime } from "../utils/appointmentFormat";

/*
 * UC-19: the customer cancels a booking from My Bookings.
 * These tests cover the Cancel Booking button, the popup, the required reason,
 * the answer from the server and what the page shows afterwards.
 */

function booking(overrides: Partial<ClientAppointment> = {}): ClientAppointment {
  return {
    id: 1,
    status: "CONFIRMED",
    startsAt: "2026-12-10T10:00:00",
    endsAt: "2026-12-10T11:00:00",
    statusReason: null,
    meetingLink: null,
    feedback: null,
    feedbackUpdatedAt: null,
    requestedAt: "2026-12-01T09:00:00",
    canCancel: true,
    ...overrides,
  };
}

function cancelledVersion(item: ClientAppointment, reason: string): ClientAppointment {
  return {
    ...item,
    status: "CANCELLED",
    statusReason: reason,
    cancelledBy: "CLIENT",
    canCancel: false,
  };
}

// Answers the bookings list, the features list and the cancel request.
function stubApi(
  list: ClientAppointment[],
  cancel?: (id: string, body: { reason: string }) => Promise<unknown>
) {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const address = String(url);

    if (address.includes("/api/appointments/mine")) {
      return jsonResponse(list);
    }
    if (address.includes("/cancel") && cancel) {
      const id = address.split("/api/appointments/")[1].split("/")[0];
      return cancel(id, JSON.parse(String(init?.body ?? "{}")));
    }
    if (address.includes("/api/features")) {
      return jsonResponse([]);
    }
    return jsonResponse([]);
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function cancelCalls(fetchMock: ReturnType<typeof vi.fn>) {
  return fetchMock.mock.calls.filter(([url]) => String(url).includes("/cancel"));
}

async function openDialog(index = 0) {
  const buttons = await screen.findAllByRole("button", { name: "Cancel Booking" });
  await userEvent.click(buttons[index]);
  return screen.findByRole("dialog", { name: "Cancel Booking" });
}

beforeEach(() => {
  localStorage.setItem("authToken", "client-token");

  // jsdom has no real modal dialog, so a small stand-in opens and closes it.
  HTMLDialogElement.prototype.showModal = function showModal(this: HTMLDialogElement) {
    this.setAttribute("open", "");
  };
  HTMLDialogElement.prototype.close = function close(this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  };
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  localStorage.clear();
});

describe("My Bookings: the Cancel Booking button", () => {
  it("shows the button on a booking the customer may cancel", async () => {
    stubApi([booking()]);
    renderApp("/my-bookings", <MyBookings />);

    expect(await screen.findByRole("button", { name: "Cancel Booking" })).toBeInTheDocument();
  });

  it("does not show the button when the server says the booking cannot be cancelled", async () => {
    stubApi([booking({ canCancel: false })]);
    renderApp("/my-bookings", <MyBookings />);

    await screen.findByText("Confirmed");

    expect(screen.queryByRole("button", { name: "Cancel Booking" })).not.toBeInTheDocument();
  });

  it("does not show the button on a cancelled or declined booking", async () => {
    stubApi([
      booking({ id: 1, status: "CANCELLED", canCancel: false, statusReason: "Busy" }),
      booking({ id: 2, status: "DECLINED", canCancel: false, statusReason: "No slot" }),
    ]);
    renderApp("/my-bookings", <MyBookings />);

    await screen.findByText("Cancelled");

    expect(screen.queryByRole("button", { name: "Cancel Booking" })).not.toBeInTheDocument();
  });

  it("shows one button for each booking that can be cancelled", async () => {
    stubApi([
      booking({ id: 1 }),
      booking({ id: 2, status: "REQUESTED" }),
      booking({ id: 3, canCancel: false }),
    ]);
    renderApp("/my-bookings", <MyBookings />);

    expect(await screen.findAllByRole("button", { name: "Cancel Booking" })).toHaveLength(2);
  });
});

describe("My Bookings: the Cancel Booking popup", () => {
  it("opens with the booking time, a required reason box and the daily limit", async () => {
    stubApi([booking()]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();

    expect(within(dialog).getByRole("heading", { name: "Cancel Booking" })).toBeInTheDocument();
    expect(within(dialog).getByText(formatDateTime("2026-12-10T10:00:00"))).toBeInTheDocument();
    expect(within(dialog).getByLabelText("Reason for cancelling (required)")).toBeInTheDocument();
    expect(within(dialog).getByText(/up to 2 bookings per day/)).toBeInTheDocument();
  });

  it("limits the reason to 500 characters", async () => {
    stubApi([booking()]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();

    expect(within(dialog).getByLabelText("Reason for cancelling (required)")).toHaveAttribute(
      "maxlength",
      "500"
    );
  });

  it("calls a confirmed booking a booking", async () => {
    stubApi([booking({ status: "CONFIRMED" })]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();

    expect(within(dialog).getByRole("button", { name: "Yes, cancel booking" })).toBeInTheDocument();
  });

  it("calls a requested booking a booking request", async () => {
    stubApi([booking({ status: "REQUESTED" })]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();

    expect(within(dialog).getByText(/cancel the booking request on/)).toBeInTheDocument();
    expect(
      within(dialog).getByRole("button", { name: "Yes, cancel booking request" })
    ).toBeInTheDocument();
  });

  it("closes with Keep booking, sends nothing and gives the focus back to the button", async () => {
    const fetchMock = stubApi([booking()]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "Changed my mind");
    await userEvent.click(within(dialog).getByRole("button", { name: "Keep booking" }));

    expect(screen.queryByRole("dialog", { name: "Cancel Booking" })).not.toBeInTheDocument();
    expect(cancelCalls(fetchMock)).toHaveLength(0);
    expect(screen.getByRole("button", { name: "Cancel Booking" })).toHaveFocus();
    expect(screen.getByText("Confirmed")).toBeInTheDocument();
  });
});

describe("My Bookings: the reason is required", () => {
  it("asks for a reason when the box is empty and sends nothing", async () => {
    const fetchMock = stubApi([booking()]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "Please enter a reason for cancelling."
    );
    expect(within(dialog).getByLabelText(/Reason for cancelling/)).toHaveAttribute(
      "aria-invalid",
      "true"
    );
    expect(cancelCalls(fetchMock)).toHaveLength(0);
    expect(dialog).toHaveAttribute("open");
  });

  it("does not accept a reason made only of spaces", async () => {
    const fetchMock = stubApi([booking()]);
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "     ");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "Please enter a reason for cancelling."
    );
    expect(cancelCalls(fetchMock)).toHaveLength(0);
  });
});

describe("My Bookings: cancelling", () => {
  it("sends the trimmed reason for the right booking with the client token", async () => {
    const item = booking({ id: 7 });
    const fetchMock = stubApi([item], (_id, body) =>
      jsonResponse(cancelledVersion(item, body.reason))
    );
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "  I am sick  ");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    await waitFor(() => expect(cancelCalls(fetchMock)).toHaveLength(1));

    const [url, init] = cancelCalls(fetchMock)[0];
    expect(String(url)).toContain("/api/appointments/7/cancel");
    expect(init?.method).toBe("POST");
    expect(JSON.parse(String(init?.body))).toEqual({ reason: "I am sick" });
    expect(init?.headers).toMatchObject({ Authorization: "Bearer client-token" });
  });

  it("closes the popup, shows the notice and the Cancelled status", async () => {
    const item = booking();
    stubApi([item], (_id, body) => jsonResponse(cancelledVersion(item, body.reason)));
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "I am sick");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    const notice = await screen.findByRole("status");

    expect(notice).toHaveTextContent(
      `Your booking on ${formatDateTime("2026-12-10T10:00:00")} is cancelled.`
    );
    expect(screen.queryByRole("dialog", { name: "Cancel Booking" })).not.toBeInTheDocument();
    expect(screen.getByText("Cancelled")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancel Booking" })).not.toBeInTheDocument();
  });

  it("shows the customer's own reason after the booking is cancelled", async () => {
    const item = booking();
    stubApi([item], (_id, body) => jsonResponse(cancelledVersion(item, body.reason)));
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "I am sick");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    expect(await screen.findByText("Your reason for cancelling:")).toBeInTheDocument();
    expect(screen.getByText("I am sick")).toBeInTheDocument();
  });

  it("changes only the booking that was cancelled", async () => {
    const first = booking({ id: 1 });
    const second = booking({ id: 2, startsAt: "2026-12-12T14:00:00", endsAt: "2026-12-12T15:00:00" });
    stubApi([first, second], (id, body) =>
      jsonResponse(cancelledVersion(id === "1" ? first : second, body.reason))
    );
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog(0);
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "Busy");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    await screen.findByText("Cancelled");

    expect(screen.getByText("Confirmed")).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "Cancel Booking" })).toHaveLength(1);
  });

  it("removes the old notice when the customer starts another cancellation", async () => {
    const first = booking({ id: 1 });
    const second = booking({ id: 2, startsAt: "2026-12-12T14:00:00", endsAt: "2026-12-12T15:00:00" });
    stubApi([first, second], (id, body) =>
      jsonResponse(cancelledVersion(id === "1" ? first : second, body.reason))
    );
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog(0);
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "Busy");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));
    await screen.findByRole("status");

    await openDialog(0);

    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });
});

describe("My Bookings: when the server refuses", () => {
  it("shows the daily limit message, keeps the popup open and keeps the reason", async () => {
    const item = booking();
    stubApi([item], () =>
      jsonResponse({ message: "You can cancel at most 2 bookings a day." }, false, 429)
    );
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "Busy");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "You can cancel at most 2 bookings a day."
    );
    expect(dialog).toHaveAttribute("open");
    expect(within(dialog).getByLabelText(/Reason for cancelling/)).toHaveValue("Busy");
    expect(within(dialog).getByRole("button", { name: "Yes, cancel booking" })).toBeEnabled();
    expect(screen.getByText("Confirmed")).toBeInTheDocument();
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });

  it("shows the message when the booking has already started", async () => {
    stubApi([booking()], () =>
      jsonResponse({ message: "This booking has already started." }, false, 409)
    );
    renderApp("/my-bookings", <MyBookings />);

    const dialog = await openDialog();
    await userEvent.type(within(dialog).getByLabelText(/Reason for cancelling/), "Busy");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yes, cancel booking" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "This booking has already started."
    );
  });
});
