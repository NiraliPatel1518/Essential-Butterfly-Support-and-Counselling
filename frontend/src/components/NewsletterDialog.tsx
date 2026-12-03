import { useEffect, useRef, useState } from "react";
import type { ReactNode } from "react";
import {
  formatNewsletterDate,
  splitNewsletterContent,
} from "../api/newsletterApi";
import "./NewsletterDialog.css";

/*
 * A newsletter as people read it: text with the photos where the
 * administrator placed them. loadImage returns a temporary picture address
 * (blob:) that this component revokes when it is done with it.
 */
export function NewsletterBody({
  content,
  loadImage,
}: {
  content: string;
  loadImage: (photoId: number) => Promise<string>;
}) {
  const parts = splitNewsletterContent(content);

  return (
    <div className="newsletter-body">
      {parts.map((part, index) =>
        part.kind === "text" ? (
          <p key={`text-${index}`} className="newsletter-body-text">
            {part.text}
          </p>
        ) : (
          <NewsletterPhoto
            key={`photo-${index}-${part.photoId}`}
            photoId={part.photoId}
            loadImage={loadImage}
          />
        )
      )}
    </div>
  );
}

function NewsletterPhoto({
  photoId,
  loadImage,
}: {
  photoId: number;
  loadImage: (photoId: number) => Promise<string>;
}) {
  const [src, setSrc] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let active = true;
    let address: string | null = null;

    loadImage(photoId)
      .then((url) => {
        address = url;

        if (active) {
          setSrc(url);
        } else {
          URL.revokeObjectURL(url);
        }
      })
      .catch(() => {
        if (active) setFailed(true);
      });

    return () => {
      active = false;

      if (address) {
        URL.revokeObjectURL(address);
      }
    };
  }, [photoId, loadImage]);

  if (failed) {
    return (
      <p className="newsletter-photo-missing">This photo is not available.</p>
    );
  }

  if (!src) {
    return (
      <div className="newsletter-photo-loading" aria-hidden="true" />
    );
  }

  return <img className="newsletter-photo" src={src} alt="Newsletter photo" />;
}

/*
 * The newsletter popup (native <dialog>). The body scrolls when it is long.
 * Customers get Close only; the administrator's preview of a draft passes
 * its "Confirm and send" button through actions.
 */
export default function NewsletterDialog({
  subject,
  content,
  publishedAt,
  loadImage,
  onClose,
  actions,
  note,
  eyebrow,
  closeLabel = "Close",
}: {
  subject: string;
  content: string;
  publishedAt?: string | null;
  loadImage: (photoId: number) => Promise<string>;
  onClose: () => void;
  actions?: ReactNode;
  note?: ReactNode;
  eyebrow?: string;
  closeLabel?: string;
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

  // The Close button and Escape both end here, once.
  const finish = () => {
    if (done.current) return;
    done.current = true;
    onClose();
  };

  const close = () => {
    if (ref.current?.open && typeof ref.current.close === "function") {
      ref.current.close();
    }
    finish();
  };

  const published = formatNewsletterDate(publishedAt);

  return (
    <dialog
      ref={ref}
      className="newsletter-dialog"
      aria-labelledby="newsletter-dialog-title"
      onClose={finish}
    >
      <header className="newsletter-dialog-header">
        {eyebrow && <p className="newsletter-dialog-eyebrow">{eyebrow}</p>}
        <p className="newsletter-dialog-date">
          {published ? `Published ${published}` : "Draft · not published yet"}
        </p>
        <h2 id="newsletter-dialog-title">{subject}</h2>
      </header>

      <div className="newsletter-dialog-scroll" tabIndex={0}>
        <NewsletterBody content={content} loadImage={loadImage} />
      </div>

      {note && <div className="newsletter-dialog-note">{note}</div>}

      <footer className="newsletter-dialog-actions">
        {actions}
        <button
          type="button"
          className="newsletter-dialog-close"
          onClick={close}
          autoFocus
        >
          {closeLabel}
        </button>
      </footer>
    </dialog>
  );
}
