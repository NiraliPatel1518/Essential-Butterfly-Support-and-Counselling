/*
 * UC-19: the admin dashboard badge for bookings cancelled by customers.
 *
 * "Seen" means: shown on the Manage Appointments page in this browser. The
 * ids are remembered in localStorage (no database change); the badge counts
 * the client cancellations whose id has not been seen yet.
 */

const KEY = "adminSeenClientCancellations";
const KEEP = 500;

function readSeen(): number[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(KEY) ?? "[]");
    return Array.isArray(value)
      ? value.filter((id): id is number => typeof id === "number")
      : [];
  } catch {
    return [];
  }
}

export function markCancellationsSeen(ids: number[]) {
  if (ids.length === 0) return;

  const seen = new Set(readSeen());
  ids.forEach((id) => seen.add(id));

  try {
    // newest ids are the largest; keep the list short
    const kept = [...seen].sort((a, b) => b - a).slice(0, KEEP);
    localStorage.setItem(KEY, JSON.stringify(kept));
  } catch {
    // storage full or blocked: the badge just stays until next time
  }
}

export function countUnseenCancellations(ids: number[]): number {
  const seen = new Set(readSeen());
  return ids.filter((id) => typeof id === "number" && !seen.has(id)).length;
}
