
import { useCallback, useEffect, useRef, useState } from "react";
import { apiUrl } from "../api/api";
import { readFriendlyError } from "../api/errors";
import {
  MAX_NEWSLETTER_PHOTOS,
  deleteNewsletter,
  fetchAdminNewsletterImage,
  formatNewsletterDate,
  newsletterPhotoIds,
  photoMarker,
  removePhotoMarker,
  uploadNewsletterPhoto,
} from "../api/newsletterApi";
import NewsletterDialog from "../components/NewsletterDialog";
import "./AdminNewsletter.css";

type Campaign = {
  id: number;
  subject: string;
  content: string;
  status: string;
  recipientCount?: number;
  successCount?: number;
  failedCount?: number;
  createdAt?: string;
  sentAt?: string;
  publishedAt?: string | null;
};

type Subscriber = {
  id: number;
  email: string;
  createdAt?: string;
};

type Overview = {
  activeSubscribers?: number;
  subscribers?: Subscriber[];
  campaigns?: Campaign[];
};

type PreviewResponse = {
  campaign: Campaign;
  activeRecipientCount: number;
};

const STATUS_LABELS: Record<string, string> = {
  DRAFT: "Draft",
  SENT: "Published",
  PARTIAL: "Published · some emails failed",
  FAILED: "Published · emails failed",
};

async function readResponse(response: Response) {
  if (!response.ok) {
    throw new Error(await readFriendlyError(response));
  }

  return response.json().catch(() => ({}));
}

export default function AdminNewsletter() {
  const [overview, setOverview] = useState<Overview>({});
  const [subject, setSubject] = useState("");
  const [content, setContent] = useState("");
  const [campaignId, setCampaignId] = useState<number | null>(null);
  const [preview, setPreview] = useState<PreviewResponse | null>(null);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [uploading, setUploading] = useState(false);

  const contentRef = useRef<HTMLTextAreaElement>(null);
  const fileRef = useRef<HTMLInputElement>(null);

  const headers = {
    Authorization: `Bearer ${localStorage.getItem("adminToken") || ""}`,
    "Content-Type": "application/json",
  };

  const loadOverview = useCallback(async () => {
    try {
      const response = await fetch(
        apiUrl("/api/admin/newsletter"),
        { headers }
      );

      const data = await readResponse(response);
      setOverview(data as Overview);
      setError("");
    } catch (e) {
      setError(
        e instanceof Error
          ? e.message
          : "Unable to load newsletter data."
      );
    }
  }, []);

  useEffect(() => {
    void loadOverview();
  }, [loadOverview]);

  function clearEditor() {
    setCampaignId(null);
    setSubject("");
    setContent("");
    setPreview(null);
    setError("");
    setMessage("");
  }

  async function saveDraft(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();

    setBusy(true);
    setError("");
    setMessage("");

    try {
      const url = campaignId
        ? `/api/admin/newsletter/${campaignId}`
        : "/api/admin/newsletter";

      const response = await fetch(apiUrl(url), {
        method: campaignId ? "PUT" : "POST",
        headers,
        body: JSON.stringify({ subject, content }),
      });

      const data = await readResponse(response) as Campaign;

      setCampaignId(data.id);
      setMessage("Draft saved successfully.");
      setPreview(null);

      await loadOverview();
    } catch (e) {
      setError(
        e instanceof Error ? e.message : "Unable to save draft."
      );
    } finally {
      setBusy(false);
    }
  }

  /*
   * The photo goes where the cursor is, on a line of its own. It is also a
   * Memory Wall photo: pending there until it is selected and saved.
   */
  async function addPhoto(event: React.ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = "";

    if (!file) return;

    if (newsletterPhotoIds(content).length >= MAX_NEWSLETTER_PHOTOS) {
      setError(`A newsletter can contain at most ${MAX_NEWSLETTER_PHOTOS} photos.`);
      return;
    }

    const textarea = contentRef.current;
    const start = textarea?.selectionStart ?? content.length;
    const end = textarea?.selectionEnd ?? content.length;

    setUploading(true);
    setError("");
    setMessage("");

    try {
      const photo = await uploadNewsletterPhoto(file);

      setContent((current) => {
        const at = Math.min(start, current.length);
        const until = Math.min(Math.max(end, at), current.length);
        const before = current.slice(0, at);
        const after = current.slice(until);
        const lead = before === "" || before.endsWith("\n") ? "" : "\n";
        const tail = after === "" || after.startsWith("\n") ? "" : "\n";

        return `${before}${lead}${photoMarker(photo.id)}${tail}${after}`;
      });

      setMessage(
        "Photo added to the newsletter. Save the draft to keep it. " +
          "It is also on Manage Memory Wall, where you can choose to show it publicly."
      );
    } catch (e) {
      setError(
        e instanceof Error ? e.message : "Unable to upload the photo."
      );
    } finally {
      setUploading(false);
    }
  }

  async function openPreview(id: number) {
    setError("");
    setMessage("");

    try {
      const response = await fetch(
        apiUrl(`/api/admin/newsletter/${id}/preview`),
        { headers }
      );

      const data = await readResponse(response) as PreviewResponse;

      setPreview(data);
    } catch (e) {
      setError(
        e instanceof Error ? e.message : "Unable to load preview."
      );
    }
  }

  async function sendCampaign(id: number, recipients?: number) {
    const question =
      recipients === 0
        ? "Nobody is subscribed right now, so no email will be sent. " +
          "Publish this newsletter on every customer's dashboard?"
        : "Send this newsletter to all active subscribers and publish it " +
          "on every customer's dashboard?";

    if (!window.confirm(question)) {
      return;
    }

    setBusy(true);
    setError("");
    setMessage("");

    try {
      const response = await fetch(
        apiUrl(`/api/admin/newsletter/${id}/send`),
        {
          method: "POST",
          headers,
        }
      );

      const data = await readResponse(response) as Campaign;

      setMessage(
        (data.recipientCount ?? 0) === 0
          ? "Published on the customer dashboard. No emails were sent (no active subscribers)."
          : `Send completed. Recipients: ${data.recipientCount ?? 0}; successful: ${data.successCount ?? 0}; failed: ${data.failedCount ?? 0}. Also published on the customer dashboard.`
      );

      if (campaignId === id) {
        setCampaignId(null);
        setSubject("");
        setContent("");
      }

      setPreview(null);
      await loadOverview();
    } catch (e) {
      setError(
        e instanceof Error ? e.message : "Unable to send newsletter."
      );
    } finally {
      setBusy(false);
    }
  }

  async function retryFailed(id: number) {
    if (!window.confirm("Retry delivery to failed recipients only?")) {
      return;
    }

    setBusy(true);
    setError("");
    setMessage("");

    try {
      const response = await fetch(
        apiUrl(`/api/admin/newsletter/${id}/retry-failed`),
        {
          method: "POST",
          headers,
        }
      );

      const data = await readResponse(response) as Campaign;

      setMessage(
        `Retry completed. Successful: ${data.successCount ?? 0}; failed: ${data.failedCount ?? 0}.`
      );

      await loadOverview();
    } catch (e) {
      setError(
        e instanceof Error
          ? e.message
          : "Unable to retry failed deliveries."
      );
    } finally {
      setBusy(false);
    }
  }

  async function removeCampaign(campaign: Campaign) {
    const question =
      campaign.status === "DRAFT"
        ? `Delete the draft "${campaign.subject}"? This cannot be undone.`
        : `Delete "${campaign.subject}"? It disappears from the customer ` +
          "dashboard. Emails that were already sent are not affected. " +
          "This cannot be undone.";

    if (!window.confirm(question)) {
      return;
    }

    setBusy(true);
    setError("");
    setMessage("");

    try {
      await deleteNewsletter(campaign.id);

      if (campaignId === campaign.id) {
        setCampaignId(null);
        setSubject("");
        setContent("");
      }

      if (preview?.campaign.id === campaign.id) {
        setPreview(null);
      }

      setMessage(`"${campaign.subject}" was deleted.`);
      await loadOverview();
    } catch (e) {
      setError(
        e instanceof Error ? e.message : "Unable to delete the newsletter."
      );
    } finally {
      setBusy(false);
    }
  }

  const campaigns = overview.campaigns ?? [];
  const subscribers = overview.subscribers ?? [];
  const activeCount = overview.activeSubscribers ?? 0;
  const editorPhotos = newsletterPhotoIds(content);
  const previewIsDraft = preview?.campaign.status === "DRAFT";

  return (
    <section className="admin-newsletter">
      <header>
        <p className="dashboard-eyebrow">EMAIL COMMUNICATION</p>
        <h2>Newsletter management</h2>
        <p>
          Create and preview newsletters. Sending emails them to active
          subscribers and publishes them on every customer's dashboard.
        </p>
      </header>

      <section className="newsletter-admin-count">
        <div>
          <span>Active subscribers</span>
          <strong>{activeCount}</strong>
        </div>

        <details>
          <summary>View subscriber list</summary>

          {subscribers.length === 0 ? (
            <p>No active subscribers yet.</p>
          ) : (
            <ul>
              {subscribers.map((subscriber) => (
                <li key={subscriber.id}>
                  {subscriber.email}
                </li>
              ))}
            </ul>
          )}
        </details>
      </section>

      {error && (
        <p className="newsletter-admin-error" role="alert">
          {error}
        </p>
      )}

      {message && (
        <p className="newsletter-admin-message" role="status">
          {message}
        </p>
      )}

      <form className="newsletter-editor" onSubmit={saveDraft}>
        <h3>
          {campaignId
            ? `Edit draft #${campaignId}`
            : "Create a newsletter"}
        </h3>

        <label htmlFor="campaign-subject">Email subject</label>

        <input
          id="campaign-subject"
          type="text"
          required
          maxLength={200}
          value={subject}
          onChange={(e) => setSubject(e.target.value)}
        />

        <label htmlFor="campaign-content">Newsletter content</label>

        <p className="newsletter-editor-hint" id="campaign-content-hint">
          To add a photo, click where it should go and choose Add photo. It
          appears as a line like {photoMarker(12)}. Move that line to move
          the photo. Photos are optional (at most {MAX_NEWSLETTER_PHOTOS}).
        </p>

        <textarea
          id="campaign-content"
          ref={contentRef}
          required
          rows={12}
          value={content}
          aria-describedby="campaign-content-hint"
          onChange={(e) => setContent(e.target.value)}
        />

        <div className="newsletter-photo-tools">
          <input
            ref={fileRef}
            id="newsletter-photo-file"
            type="file"
            accept="image/jpeg,image/png,image/webp"
            className="newsletter-photo-input"
            onChange={(e) => void addPhoto(e)}
          />

          <button
            type="button"
            className="secondary"
            disabled={uploading || busy}
            onClick={() => fileRef.current?.click()}
          >
            {uploading ? "Uploading photo..." : "Add photo"}
          </button>
        </div>

        {editorPhotos.length > 0 && (
          <ul className="newsletter-editor-photos" aria-label="Photos in this newsletter">
            {editorPhotos.map((photoId) => (
              <li key={photoId}>
                <EditorThumbnail photoId={photoId} />
                <code>{photoMarker(photoId)}</code>
                <button
                  type="button"
                  className="secondary"
                  onClick={() => setContent((current) => removePhotoMarker(current, photoId))}
                >
                  Remove from newsletter
                </button>
              </li>
            ))}
          </ul>
        )}

        <div className="newsletter-admin-actions">
          <button type="submit" disabled={busy || uploading}>
            {busy ? "Saving..." : "Save draft"}
          </button>

          <button
            type="button"
            className="secondary"
            onClick={clearEditor}
          >
            Clear editor
          </button>
        </div>
      </form>

      {preview && (
        <NewsletterDialog
          subject={preview.campaign.subject}
          content={preview.campaign.content}
          publishedAt={preview.campaign.publishedAt ?? preview.campaign.sentAt}
          loadImage={fetchAdminNewsletterImage}
          onClose={() => setPreview(null)}
          eyebrow="Newsletter preview"
          closeLabel="Close preview"
          note={
            previewIsDraft ? (
              <p>
                Active recipients: <strong>{preview.activeRecipientCount}</strong>
                {preview.activeRecipientCount === 0 &&
                  " (no email will be sent; it is still published on the customer dashboard)"}
              </p>
            ) : undefined
          }
          actions={
            previewIsDraft ? (
              <button
                type="button"
                disabled={busy}
                onClick={() =>
                  void sendCampaign(
                    preview.campaign.id,
                    preview.activeRecipientCount
                  )
                }
              >
                {busy ? "Sending..." : "Confirm and send"}
              </button>
            ) : undefined
          }
        />
      )}

      <section className="newsletter-campaigns">
        <h3>Campaign history</h3>

        {campaigns.length === 0 ? (
          <p>No campaigns are available yet.</p>
        ) : (
          campaigns.map((campaign) => {
            const isDraft = campaign.status === "DRAFT";
            const published = formatNewsletterDate(
              campaign.publishedAt ?? campaign.sentAt
            );

            return (
              <article
                className="newsletter-campaign"
                key={campaign.id}
              >
                <div>
                  <h4>{campaign.subject}</h4>

                  <p className="newsletter-campaign-date">
                    {isDraft
                      ? "Draft · not published yet"
                      : `Published ${published}`}
                  </p>

                  <p>Status: {STATUS_LABELS[campaign.status] ?? campaign.status}</p>

                  {!isDraft && (
                    <p>
                      Recipients: {campaign.recipientCount ?? 0} ·
                      Sent: {campaign.successCount ?? 0} ·
                      Failed: {campaign.failedCount ?? 0}
                    </p>
                  )}
                </div>

                <div className="newsletter-admin-actions">
                  <button
                    type="button"
                    onClick={() => void openPreview(campaign.id)}
                  >
                    Preview
                  </button>

                  {isDraft && (
                    <button
                      type="button"
                      onClick={() => {
                        setCampaignId(campaign.id);
                        setSubject(campaign.subject);
                        setContent(campaign.content);
                        setPreview(null);
                      }}
                    >
                      Edit draft
                    </button>
                  )}

                  {isDraft && (
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => void sendCampaign(campaign.id, activeCount)}
                    >
                      Send
                    </button>
                  )}

                  {(campaign.failedCount ?? 0) > 0 && (
                    <button
                      type="button"
                      className="secondary"
                      disabled={busy}
                      onClick={() => void retryFailed(campaign.id)}
                    >
                      Retry failed
                    </button>
                  )}

                  <button
                    type="button"
                    className="danger"
                    disabled={busy}
                    onClick={() => void removeCampaign(campaign)}
                  >
                    Delete
                  </button>
                </div>
              </article>
            );
          })
        )}
      </section>
    </section>
  );
}

// A small picture of a photo placed in the draft being edited.
function EditorThumbnail({ photoId }: { photoId: number }) {
  const [src, setSrc] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    let address: string | null = null;

    fetchAdminNewsletterImage(photoId)
      .then((url) => {
        address = url;

        if (active) {
          setSrc(url);
        } else {
          URL.revokeObjectURL(url);
        }
      })
      .catch(() => {
        if (active) setSrc(null);
      });

    return () => {
      active = false;

      if (address) {
        URL.revokeObjectURL(address);
      }
    };
  }, [photoId]);

  return src ? (
    <img src={src} alt="" className="newsletter-editor-thumb" />
  ) : (
    <span className="newsletter-editor-thumb" aria-hidden="true" />
  );
}
