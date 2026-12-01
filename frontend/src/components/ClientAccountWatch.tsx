import { useEffect, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { apiUrl } from "../api/api";
import {
  ACCOUNT_DISABLED_EVENT,
  announceAccountDisabled,
  isAccountDisabledBody,
  readDisabledNotice,
} from "../api/accountStatus";
import type { AccountDisabledDetail } from "../api/accountStatus";
import AccountDisabledDialog from "./AccountDisabledDialog";

// The client portal pages.
const CLIENT_PAGES = new Set(["/client-dashboard", "/my-bookings", "/intake"]);

/*
 * UC-18: a customer who is signed in when the administrator disables their
 * account sees the "Please contact the administrator" popup as soon as:
 *   - any request answers "account disabled" (contentApi sends the event), or
 *   - they open a client portal page (checked here with /api/auth/me).
 * OK opens the Contact page. The backend blocks every request anyway; this is
 * only so the customer is told what happened.
 */
export default function ClientAccountWatch() {
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const [shown, setShown] = useState<{ notice: string | null } | null>(null);

  useEffect(() => {
    const onDisabled = (event: Event) => {
      const detail = (event as CustomEvent<AccountDisabledDetail>).detail;
      setShown({ notice: detail?.notice ?? null });
    };

    window.addEventListener(ACCOUNT_DISABLED_EVENT, onDisabled);

    return () => window.removeEventListener(ACCOUNT_DISABLED_EVENT, onDisabled);
  }, []);

  useEffect(() => {
    const token = localStorage.getItem("authToken");

    if (!CLIENT_PAGES.has(pathname) || !token) return;

    let cancelled = false;

    void (async () => {
      try {
        const response = await fetch(apiUrl("/api/auth/me"), {
          headers: { Authorization: `Bearer ${token}` },
        });

        if (cancelled || response.status !== 403) return;

        const body: unknown = await response.json().catch(() => null);

        if (!cancelled && isAccountDisabledBody(response.status, body)) {
          announceAccountDisabled(readDisabledNotice(body));
        }
      } catch {
        // A network problem is shown by the page itself.
      }
    })();

    return () => {
      cancelled = true;
    };
  }, [pathname]);

  if (!shown) return null;

  return (
    <AccountDisabledDialog
      notice={shown.notice}
      onOk={() => {
        setShown(null);
        navigate("/contact");
      }}
    />
  );
}
