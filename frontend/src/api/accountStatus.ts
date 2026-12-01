/*
 * UC-18: what the website does when the backend says the client's account is
 * disabled (HTTP 403 with error.name "AccountDisabledException").
 *
 * The client is signed out on this device and an "account-disabled" event is
 * sent; ClientAccountWatch (in App) shows the "Please contact the
 * administrator" popup, whose OK button opens the Contact page.
 */

export const ACCOUNT_DISABLED_ERROR = "AccountDisabledException";
export const ACCOUNT_DISABLED_EVENT = "account-disabled";
export const ACCOUNT_DISABLED_MESSAGE = "Please contact the administrator.";

export type AccountDisabledDetail = {
  notice: string | null;
};

type ErrorBody = {
  message?: string;
  data?: { notice?: unknown } | null;
  error?: { name?: unknown } | null;
};

// The "Dear ..." notice from a disabled-account answer, or null.
export function readDisabledNotice(body: unknown): string | null {
  const notice = (body as ErrorBody | null)?.data?.notice;
  return typeof notice === "string" && notice.trim() ? notice : null;
}

export function isAccountDisabledBody(status: number, body: unknown): boolean {
  return (
    status === 403 &&
    (body as ErrorBody | null)?.error?.name === ACCOUNT_DISABLED_ERROR
  );
}

export function announceAccountDisabled(notice: string | null = null) {
  localStorage.removeItem("authToken");
  window.dispatchEvent(new Event("auth-changed"));
  window.dispatchEvent(
    new CustomEvent<AccountDisabledDetail>(ACCOUNT_DISABLED_EVENT, {
      detail: { notice },
    })
  );
}
