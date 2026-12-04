import { ApiError, requestJson, send, toApiError } from "./contentApi";

/*
 * Newsletters on the customer dashboard and the newsletter photo actions of
 * the administrator. Addresses go through apiUrl() inside the shared helpers
 * of contentApi.ts. Errors are ApiError objects whose message is safe to show.
 *
 * A newsletter's content is plain text in which [[photo:ID]] marks where a
 * photo goes (see splitNewsletterContent).
 */

export type PublishedNewsletter = {
  id: number;
  subject: string;
  content: string;
  publishedAt: string;
};

export type NewsletterPart =
  | { kind: "text"; text: string }
  | { kind: "photo"; photoId: number };

export const MAX_NEWSLETTER_PHOTOS = 6;

const PHOTO_MARKER = /\[\[photo:(\d{1,18})]]/g;

export function photoMarker(photoId: number): string {
  return `[[photo:${photoId}]]`;
}

// The photos in the order they appear, each once.
export function newsletterPhotoIds(content: string): number[] {
  const ids: number[] = [];

  for (const match of content.matchAll(PHOTO_MARKER)) {
    const id = Number(match[1]);

    if (!ids.includes(id)) {
      ids.push(id);
    }
  }

  return ids;
}

// Text and photos in reading order; blank text between photos is dropped.
export function splitNewsletterContent(content: string): NewsletterPart[] {
  const parts: NewsletterPart[] = [];
  let from = 0;

  const addText = (text: string) => {
    const trimmed = text.replace(/^\n+|\n+$/g, "");

    if (trimmed.trim() !== "") {
      parts.push({ kind: "text", text: trimmed });
    }
  };

  for (const match of content.matchAll(PHOTO_MARKER)) {
    addText(content.slice(from, match.index));
    parts.push({ kind: "photo", photoId: Number(match[1]) });
    from = (match.index ?? 0) + match[0].length;
  }

  addText(content.slice(from));

  return parts;
}

// Removes every copy of one photo's marker (and the empty line it leaves).
export function removePhotoMarker(content: string, photoId: number): string {
  return content
    .split(photoMarker(photoId))
    .join("")
    .replace(/\n{3,}/g, "\n\n");
}

/*
 * The published date in the clinic's words, e.g. "December 3, 2026".
 * The server sends the clinic's local date and time without a zone.
 */
export function formatNewsletterDate(value?: string | null): string {
  if (!value) return "";

  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(value);

  if (!match) return "";

  const date = new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));

  return date.toLocaleDateString("en-CA", {
    year: "numeric",
    month: "long",
    day: "numeric",
  });
}

function clientHeaders() {
  return {
    Authorization: `Bearer ${localStorage.getItem("authToken")}`,
  };
}

function adminHeaders() {
  return {
    Authorization: `Bearer ${localStorage.getItem("adminToken")}`,
  };
}

async function imageFrom(path: string, headers: Record<string, string>) {
  const response = await send(path, { headers });

  if (!response.ok) {
    throw await toApiError(response);
  }

  return URL.createObjectURL(await response.blob());
}

// ---------------------------------------------------------------- customer

export function fetchPublishedNewsletters(): Promise<PublishedNewsletter[]> {
  return requestJson<PublishedNewsletter[]>("/api/newsletters", {
    headers: clientHeaders(),
  });
}

/*
 * The pictures need the sign-in header, which an <img> tag cannot send, so
 * each is fetched and shown from a temporary address. The caller revokes it
 * with URL.revokeObjectURL when done.
 */
export function fetchNewsletterImage(
  newsletterId: number,
  photoId: number
): Promise<string> {
  return imageFrom(
    `/api/newsletters/${newsletterId}/photos/${photoId}/image`,
    clientHeaders()
  );
}

// ------------------------------------------------------------------- admin

// The picture of any photo, from Manage Memory Wall's admin address.
export function fetchAdminNewsletterImage(photoId: number): Promise<string> {
  return imageFrom(`/api/admin/memory-wall/photos/${photoId}/image`, adminHeaders());
}

export function uploadNewsletterPhoto(
  file: File
): Promise<{ id: number; marker: string }> {
  const form = new FormData();

  form.append("file", file);

  return requestJson<{ id: number; marker: string }>(
    "/api/admin/newsletter/photos",
    {
      method: "POST",
      headers: adminHeaders(),
      body: form,
    }
  );
}

export async function deleteNewsletter(id: number): Promise<void> {
  const response = await send(`/api/admin/newsletter/${id}`, {
    method: "DELETE",
    headers: adminHeaders(),
  });

  if (!response.ok) {
    throw await toApiError(response);
  }
}

export { ApiError };
