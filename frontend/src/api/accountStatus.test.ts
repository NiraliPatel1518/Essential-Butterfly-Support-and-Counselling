import { describe, it, expect, vi, beforeEach } from "vitest";
import {
  ACCOUNT_DISABLED_ERROR,
  ACCOUNT_DISABLED_EVENT,
  ACCOUNT_DISABLED_MESSAGE,
  announceAccountDisabled,
  isAccountDisabledBody,
  readDisabledNotice,
} from "./accountStatus";
import type { AccountDisabledDetail } from "./accountStatus";

/*
 * Tests for accountStatus.ts (UC-18).
 *
 * This is how the website notices that the administrator disabled the signed-in client's account.
 * It checks that:
 *   - Only a 403 whose error name is AccountDisabledException counts as "account disabled".
 *   - The "Dear ..." notice is read from the answer, and bad shapes give null.
 *   - Announcing signs the client out on this device and sends one event with the notice.
 */

beforeEach(() => {
  localStorage.clear();
});

describe("isAccountDisabledBody", () => {
  const body = { error: { name: ACCOUNT_DISABLED_ERROR } };

  /*
   * Checks: A 403 with the right error name is recognised.
   * How:    Pass status 403 and the error name AccountDisabledException.
   */
  it("recognises a 403 with the AccountDisabledException error name", () => {
    expect(isAccountDisabledBody(403, body)).toBe(true);
  });

  /*
   * Checks: Other statuses and other error names are not recognised.
   * How:    The same body with 401, 200 and 500, and a 403 with another error name, null or a text.
   */
  it("ignores other statuses and other errors", () => {
    expect(isAccountDisabledBody(401, body)).toBe(false);
    expect(isAccountDisabledBody(200, body)).toBe(false);
    expect(isAccountDisabledBody(500, body)).toBe(false);
    expect(isAccountDisabledBody(403, { error: { name: "AccessDenied" } })).toBe(false);
    expect(isAccountDisabledBody(403, null)).toBe(false);
    expect(isAccountDisabledBody(403, "text")).toBe(false);
    expect(isAccountDisabledBody(403, {})).toBe(false);
  });
});

describe("readDisabledNotice", () => {
  /*
   * Checks: The notice text is returned when it is a real text.
   * How:    A body with data.notice.
   */
  it("returns the notice text", () => {
    expect(readDisabledNotice({ data: { notice: "Dear Ava, your access has been disabled." } }))
      .toBe("Dear Ava, your access has been disabled.");
  });

  /*
   * Checks: A missing, empty, blank or wrong notice gives null.
   * How:    Several bad bodies: no data, null data, empty text, spaces only, a number, null body.
   */
  it("returns null when there is no usable notice", () => {
    expect(readDisabledNotice({})).toBeNull();
    expect(readDisabledNotice({ data: null })).toBeNull();
    expect(readDisabledNotice({ data: { notice: "" } })).toBeNull();
    expect(readDisabledNotice({ data: { notice: "   " } })).toBeNull();
    expect(readDisabledNotice({ data: { notice: 5 } })).toBeNull();
    expect(readDisabledNotice(null)).toBeNull();
  });
});

describe("announceAccountDisabled", () => {
  /*
   * Checks: The client is signed out on this device.
   * How:    Save a client token, announce, and check the token is gone and "auth-changed" was sent.
   */
  it("removes the client token and tells the navbar", () => {
    localStorage.setItem("authToken", "client-token");
    const changed = vi.fn();
    window.addEventListener("auth-changed", changed);

    announceAccountDisabled();

    window.removeEventListener("auth-changed", changed);
    expect(localStorage.getItem("authToken")).toBeNull();
    expect(changed).toHaveBeenCalledTimes(1);
  });

  /*
   * Checks: One "account-disabled" event is sent, with the notice.
   * How:    Listen for the event, announce with a notice and without, and read the detail.
   */
  it("sends the account-disabled event with the notice", () => {
    const details: Array<AccountDisabledDetail | null> = [];
    const listener = (event: Event) =>
      details.push((event as CustomEvent<AccountDisabledDetail>).detail);
    window.addEventListener(ACCOUNT_DISABLED_EVENT, listener);

    announceAccountDisabled("Dear Ava, ...");
    announceAccountDisabled();

    window.removeEventListener(ACCOUNT_DISABLED_EVENT, listener);
    expect(details).toEqual([{ notice: "Dear Ava, ..." }, { notice: null }]);
  });

  /*
   * Checks: The administrator's token is not touched.
   * How:    Save an admin token, announce, and check it is still there.
   */
  it("does not sign out an administrator", () => {
    localStorage.setItem("adminToken", "admin-token");

    announceAccountDisabled();

    expect(localStorage.getItem("adminToken")).toBe("admin-token");
  });

  /*
   * Checks: The popup text constant is the agreed sentence.
   * How:    Compare with "Please contact the administrator."
   */
  it("uses the agreed message", () => {
    expect(ACCOUNT_DISABLED_MESSAGE).toBe("Please contact the administrator.");
  });
});
