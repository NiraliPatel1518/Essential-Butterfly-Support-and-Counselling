import { describe, it, expect, vi, beforeEach } from "vitest";
import { countUnseenCancellations, markCancellationsSeen } from "./cancellationBadge";

/*
 * Tests for cancellationBadge.ts (UC-19).
 *
 * The admin dashboard badge counts bookings cancelled by customers that the administrator has not seen yet.
 * "Seen" ids are remembered in the browser (localStorage). It checks that:
 *   - Every id is unseen at first, and seen ids are no longer counted.
 *   - Broken stored data never breaks the page.
 *   - Only the 500 newest ids are kept.
 */

const KEY = "adminSeenClientCancellations";

beforeEach(() => {
  localStorage.clear();
});

describe("countUnseenCancellations", () => {
  /*
   * Checks: With nothing seen, every cancellation is counted.
   * How:    Count 3 ids with an empty storage.
   */
  it("counts every id when nothing has been seen", () => {
    expect(countUnseenCancellations([1, 2, 3])).toBe(3);
  });

  /*
   * Checks: An empty list gives 0.
   * How:    Count an empty list.
   */
  it("is zero for no cancellations", () => {
    expect(countUnseenCancellations([])).toBe(0);
  });

  /*
   * Checks: Seen ids are not counted again, new ones are.
   * How:    Mark 1 and 2 as seen, then count 1, 2 and 3. Only 3 is new.
   */
  it("does not count ids that were seen", () => {
    markCancellationsSeen([1, 2]);

    expect(countUnseenCancellations([1, 2, 3])).toBe(1);
  });

  /*
   * Checks: Broken stored data is ignored.
   * How:    Store text that is not JSON, an object, and a list with texts. Everything counts as unseen
   *   (only real numbers in the list are used).
   */
  it("ignores broken stored data", () => {
    localStorage.setItem(KEY, "not json");
    expect(countUnseenCancellations([1])).toBe(1);

    localStorage.setItem(KEY, JSON.stringify({ a: 1 }));
    expect(countUnseenCancellations([1])).toBe(1);

    localStorage.setItem(KEY, JSON.stringify(["1", 2]));
    expect(countUnseenCancellations([1, 2])).toBe(1);
  });
});

describe("markCancellationsSeen", () => {
  /*
   * Checks: Marking adds to what was seen before.
   * How:    Mark 1, then mark 2. Both are stored.
   */
  it("keeps earlier ids when new ones are added", () => {
    markCancellationsSeen([1]);
    markCancellationsSeen([2]);

    expect(JSON.parse(localStorage.getItem(KEY) ?? "[]").sort()).toEqual([1, 2]);
  });

  /*
   * Checks: An empty list changes nothing.
   * How:    Mark an empty list and check nothing was stored.
   */
  it("does nothing for an empty list", () => {
    markCancellationsSeen([]);

    expect(localStorage.getItem(KEY)).toBeNull();
  });

  /*
   * Checks: Only the 500 newest ids (the largest) are kept.
   * How:    Mark 600 ids. The stored list has 500 and the smallest 100 are gone.
   */
  it("keeps only the 500 newest ids", () => {
    markCancellationsSeen(Array.from({ length: 600 }, (_, index) => index + 1));

    const stored: number[] = JSON.parse(localStorage.getItem(KEY) ?? "[]");
    expect(stored).toHaveLength(500);
    expect(Math.min(...stored)).toBe(101);
    expect(Math.max(...stored)).toBe(600);
  });

  /*
   * Checks: A blocked or full storage does not break the page.
   * How:    Make localStorage.setItem throw. Marking does not throw.
   */
  it("does not throw when the storage is blocked", () => {
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("full");
    });

    expect(() => markCancellationsSeen([1])).not.toThrow();
  });
});
