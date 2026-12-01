import { useEffect, useRef } from "react";
import { ACCOUNT_DISABLED_MESSAGE } from "../api/accountStatus";
import "./AccountDisabledDialog.css";

/*
 * UC-18: the popup a disabled customer sees ("Please contact the
 * administrator"). When disabling the account cancelled appointments, the
 * "Dear ..." notice is shown under it. OK (or Escape) calls onOk, which opens
 * the Contact page.
 */
export default function AccountDisabledDialog({
  notice,
  onOk,
}: {
  notice: string | null;
  onOk: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const done = useRef(false);

  useEffect(() => {
    const dialog = ref.current;

    if (!dialog || dialog.open) return;

    if (typeof dialog.showModal === "function") {
      dialog.showModal();
    } else {
      dialog.setAttribute("open", "");
    }
  }, []);

  // OK and Escape both lead to the Contact page, once.
  const finish = () => {
    if (done.current) return;
    done.current = true;
    onOk();
  };

  return (
    <dialog
      ref={ref}
      className="account-disabled-dialog"
      aria-labelledby="account-disabled-title"
      aria-describedby="account-disabled-text"
      onClose={finish}
    >
      <h2 id="account-disabled-title">{ACCOUNT_DISABLED_MESSAGE}</h2>

      <div id="account-disabled-text">
        <p>Your account has been disabled, so you cannot sign in right now.</p>
        {notice && <p className="account-disabled-notice">{notice}</p>}
      </div>

      <button
        type="button"
        className="account-disabled-ok"
        onClick={() => {
          if (ref.current?.open && typeof ref.current.close === "function") {
            ref.current.close();
          }
          finish();
        }}
        autoFocus
      >
        OK
      </button>
    </dialog>
  );
}
