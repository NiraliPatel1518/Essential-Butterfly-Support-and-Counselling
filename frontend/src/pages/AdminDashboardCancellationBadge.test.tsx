import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { screen, within } from "@testing-library/react";
import AdminDashboard from "./AdminDashboard";
import { renderApp, jsonResponse } from "../test/render";

/*
 * UC-19: the badge on the dashboard link "Manage Appointments".
 * It counts the customer cancellations that the administrator has not seen yet.
 * Seen ids are kept in this browser (localStorage).
 */

const SEEN_KEY = "adminSeenClientCancellations";

// Answers the cancellation ids. Everything else gets an empty list.
function stubCancellations(reply: () => Promise<unknown>) {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    void init;
    return /\/api\/admin\/appointments\/client-cancellations$/.test(String(url))
      ? reply()
      : jsonResponse([]);
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

async function manageLink() {
  return screen.findByRole("link", { name: /Manage Appointments/ });
}

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem("adminToken", "admin-token");
});

afterEach(() => {
  vi.unstubAllGlobals();
  localStorage.clear();
});

describe("AdminDashboard: new cancellations badge", () => {
  it("shows how many new cancellations there are", async () => {
    stubCancellations(() => jsonResponse([4, 9, 12]));
    renderApp("/admin-dashboard", <AdminDashboard />);

    const link = await manageLink();

    expect(await within(link).findByText(/3 new cancellations/)).toBeInTheDocument();
  });

  it("says cancellation, not cancellations, when there is one", async () => {
    stubCancellations(() => jsonResponse([4]));
    renderApp("/admin-dashboard", <AdminDashboard />);

    const link = await manageLink();

    expect(await within(link).findByText(/1 new cancellation$/)).toBeInTheDocument();
  });

  it("does not count cancellations the administrator has already seen", async () => {
    localStorage.setItem(SEEN_KEY, JSON.stringify([4, 9]));
    stubCancellations(() => jsonResponse([4, 9, 12]));
    renderApp("/admin-dashboard", <AdminDashboard />);

    const link = await manageLink();

    expect(await within(link).findByText(/1 new cancellation$/)).toBeInTheDocument();
  });

  it("shows no badge when every cancellation has been seen", async () => {
    localStorage.setItem(SEEN_KEY, JSON.stringify([4, 9]));
    const fetchMock = stubCancellations(() => jsonResponse([4, 9]));
    renderApp("/admin-dashboard", <AdminDashboard />);

    const link = await manageLink();
    await vi.waitFor(() =>
      expect(
        fetchMock.mock.calls.some(([url]) => String(url).includes("client-cancellations"))
      ).toBe(true)
    );

    expect(within(link).queryByText(/new cancellation/)).not.toBeInTheDocument();
  });

  it("shows no badge when there are no cancellations", async () => {
    stubCancellations(() => jsonResponse([]));
    renderApp("/admin-dashboard", <AdminDashboard />);

    const link = await manageLink();

    expect(within(link).queryByText(/new cancellation/)).not.toBeInTheDocument();
  });

  it("still shows the link, without a badge, when the server cannot answer", async () => {
    stubCancellations(() => jsonResponse({ message: "Server error" }, false, 500));
    renderApp("/admin-dashboard", <AdminDashboard />);

    const link = await manageLink();

    expect(link).toHaveAttribute("href", "/admin-appointments");
    expect(within(link).queryByText(/new cancellation/)).not.toBeInTheDocument();
  });

  it("asks the server with the administrator token", async () => {
    const fetchMock = stubCancellations(() => jsonResponse([]));
    renderApp("/admin-dashboard", <AdminDashboard />);

    await manageLink();
    await vi.waitFor(() =>
      expect(
        fetchMock.mock.calls.some(([url]) => String(url).includes("client-cancellations"))
      ).toBe(true)
    );

    const call = fetchMock.mock.calls.find(([url]) =>
      String(url).includes("client-cancellations")
    )!;

    expect(call[1]?.headers).toMatchObject({ Authorization: "Bearer admin-token" });
  });
});
