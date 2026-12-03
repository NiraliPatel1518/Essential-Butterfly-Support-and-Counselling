import { render, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import App from "./App";
import { jsonResponse } from "./test/render";

// Exercise the real route table as a signed-out visitor, with published features on.
const pages: [string, RegExp, string?][] = [
  ["/", /support to help/i], ["/about", /lived experience/i],
  ["/services", /support shaped/i], ["/contact", /love to hear/i],
  ["/resources", /resource/i], ["/memory-wall", /memory wall/i],
  ["/appointments", /available appointments/i], ["/updates", /updates from/i],
  ["/testimonials", /stories from/i], ["/newsletter/unsubscribe", /newsletter preferences/i],
  ["/login", /support starts/i], ["/signup", /create your/i],
  ["/forgot-password", /forgot your password/i], ["/reset-password", /reset your password/i],
  ["/admin-login", /support starts/i, "/login"],
  ["/admin/forgot-password", /forgot your password/i, "/forgot-password"],
  ["/admin/reset-password", /reset your password/i, "/reset-password"],
  ["/privacy", /privacy/i], ["/terms", /terms of use/i], ["/sitemap", /site map/i],
  ["/accessibility", /accessibility/i], ["/no-such-page", /find your way/i],
];
for (const path of ["/client-dashboard", "/admin-dashboard", "/admin-customers",
  "/admin-memory-wall", "/admin-appointments", "/my-bookings", "/intake", "/updates/123"]) {
  pages.push([path, /support starts/i, "/login"]);
}
test.each(pages)("opens %s at its intended destination", async (path, title, destination) => {
  vi.spyOn(window, "scrollTo").mockImplementation(() => {});
  vi.stubGlobal("fetch", vi.fn((url: unknown) => jsonResponse(
    String(url).endsWith("/api/features")
      ? ["APPOINTMENTS","MEMORY_WALL","TESTIMONIALS","UPDATES","INTAKE","ABOUT","SERVICES","CONTACT","NEWSLETTER"]
        .map(featureKey => ({featureKey, enabled:true}))
      : []
  )));
  window.history.replaceState({}, "", path);
  render(<App />);
  expect(await screen.findByRole("heading", {level:1, name:title})).toBeVisible();
  expect(window.location.pathname).toBe(destination ?? path);
});
