import { useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import {
  ApiError,
  cancelMyAppointment,
  fetchMyAppointments,
} from "../api/appointmentApi";
import type { ClientAppointment } from "../api/appointmentApi";
import { usePublicFeatures } from "../context/PublicFeatureContext";
import {
  STATUS_LABELS,
  formatDateTime,
  formatRange,
} from "../utils/appointmentFormat";
import "./ClientAppointments.css";
import "./MyBookingsDesign.css";

const REASON_MAX = 500;

/*
 * UC-19: "Cancel Booking" popup. A reason is required; Yes cancels at once.
 * Keep booking / Escape closes it without changing anything.
 */
function CancelBookingDialog({
  item,
  onCancelled,
  onClose,
}: {
  item: ClientAppointment;
  onCancelled: (updated: ClientAppointment) => void;
  onClose: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const [reason, setReason] = useState("");
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const dialog = ref.current;

    if (!dialog || dialog.open) return;

    if (typeof dialog.showModal === "function") {
      dialog.showModal();
    } else {
      dialog.setAttribute("open", "");
    }
  }, []);

  const what = item.status === "REQUESTED" ? "booking request" : "booking";

  const submit = async () => {
    if (!reason.trim()) {
      setProblem("Please enter a reason for cancelling.");
      return;
    }

    setBusy(true);
    setProblem("");

    try {
      onCancelled(await cancelMyAppointment(item.id, reason.trim()));
    } catch (caught) {
      setProblem(
        caught instanceof ApiError
          ? caught.message
          : "We could not cancel your booking right now. Please try again."
      );
      setBusy(false);
    }
  };

  return (
    <dialog
      ref={ref}
      className="client-feedback-dialog"
      aria-labelledby="cancel-booking-title"
      onClose={onClose}
    >
      <h2 id="cancel-booking-title">Cancel Booking</h2>

      <p>
        Are you sure you want to cancel the {what} on{" "}
        <strong>{formatDateTime(item.startsAt)}</strong>?
      </p>

      <label htmlFor="cancel-booking-reason">
        Reason for cancelling (required)
      </label>

      <textarea
        id="cancel-booking-reason"
        className="client-cancel-reason"
        rows={4}
        maxLength={REASON_MAX}
        value={reason}
        aria-invalid={problem ? true : undefined}
        aria-describedby="cancel-booking-help"
        onChange={(event) => setReason(event.target.value)}
      />

      <p id="cancel-booking-help" className="client-booking-time">
        The clinic will be told about your cancellation. You can cancel up to
        2 bookings per day.
      </p>

      {problem && (
        <p className="client-bookings-error" role="alert">
          {problem}
        </p>
      )}

      <div className="client-cancel-actions">
        <button
          type="button"
          className="client-cancel-confirm"
          disabled={busy}
          onClick={() => void submit()}
        >
          {busy ? "Cancelling…" : `Yes, cancel ${what}`}
        </button>

        <button
          type="button"
          className="client-feedback-close"
          disabled={busy}
          onClick={() => ref.current?.close()}
        >
          Keep booking
        </button>
      </div>
    </dialog>
  );
}

// The client's own bookings: status, meeting link and feedback. Reached only
// from the client dashboard.
function MyBookings() {
  const { isEnabled } = usePublicFeatures();

  const [items, setItems] = useState<ClientAppointment[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [open, setOpen] = useState<ClientAppointment | null>(null);

  // UC-19
  const [cancelling, setCancelling] = useState<ClientAppointment | null>(null);
  const [cancelledNotice, setCancelledNotice] = useState("");
  const cancelOpenerRef = useRef<HTMLElement | null>(null);

  const dialogRef = useRef<HTMLDialogElement>(null);
  const openerRef = useRef<HTMLElement | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError("");

    try {
      setItems(await fetchMyAppointments());
    } catch (caught) {
      setError(
        caught instanceof ApiError
          ? caught.message
          : "We could not load your bookings right now. Please try again."
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    const dialog = dialogRef.current;

    if (open && dialog && !dialog.open) {
      dialog.showModal();
    }
  }, [open]);

  const showFeedback = (item: ClientAppointment, button: HTMLElement) => {
    openerRef.current = button;
    setOpen(item);
  };

  const closeFeedback = () => {
    dialogRef.current?.close();
  };

  const afterClose = () => {
    setOpen(null);
    openerRef.current?.focus();
  };

  const startCancel = (item: ClientAppointment, button: HTMLElement) => {
    cancelOpenerRef.current = button;
    setCancelledNotice("");
    setCancelling(item);
  };

  const closeCancel = () => {
    setCancelling(null);
    cancelOpenerRef.current?.focus();
  };

  const cancelled = (updated: ClientAppointment) => {
    setItems((current) =>
      current.map((item) => (item.id === updated.id ? updated : item))
    );
    setCancelling(null);
    setCancelledNotice(
      `Your booking on ${formatDateTime(updated.startsAt)} is cancelled.`
    );
  };

  return (
    <main className="client-bookings-page">
      <div className="client-bookings-wrap">
        <p>
          <Link to="/client-dashboard">← Back to my dashboard</Link>
        </p>

        <header className="mb-banner">
  <div className="mb-intro">
    <span className="mb-kicker">Client portal</span>
    <h1>My Bookings</h1>
    <p>
      Check your appointment requests, find your meeting links,
      and read feedback from Casey.
    </p>

    {isEnabled("APPOINTMENTS") && (
      <Link to="/appointments" className="client-bookings-link mb-action">
        View available appointments <span aria-hidden="true">→</span>
      </Link>
    )}
  </div>

  <svg
    className="mb-art"
    viewBox="0 0 240 168"
    aria-hidden="true"
    focusable="false"
  >
    <ellipse cx="120" cy="85" rx="103" ry="74" fill="#e6d9ef" />

    <g transform="rotate(-6 120 84)">
      <rect
        x="48" y="32" width="140" height="112" rx="12"
        fill="#fff" stroke="#624474" strokeWidth="3"
      />
      <path d="M50 64h136" stroke="#624474" strokeWidth="3" />
      <path
        d="M80 22v23m75-23v23"
        stroke="#624474" strokeWidth="8" strokeLinecap="round"
      />
      {[76, 106, 136].map((x) =>
        [80, 103].map((y) => (
          <rect
            key={`${x}-${y}`}
            x={x} y={y} width="15" height="11" rx="3"
            fill="#d9c8e4"
          />
        ))
      )}
    </g>

    <circle cx="183" cy="120" r="27" fill="#456659" />
    <path
      d="M183 104v16l11 6"
      stroke="white" strokeWidth="4" strokeLinecap="round" fill="none"
    />
  </svg>
</header>

        <div aria-live="polite">
          {cancelledNotice && (
            <p className="client-cancel-notice" role="status">
              <span aria-hidden="true">✓ </span>
              {cancelledNotice}
            </p>
          )}
        </div>

        {loading && <p role="status">Loading your bookings…</p>}

        {error && (
          <p className="client-bookings-error" role="alert">
            {error}{" "}
            <button type="button" onClick={() => void load()}>
              Try again
            </button>
          </p>
        )}

        {!loading && !error && items.length === 0 && (
          <section className="mb-empty" aria-labelledby="mb-empty-title">
  <h2 id="mb-empty-title">You have no bookings yet.</h2>
  <p>Once you request an appointment, you can follow its progress here.</p>
</section>
        )}

        <ul className="client-bookings-list">
          {items.map((item) => {
            const status = STATUS_LABELS[item.status];
            const hasMeeting =
              item.status === "CONFIRMED" || item.status === "COMPLETED";

            return (
              <li key={item.id} className="client-booking">
                <div className="client-booking-head">
                  <strong>{formatDateTime(item.startsAt)}</strong>

                  <span className={`client-booking-status client-booking-${item.status}`}>
                    <span aria-hidden="true">{status?.symbol} </span>
                    <span className="sr-only">Status: </span>
                    {status?.label ?? item.status}
                  </span>
                </div>

                <p className="client-booking-time">
                  {formatRange(item.startsAt, item.endsAt)}
                </p>

                {item.status === "REQUESTED" && (
                  <p>Your request is waiting for a reply.</p>
                )}

                {hasMeeting && (
                  <p>
                    <strong>Meeting link: </strong>
                    {item.meetingLink ? (
                      <a href={item.meetingLink} target="_blank" rel="noopener noreferrer">
                        Open the meeting link (opens in a new tab)
                      </a>
                    ) : (
                      "Not shared yet. It will be emailed to you."
                    )}
                  </p>
                )}

                {item.statusReason && (
                  <p>
                    <strong>
                      {item.status === "DECLINED"
                        ? "Reason for declining: "
                        : item.cancelledBy === "CLIENT"
                          ? "Your reason for cancelling: "
                          : "Reason for cancelling: "}
                    </strong>
                    {item.statusReason}
                  </p>
                )}

                {item.canCancel && (
                  <p>
                    <button
                      type="button"
                      className="client-cancel-link"
                      onClick={(event) => startCancel(item, event.currentTarget)}
                    >
                      Cancel Booking
                    </button>
                  </p>
                )}

                <div className="client-booking-feedback-row">
                  <strong>Feedback: </strong>

                  {item.feedback ? (
                    <button
                      type="button"
                      className="client-booking-feedback-link"
                      onClick={(event) => showFeedback(item, event.currentTarget)}
                    >
                      View feedback
                    </button>
                  ) : (
                    <span className="client-booking-feedback-empty">
                      Not available yet
                    </span>
                  )}
                  {item.feedback && item.feedbackUpdatedAt && (
                    <span className="client-booking-time">
                      {" "}
                      Updated {formatDateTime(item.feedbackUpdatedAt)}
                    </span>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      </div>

      <dialog
        ref={dialogRef}
        className="client-feedback-dialog"
        aria-labelledby="client-feedback-title"
        onClose={afterClose}
      >
        {open && (
          <div>
            <h2 id="client-feedback-title">Feedback</h2>

            <p className="client-booking-time">
              {formatDateTime(open.startsAt)}
            </p>

            <p className="client-feedback-text">{open.feedback}</p>

            {open.feedbackUpdatedAt && (
              <p className="client-booking-time">
                Last updated {formatDateTime(open.feedbackUpdatedAt)}
              </p>
            )}

            <button
              type="button"
              className="client-feedback-close"
              onClick={closeFeedback}
            >
              Close
            </button>
          </div>
        )}
      </dialog>

      {cancelling && (
        <CancelBookingDialog
          item={cancelling}
          onCancelled={cancelled}
          onClose={closeCancel}
        />
      )}
    </main>
  );
}

export default MyBookings;
