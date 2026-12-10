import { useCallback, useEffect, useRef, useState } from "react";
import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import {
  ApiError,
  deleteCustomer,
  disableCustomer,
  enableCustomer,
  fetchCustomers,
  fetchUpcomingAppointments,
  notifyCustomerEnabled,
} from "../api/customerAccountApi";
import type {
  CustomerAccount,
  CustomerActionResult,
  UpcomingAppointment,
} from "../api/customerAccountApi";
import { FRIENDLY_SERVER_ERROR } from "../api/contentApi";
import { useAdminSession } from "../hooks/useAdminSession";
import { formatDateTime, parseLocal } from "../utils/appointmentFormat";
import "./Dashboard.css";
import "./AdminCustomers.css";

/*
 * UC-18 Administrator manages customer accounts.
 *
 * A table of every customer (name, email, account created, status, action).
 * "Take Action →" opens a popup on the same page:
 *   - Active:   Disable Account, Delete Account (+ Notify customer after enabling)
 *   - Disabled: Enable Account, Delete Account
 * Every change is confirmed first. When the customer has upcoming appointments,
 * a second alert says they will be cancelled; nothing changes until the
 * administrator confirms that too.
 */

type Kind = "disable" | "enable" | "delete" | "notify";

type Step =
  | { name: "choose" }
  | { name: "confirm"; kind: Kind }
  | { name: "appointments"; kind: "disable" | "delete"; upcoming: UpcomingAppointment[] };

type Action = {
  customer: CustomerAccount;
  step: Step;
  busy: boolean;
  problem: string;
};

function messageOf(error: unknown): string {
  return error instanceof ApiError ? error.message : FRIENDLY_SERVER_ERROR;
}

function createdLabel(value: string): string {
  return parseLocal(value).toLocaleDateString("en-CA", { dateStyle: "medium" });
}

function appointmentLine(appointment: UpcomingAppointment): string {
  return appointment.status === "CONFIRMED"
    ? `a confirmed appointment on ${formatDateTime(appointment.startsAt)}`
    : `an appointment requested for ${formatDateTime(appointment.startsAt)}`;
}

// A pop-up window (native <dialog>): focus stays inside and Escape closes it.
function Modal({
  title,
  labelId,
  onClose,
  children,
}: {
  title: string;
  labelId: string;
  onClose: () => void;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;

    if (!dialog || dialog.open) return;

    if (typeof dialog.showModal === "function") {
      dialog.showModal();
    } else {
      dialog.setAttribute("open", "");
    }
  }, []);

  return (
    <dialog
      ref={ref}
      className="ac-modal"
      aria-labelledby={labelId}
      onClose={onClose}
    >
      <div className="ac-modal-head">
        <h2 id={labelId}>{title}</h2>

        <button type="button" className="ac-secondary" onClick={onClose}>
          Close
        </button>
      </div>

      {children}
    </dialog>
  );
}

function AdminCustomers() {
  const handleExpiredSession = useAdminSession();

  const [customers, setCustomers] = useState<CustomerAccount[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [warning, setWarning] = useState("");

  const [action, setAction] = useState<Action | null>(null);

  const openerRef = useRef<HTMLElement | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError("");

    try {
      setCustomers(await fetchCustomers());
    } catch (caught) {
      if (handleExpiredSession(caught)) return;
      setError(messageOf(caught));
    } finally {
      setLoading(false);
    }
  }, [handleExpiredSession]);

  useEffect(() => {
    void load();
  }, [load]);

  // ---------------------------------------------------------------- popup

const open = (customer: CustomerAccount, button: HTMLElement, kind: Kind) => {
  openerRef.current = button;
  setNotice("");
  setWarning("");
  setAction({
    customer,
    step: { name: "confirm", kind },
    busy: false,
    problem: "",
  });
};

  // Cancel / Close / Escape: nothing is changed.
  const close = () => {
    setAction(null);
    openerRef.current?.focus();
  };

  const update = (changes: Partial<Action>) => {
    setAction((current) => (current ? { ...current, ...changes } : current));
  };

  const choose = (kind: Kind) => {
    update({ step: { name: "confirm", kind }, problem: "" });
  };

  const finished = (text: string, result: CustomerActionResult) => {
    setAction(null);
    setNotice(text);
    setWarning(result.warning ?? "");
    openerRef.current = null;
    void load();
  };

  const run = async (
    kind: Kind,
    customer: CustomerAccount,
    appointmentIds: number[]
  ) => {
    update({ busy: true, problem: "" });

    const name = customer.fullName;
    const cancelled = appointmentIds.length;
    const freed =
      cancelled === 0
        ? ""
        : ` ${cancelled} upcoming appointment${cancelled === 1 ? " was" : "s were"} cancelled.`;

    try {
      if (kind === "disable") {
        finished(
          `${name}'s account is disabled. They can no longer sign in.${freed}`,
          await disableCustomer(customer.id, appointmentIds)
        );
      } else if (kind === "delete") {
        finished(
          `${name}'s account was permanently deleted.${freed}`,
          await deleteCustomer(customer.id, appointmentIds)
        );
      } else if (kind === "enable") {
        finished(
          `${name}'s account is enabled. Cancelled appointments are not restored. Use "Take Action → Notify customer" to email them.`,
          await enableCustomer(customer.id)
        );
      } else {
        finished(
          `${name} was emailed that their account is enabled.`,
          await notifyCustomerEnabled(customer.id)
        );
      }
    } catch (caught) {
      if (handleExpiredSession(caught)) return;

      // The appointments changed after the alert: show the new list.
      if (
        caught instanceof ApiError &&
        caught.status === 409 &&
        (kind === "disable" || kind === "delete")
      ) {
        try {
          const upcoming = await fetchUpcomingAppointments(customer.id);

          update({
            busy: false,
            problem: caught.message,
            step: upcoming.length
              ? { name: "appointments", kind, upcoming }
              : { name: "confirm", kind },
          });
          return;
        } catch {
          // fall through to the plain message
        }
      }

      update({ busy: false, problem: messageOf(caught) });
    }
  };

  // "Confirm" on the first confirmation popup.
  const confirm = async (kind: Kind, customer: CustomerAccount) => {
    if (kind === "enable" || kind === "notify") {
      await run(kind, customer, []);
      return;
    }

    update({ busy: true, problem: "" });

    try {
      const upcoming = await fetchUpcomingAppointments(customer.id);

      if (upcoming.length === 0) {
        await run(kind, customer, []);
        return;
      }

      update({ busy: false, step: { name: "appointments", kind, upcoming } });
    } catch (caught) {
      if (handleExpiredSession(caught)) return;
      update({ busy: false, problem: messageOf(caught) });
    }
  };

  // ------------------------------------------------------------- content

  const popup = () => {
    if (!action) return null;

    const { customer, step, busy, problem } = action;
    const name = customer.fullName;

    const problemLine = problem && (
      <p className="ac-error" role="alert">
        {problem}
      </p>
    );

    const cancelButton = (
      <button type="button" className="ac-secondary" onClick={close} disabled={busy}>
        Cancel
      </button>
    );

    if (step.name === "choose") {
      const disabled = customer.status === "DISABLED";

      return (
        <Modal title={`Take action: ${name}`} labelId="ac-choose-title" onClose={close}>
          <p className="ac-muted">{customer.email}</p>

          <div className="ac-options">
            {disabled ? (
              <button type="button" className="ac-primary" onClick={() => choose("enable")}>
                Enable Account
              </button>
            ) : (
              <button type="button" className="ac-warn" onClick={() => choose("disable")}>
                Disable Account
              </button>
            )}

            {customer.notifyPending && !disabled && (
              <button type="button" className="ac-primary" onClick={() => choose("notify")}>
                Notify customer
              </button>
            )}

            <button type="button" className="ac-danger" onClick={() => choose("delete")}>
              Delete Account
            </button>
          </div>

          <div className="ac-modal-actions">{cancelButton}</div>
        </Modal>
      );
    }

    if (step.name === "confirm") {
      const texts: Record<Kind, { title: string; body: string; button: string }> = {
        disable: {
          title: "Disable this account?",
          body: `${name} will not be able to sign in or use their portal until the account is enabled again.`,
          button: "Confirm",
        },
        enable: {
          title: "Enable this account?",
          body: `${name} will be able to sign in again with the same email address and password. Appointments cancelled while the account was disabled are not restored.`,
          button: "Confirm",
        },
        delete: {
          title: "Delete this account?",
          body: `${name}'s account will be permanently removed. This cannot be undone. Their past appointments stay in the appointment records without their name.`,
          button: "Confirm delete",
        },
        notify: {
          title: "Notify the customer?",
          body: `Would you like to notify the customer? ${name} will be emailed that their account is enabled and they can sign in with the same credentials.`,
          button: "Notify customer",
        },
      };

      const text = texts[step.kind];

      return (
        <Modal title={text.title} labelId="ac-confirm-title" onClose={close}>
          <p>{text.body}</p>

          {problemLine}

          <div className="ac-modal-actions">
            <button
              type="button"
              className={step.kind === "delete" ? "ac-danger" : "ac-primary"}
              onClick={() => void confirm(step.kind, customer)}
              disabled={busy}
            >
              {busy ? "Working…" : text.button}
            </button>

            {step.kind === "notify" ? (
              <button type="button" className="ac-secondary" onClick={close} disabled={busy}>
                No
              </button>
            ) : (
              cancelButton
            )}
          </div>
        </Modal>
      );
    }

    // step.name === "appointments": the second alert
    const verb = step.kind === "disable" ? "Disabling" : "Deleting";
    const many = step.upcoming.length > 1;

    return (
      <Modal title="Upcoming appointments will be cancelled" labelId="ac-appointments-title" onClose={close}>
        <p>
          {name} has {many ? "these upcoming appointments" : appointmentLine(step.upcoming[0])}.{" "}
          {verb} the account will automatically cancel {many ? "them" : "it"}, and the
          {many ? " slots" : " slot"} can be booked again on the public website (unless it
          is already too close to its start time).
        </p>

        {many && (
          <ul className="ac-appointments">
            {step.upcoming.map((appointment) => (
              <li key={appointment.id}>{appointmentLine(appointment)}</li>
            ))}
          </ul>
        )}

        <p className="ac-muted">
          {step.kind === "disable"
            ? `${name} will be emailed that the appointment${many ? "s are" : " is"} cancelled, and will see the same message when they try to sign in.`
            : "No email is sent, because the account is removed."}
        </p>

        <p>
          <strong>Would you like to confirm?</strong> Nothing changes until you do.
        </p>

        {problemLine}

        <div className="ac-modal-actions">
          <button
            type="button"
            className={step.kind === "delete" ? "ac-danger" : "ac-warn"}
            onClick={() =>
              void run(step.kind, customer, step.upcoming.map((a) => a.id))
            }
            disabled={busy}
          >
            {busy ? "Working…" : "Confirm"}
          </button>
          {cancelButton}
        </div>
      </Modal>
    );
  };

  return (
    <main className="dashboard-page ac-admin">
      <div className="dashboard-container">
        <p>
          <Link to="/admin-dashboard">← Back to the admin dashboard</Link>
        </p>

        <header className="dashboard-header">
          <div>
            <p className="dashboard-eyebrow">ESSENTIAL BUTTERFLY</p>
            <h1>Manage Customers</h1>
            <p className="dashboard-description">
              To manage a customer’s account, choose an action from the dropdown in their row, then select Review. No changes are made until you confirm
            </p>
          </div>

          <button
            type="button"
            className="dashboard-refresh"
            onClick={() => void load()}
            disabled={loading}
          >
            {loading ? "Refreshing…" : "Refresh"}
          </button>
        </header>

        <div aria-live="polite">
          {notice && (
            <p className="ac-banner ac-banner-ok" role="status">
              <span aria-hidden="true">✓ </span>
              {notice}
            </p>
          )}

          {warning && (
            <p className="ac-banner ac-banner-warn" role="status">
              <span aria-hidden="true">! </span>
              {warning}
            </p>
          )}
        </div>

        {error && (
          <p className="ac-banner ac-banner-error" role="alert">
            <span aria-hidden="true">✕ </span>
            {error}
          </p>
        )}

        {loading && customers.length === 0 && <p role="status">Loading customers…</p>}

        {!loading && !error && customers.length === 0 && (
          <p>There are no customer accounts yet.</p>
        )}

        {customers.length > 0 && (
          <div className="ac-table-wrap">
            <table className="ac-table">
              <caption className="sr-only">Customer accounts</caption>
              <thead>
                <tr>
                  <th scope="col">Full name</th>
                  <th scope="col">Email</th>
                  <th scope="col">Account created</th>
                  <th scope="col">Status</th>
                  <th scope="col">Action</th>
                </tr>
              </thead>
              <tbody>
                {customers.map((customer) => (
                  <tr key={customer.id}>
                    <th scope="row">{customer.fullName}</th>
                    <td>{customer.email}</td>
                    <td>{createdLabel(customer.createdAt)}</td>
                    <td>
                      <span className={`ac-status ac-status-${customer.status}`}>
                        <span aria-hidden="true">
                          {customer.status === "DISABLED" ? "⊘ " : "✓ "}
                        </span>
                        {customer.status === "DISABLED" ? "Disabled" : "Active"}
                      </span>
                      {!customer.emailVerified && (
                        <span className="ac-muted ac-note">Email not verified</span>
                      )}
                      {customer.notifyPending && customer.status === "ACTIVE" && (
                        <span className="ac-muted ac-note">Not notified yet</span>
                      )}
                    </td>
                    <td>
                     <form
  className="ac-account-action-form"
  onSubmit={(event) => {
    event.preventDefault();

    const form = event.currentTarget;
    const kind = new FormData(form).get("accountAction");
    const reviewButton = form.querySelector<HTMLButtonElement>(
      'button[type="submit"]'
    );

    if (!reviewButton) return;

    if (
      kind === "delete" ||
      (kind === "disable" && customer.status === "ACTIVE") ||
      (kind === "enable" && customer.status === "DISABLED") ||
      (kind === "notify" &&
        customer.status === "ACTIVE" &&
        customer.notifyPending)
    ) {
      open(customer, reviewButton, kind);
    }
  }}
>
  <label htmlFor={`account-action-${customer.id}`}>
    Manage account
    <span className="sr-only"> for {customer.fullName}</span>
  </label>

  <select
    key={`${customer.id}-${customer.status}-${customer.notifyPending}`}
    id={`account-action-${customer.id}`}
    name="accountAction"
    defaultValue=""
    required
  >
    <option value="" disabled>Choose an action</option>

    {customer.status === "ACTIVE" && (
      <option value="disable">Disable account</option>
    )}

    {customer.status === "DISABLED" && (
      <option value="enable">Enable account</option>
    )}

    {customer.status === "ACTIVE" && customer.notifyPending && (
      <option value="notify">Notify customer</option>
    )}

    <option value="delete">Delete account</option>
  </select>

  <button type="submit" className="ac-review-action">
    Review<span className="sr-only"> action for {customer.fullName}</span>
  </button>
</form>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {popup()}
    </main>
  );
}

export default AdminCustomers;
