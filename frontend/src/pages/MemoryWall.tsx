import { useEffect, useRef, useState } from "react";
import { fetchWall, publicImageUrl } from "../api/memoryWallApi";
import type { PublicPhoto, WallMonth } from "../api/memoryWallApi";
import "./MemoryWall.css";
import "./MemoryWallGallery.css";

const SLIDE_DURATION_MS = 7000;
const REDUCED_MOTION_QUERY = "(prefers-reduced-motion: reduce)";

function photoLabel(photo: PublicPhoto, position: number): string {
  if ("title" in photo && typeof photo.title === "string" && photo.title.trim()) {
    return photo.title.trim();
  }

  return photo.altText?.trim() || `Community memory ${position + 1}`;
}

export default function MemoryWall() {
  const [months, setMonths] = useState<WallMonth[]>([]);
  const [status, setStatus] = useState<"loading" | "ready" | "error">("loading");
  const [attempt, setAttempt] = useState(0);

  // A null index means the gallery is visible and the slideshow is closed.
  const [index, setIndex] = useState<number | null>(null);
  const [playing, setPlaying] = useState(false);
  const [pageVisible, setPageVisible] = useState(() => !document.hidden);

  const dialogRef = useRef<HTMLDialogElement>(null);
  const openerRef = useRef<HTMLButtonElement | null>(null);
  const swipeStartRef = useRef<{
  id: number;
  x: number;
  y: number;
} | null>(null);

  useEffect(() => {
    let active = true;

    fetchWall()
      .then((data) => {
        if (!active) return;
        setMonths(data);
        setStatus("ready");
      })
      .catch(() => {
        if (active) setStatus("error");
      });

    return () => {
      active = false;
    };
  }, [attempt]);

  // Preserve the order supplied by the public Memory Wall API.
  const photos = months.flatMap((month) => month.photos);
  const count = photos.length;
  const current = index === null ? undefined : photos[index];
  const viewerOpen = current !== undefined;

  useEffect(() => {
    const dialog = dialogRef.current;

    if (viewerOpen && dialog && !dialog.open) {
      dialog.showModal();
    }
  }, [viewerOpen]);

  useEffect(() => {
    const preference = window.matchMedia?.(REDUCED_MOTION_QUERY);

    function onMotionChange() {
      if (preference?.matches) setPlaying(false);
    }

    function onVisibilityChange() {
      setPageVisible(!document.hidden);
    }

    preference?.addEventListener?.("change", onMotionChange);
    document.addEventListener("visibilitychange", onVisibilityChange);

    return () => {
      preference?.removeEventListener?.("change", onMotionChange);
      document.removeEventListener("visibilitychange", onVisibilityChange);
    };
  }, []);

  // Restart the countdown whenever the photo changes, including by an arrow.
  useEffect(() => {
    if (index === null || !playing || !pageVisible || count < 2) return;

    const timer = window.setTimeout(() => {
      setIndex((previous) =>
        previous === null ? null : (previous + 1) % count
      );
    }, SLIDE_DURATION_MS);

    return () => window.clearTimeout(timer);
  }, [index, playing, pageVisible, count]);

  function openPhoto(position: number, button: HTMLButtonElement) {
    openerRef.current = button;
    const reducedMotion =
      window.matchMedia?.(REDUCED_MOTION_QUERY)?.matches ?? false;

    setIndex(position);
    setPlaying(count > 1 && !reducedMotion);
  }

  function movePhoto(direction: number) {
    if (count < 2) return;

    // Navigation changes only the photo, never the user's playback choice.
    setIndex((previous) =>
      previous === null ? null : (previous + direction + count) % count
    );
  }

  function afterClose() {
    setPlaying(false);
    setIndex(null);
    openerRef.current?.focus();
  }

  return (
    <main className={`wall-page${count ? " wall-page--has-photos" : ""}`}>
      <header className="wall-header">
        <p className="wall-eyebrow">Essential Butterfly</p>
        <h1>Memory Wall</h1>
        <p className="wall-intro">Moments shared by our families and community.</p>
      </header>

      {status === "loading" ? (
        <p className="wall-message" role="status">
          Loading memories…
        </p>
      ) : status === "error" ? (
        <div className="wall-message">
          <p role="alert">We couldn’t load the photos right now.</p>
          <button
            type="button"
            className="wall-retry"
            onClick={() => {
              setStatus("loading");
              setAttempt((value) => value + 1);
            }}
          >
            Try again
          </button>
        </div>
      ) : count === 0 ? (
        <p className="wall-message">
          No photos have been published yet. Please check back soon.
        </p>
      ) : (
        <section aria-label="Community memories">
          <p>Select a photo to open the slideshow.</p>

          <ul className="mw-grid">
            {photos.map((photo, position) => (
              <li key={photo.id}>
                <button
                  type="button"
                  className="mw-tile"
                  aria-haspopup="dialog"
                  onClick={(event) => openPhoto(position, event.currentTarget)}
                >
                  <img src={publicImageUrl(photo.id)} alt="" loading="lazy" />
                  <span>{photoLabel(photo, position)}</span>
                </button>
              </li>
            ))}
          </ul>
        </section>
      )}

      <dialog
        ref={dialogRef}
        className="mw-viewer"
        aria-labelledby="mw-slideshow-heading"
        onClose={afterClose}
        onKeyDown={(event) => {
          if (
            count < 2 ||
            event.altKey ||
            event.ctrlKey ||
            event.metaKey ||
            event.shiftKey
          ) {
            return;
          }

          if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
            event.preventDefault();
            movePhoto(event.key === "ArrowRight" ? 1 : -1);
          }
        }}
      >
        {current && index !== null && (
          <>
            <div className="mw-toolbar">
              <h2 id="mw-slideshow-heading">Memory slideshow</h2>

              {count > 1 && (
                <button
                  type="button"
                  className="mw-play-toggle"
                  aria-label={playing ? "Pause slideshow" : "Play slideshow"}
                  title={playing ? "Pause slideshow" : "Play slideshow"}
                  onClick={() => setPlaying((value) => !value)}
                >
                  <svg
                    viewBox="0 0 24 24"
                    width="16"
                    height="16"
                    fill="currentColor"
                    aria-hidden="true"
                    focusable="false"
                  >
                    {playing ? (
                      <path d="M6 4h4v16H6zm8 0h4v16h-4z" />
                    ) : (
                      <path d="M7 4v16l13-8z" />
                    )}
                  </svg>
                </button>
              )}

              <button
                type="button"
                className="mw-close"
                onClick={() => dialogRef.current?.close()}
              >
                Close
              </button>
            </div>

            <figure className="mw-figure">
              <div className="mw-stage">
<img
  src={publicImageUrl(current.id)}
  alt={current.altText}
  draggable={false}
  style={{ touchAction: "pan-y pinch-zoom" }}
  onTouchStart={(event) => {
    // Only a single finger on the enlarged photo can start a swipe.
    swipeStartRef.current = null;
    if (count < 2 || event.touches.length !== 1) return;

    const finger = event.touches[0];
    swipeStartRef.current = {
      id: finger.identifier,
      x: finger.clientX,
      y: finger.clientY,
    };
  }}
  onTouchMove={(event) => {
    // Leave pinch-to-zoom to the browser.
    if (event.touches.length !== 1) swipeStartRef.current = null;
  }}
  onTouchCancel={() => {
    swipeStartRef.current = null;
  }}
  onTouchEnd={(event) => {
    const start = swipeStartRef.current;
    swipeStartRef.current = null;

    if (!start || event.touches.length !== 0) return;

    const finger = Array.from(event.changedTouches).find(
      (touch) => touch.identifier === start.id
    );
    if (!finger) return;

    const dx = finger.clientX - start.x;
    const dy = finger.clientY - start.y;

    // Ignore taps, small movements, and mostly vertical scrolling.
    if (Math.abs(dx) < 50 || Math.abs(dx) <= Math.abs(dy) * 1.5) return;

    movePhoto(dx < 0 ? 1 : -1);
  }}
/>
                {count > 1 && (
                  <>
                    <button
                      type="button"
                      className="mw-arrow mw-arrow-left"
                      aria-label="Previous photo"
                      onClick={() => movePhoto(-1)}
                    >
                      <span aria-hidden="true">‹</span>
                    </button>

                    <button
                      type="button"
                      className="mw-arrow mw-arrow-right"
                      aria-label="Next photo"
                      onClick={() => movePhoto(1)}
                    >
                      <span aria-hidden="true">›</span>
                    </button>
                  </>
                )}
              </div>

              <figcaption aria-live={playing ? "off" : "polite"} aria-atomic="true">
                <strong>{photoLabel(current, index)}</strong>
                <span className="mw-photo-details">
                  Photo {index + 1} of {count} · Uploaded {current.uploadedOn}
                </span>
              </figcaption>
            </figure>
          </>
        )}
      </dialog>
    </main>
  );
}