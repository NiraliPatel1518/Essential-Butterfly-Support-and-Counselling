import { useCallback, useEffect, useState } from "react";
import {
  fetchNewsletterImage,
  fetchPublishedNewsletters,
  formatNewsletterDate,
  splitNewsletterContent,
} from "../api/newsletterApi";
import type { PublishedNewsletter } from "../api/newsletterApi";
import NewsletterDialog from "../components/NewsletterDialog";
import "./ClientNewsletters.css";

const EXCERPT_LENGTH = 140;

// The first words of the newsletter's text (photos left out).
function excerpt(content: string): string {
  const text = splitNewsletterContent(content)
    .map((part) => (part.kind === "text" ? part.text : ""))
    .join(" ")
    .replace(/\s+/g, " ")
    .trim();

  return text.length > EXCERPT_LENGTH
    ? `${text.slice(0, EXCERPT_LENGTH).trimEnd()}…`
    : text;
}

/*
 * Customer dashboard: every newsletter the administrator has sent, newest
 * first, for every signed-in customer whether or not they subscribed to the
 * emails. The list scrolls; a newsletter opens in a popup with Close only.
 */
export default function ClientNewsletters() {
  const [items, setItems] = useState<PublishedNewsletter[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [open, setOpen] = useState<PublishedNewsletter | null>(null);

  useEffect(() => {
    let active = true;

    fetchPublishedNewsletters()
      .then((data) => {
        if (active) {
          setItems(Array.isArray(data) ? data : []);
          setError("");
        }
      })
      .catch((e: unknown) => {
        if (active) {
          setError(
            e instanceof Error ? e.message : "Newsletters could not be loaded."
          );
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, []);

  const openId = open?.id ?? null;

  const loadImage = useCallback(
    (photoId: number) =>
      openId === null
        ? Promise.reject(new Error("No newsletter is open."))
        : fetchNewsletterImage(openId, photoId),
    [openId]
  );

  if (loading) {
    return <p className="client-newsletters-state">Loading newsletters…</p>;
  }

  if (error) {
    return (
      <p className="client-newsletters-state client-newsletters-error" role="alert">
        {error}
      </p>
    );
  }

  if (items.length === 0) {
    return (
      <div className="client-coming-soon client-newsletter-state">
        <span aria-hidden="true">♡</span>

        <div>
          <strong>No newsletters yet</strong>
          <p>Newsletters from Essential Butterfly will appear here.</p>
        </div>
      </div>
    );
  }

  return (
    <>
      <ul
        className="client-newsletter-list"
        aria-label="Published newsletters"
        tabIndex={0}
      >
        {items.map((item) => {
          const preview = excerpt(item.content);

          return (
            <li key={item.id} className="client-newsletter-item">
              <p className="client-newsletter-date">
                {formatNewsletterDate(item.publishedAt)}
              </p>

              <h3>{item.subject}</h3>

              {preview && <p className="client-newsletter-excerpt">{preview}</p>}

              <button
                type="button"
                className="client-newsletter-open"
                onClick={() => setOpen(item)}
                aria-label={`Read newsletter: ${item.subject}`}
              >
                Read newsletter →
              </button>
            </li>
          );
        })}
      </ul>

      {open && (
        <NewsletterDialog
          key={open.id}
          subject={open.subject}
          content={open.content}
          publishedAt={open.publishedAt}
          loadImage={loadImage}
          onClose={() => setOpen(null)}
        />
      )}
    </>
  );
}
