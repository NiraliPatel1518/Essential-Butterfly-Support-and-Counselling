import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import AdminAppointmentCard from "./AdminAppointmentCard";
import type { AdminAppointment } from "../api/appointmentApi";
import { formatDateTime } from "../utils/appointmentFormat";

/*
 * UC-19: what the administrator sees on a booking that the customer cancelled.
 * The customer's reason opens in a popup. A booking that the administrator
 * cancelled keeps the old "Reason for cancelling" line.
 */

function appointment(overrides: Partial<AdminAppointment> = {}): AdminAppointment {
  return {
    id: 5,
    status: "CANCELLED",
    startsAt: "2026-12-10T10:00:00",
    endsAt: "2026-12-10T11:00:00",
    clientName: "Ava Client",
    clientEmail: "ava@test.com",
    clientPhone: "+14165550100",
    statusReason: "I am sick",
    cancelledBy: "CLIENT",
    meetingLink: null,
    invitationSentAt: null,
    calendarEventAdded: false,
    feedback: null,
    feedbackUpdatedAt: null,
    privateNotes: null,
    requestedAt: "2026-12-01T09:00:00",
    started: false,
    canCancel: false,
    feedbackDue: false,
    ...overrides,
  };
}

function show(item: AdminAppointment) {
  render(
    <AdminAppointmentCard
      appointment={item}
      scope="test"
      onChanged={vi.fn()}
      onFailure={vi.fn()}
    />
  );
}

beforeEach(() => {
  localStorage.setItem("adminToken", "admin-token");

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

describe("AdminAppointmentCard: a booking the customer cancelled", () => {
  it("says the customer cancelled it and offers the reason", () => {
    show(appointment());

    expect(screen.getByText("Cancelled by")).toBeInTheDocument();
    expect(screen.getByText(/The customer/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancellation Reason" })).toBeInTheDocument();
    expect(screen.getByText("Cancelled")).toBeInTheDocument();
  });

  it("does not show the reason on the card before the button is pressed", () => {
    show(appointment());

    expect(screen.queryByText("I am sick")).not.toBeInTheDocument();
    expect(screen.queryByText("Reason for cancelling")).not.toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("opens the reason in a popup with the client name and the booking time", async () => {
    show(appointment());

    await userEvent.click(screen.getByRole("button", { name: "Cancellation Reason" }));

    const popup = await screen.findByRole("dialog", { name: "Cancellation Reason" });

    expect(
      within(popup).getByText(
        `Ava Client cancelled the appointment on ${formatDateTime("2026-12-10T10:00:00")}.`
      )
    ).toBeInTheDocument();
    expect(within(popup).getByText("I am sick")).toBeInTheDocument();
  });

  it("closes the popup with Close", async () => {
    show(appointment());

    await userEvent.click(screen.getByRole("button", { name: "Cancellation Reason" }));
    const popup = await screen.findByRole("dialog", { name: "Cancellation Reason" });
    await userEvent.click(within(popup).getByRole("button", { name: "Close" }));

    expect(screen.queryByRole("dialog", { name: "Cancellation Reason" })).not.toBeInTheDocument();
    expect(screen.queryByText("I am sick")).not.toBeInTheDocument();
  });

  it("has no Cancel appointment button, because it is already cancelled", () => {
    show(appointment());

    expect(screen.queryByRole("button", { name: "Cancel appointment" })).not.toBeInTheDocument();
  });
});

describe("AdminAppointmentCard: other cancelled and declined bookings", () => {
  it("shows the plain reason when the administrator cancelled it", () => {
    show(appointment({ cancelledBy: "ADMIN", statusReason: "Clinic closed" }));

    expect(screen.getByText("Reason for cancelling")).toBeInTheDocument();
    expect(screen.getByText("Clinic closed")).toBeInTheDocument();
    expect(screen.queryByText("Cancelled by")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancellation Reason" })).not.toBeInTheDocument();
  });

  it("shows the plain reason when cancelledBy is not set (an older booking)", () => {
    show(appointment({ cancelledBy: null, statusReason: "Old reason" }));

    expect(screen.getByText("Reason for cancelling")).toBeInTheDocument();
    expect(screen.getByText("Old reason")).toBeInTheDocument();
    expect(screen.queryByText("Cancelled by")).not.toBeInTheDocument();
  });

  it("shows the plain reason on a declined request", () => {
    show(appointment({ status: "DECLINED", cancelledBy: null, statusReason: "Fully booked" }));

    expect(screen.getByText("Reason for declining")).toBeInTheDocument();
    expect(screen.queryByText("Cancelled by")).not.toBeInTheDocument();
  });

  it("shows no cancel information on a booking that is not cancelled", () => {
    show(appointment({ status: "CONFIRMED", cancelledBy: null, statusReason: null, canCancel: true }));

    expect(screen.queryByText("Cancelled by")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancellation Reason" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel appointment" })).toBeInTheDocument();
  });
});
