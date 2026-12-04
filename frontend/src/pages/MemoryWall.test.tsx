import { afterEach, describe, expect, it, vi } from "vitest";
import { act, fireEvent, screen, within } from "@testing-library/react";

import MemoryWall from "./MemoryWall";
import type { WallMonth } from "../api/memoryWallApi";
import { mockFetchSequence, renderPage } from "../test/helpers";

const SLIDE_MS = 7000;

const OCTOBER: WallMonth = {
  key: "2026-10",
  label: "October 2026",
  photos: [
    {
      id: 1,
      altText: "Children at the park",
      uploadedAt: "2026-10-12T10:00:00",
      uploadedOn: "October 12, 2026",
    },
    {
      id: 2,
      altText: "A birthday cake",
      uploadedAt: "2026-10-05T10:00:00",
      uploadedOn: "October 5, 2026",
    },
  ],
};

const SEPTEMBER: WallMonth = {
  key: "2026-09",
  label: "September 2026",
  photos: [
    {
      id: 3,
      altText: "A butterfly on a flower",
      uploadedAt: "2026-09-20T10:00:00",
      uploadedOn: "September 20, 2026",
    },
  ],
};

const MONTHS = [OCTOBER, SEPTEMBER];

function setReducedMotion(reduced: boolean) {
  vi.stubGlobal(
    "matchMedia",
    vi.fn((query: string) => ({
      matches: query === "(prefers-reduced-motion: reduce)" && reduced,
      media: query,
      onchange: null,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      addListener: vi.fn(),
      removeListener: vi.fn(),
      dispatchEvent: vi.fn(),
    }))
  );
}

function renderWall() {
  const result = renderPage("/memory-wall", <MemoryWall />);

  // jsdom does not consistently implement native dialog methods.
  // Simulate only open/close; the real component still handles slide
  // navigation, playback, announcements and restoring focus.
  const dialog = result.container.querySelector("dialog");
  if (!dialog) throw new Error("Memory Wall did not render its photo dialog.");

  Object.defineProperties(dialog, {
    showModal: {
      configurable: true,
      value: () => dialog.setAttribute("open", ""),
    },
    close: {
      configurable: true,
      value: () => {
        dialog.removeAttribute("open");
        dialog.dispatchEvent(new Event("close"));
      },
    },
  });

  return result;
}

async function showGallery(months: WallMonth[] = MONTHS, reduced = false) {
  setReducedMotion(reduced);
  const fetchMock = mockFetchSequence({ ok: true, body: months });
  renderWall();

  // Wait for the real fetch/render cycle before enabling fake timers.
  await screen.findByRole("region", { name: "Community memories" });
  return fetchMock;
}

function openPhoto(name: string) {
 const thumbnail = screen.getByRole("button", { name });
  thumbnail.focus();
  fireEvent.click(thumbnail);

  const dialog = screen.getByRole("dialog", { name: "Memory slideshow" });
  return { thumbnail, dialog, viewer: within(dialog) };
}

function advance(milliseconds: number) {
  act(() => {
    vi.advanceTimersByTime(milliseconds);
  });
}

afterEach(() => {
  vi.useRealTimers();
  // The project's src/test/setup.ts handles React cleanup and global mocks.
});

describe("Memory Wall: gallery and API", () => {
  it("shows the page heading and a loading message before the gallery", async () => {
    mockFetchSequence({ ok: true, body: MONTHS });
    renderWall();

    expect(
      screen.getByRole("heading", { level: 1, name: "Memory Wall" })
    ).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Loading memories");

    await screen.findByRole("region", { name: "Community memories" });
    expect(screen.queryByText("Loading memories…")).not.toBeInTheDocument();
  });

  it("loads the public wall without a sign-in token", async () => {
    const fetchMock = await showGallery();
    const [url, init] = fetchMock.mock.calls[0];

    expect(String(url)).toMatch(/\/api\/memory-wall$/);
    expect(new Headers(init?.headers).has("Authorization")).toBe(false);
  });

  it("shows named thumbnails from every month, with no slideshow controls yet", async () => {
    await showGallery();

    const gallery = within(
      screen.getByRole("region", { name: "Community memories" })
    );
    const thumbnails = gallery.getAllByRole("button");

    expect(thumbnails).toHaveLength(3);
    expect(thumbnails[0]).toHaveAccessibleName("Children at the park");
    expect(thumbnails[1]).toHaveAccessibleName("A birthday cake");
    expect(thumbnails[2]).toHaveAccessibleName("A butterfly on a flower");

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Next photo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Previous photo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /slideshow/i })).not.toBeInTheDocument();
  });

  it("shows a friendly empty state when there are no published photos", async () => {
    mockFetchSequence({ ok: true, body: [] });
    renderWall();

    expect(
      await screen.findByText("No photos have been published yet. Please check back soon.")
    ).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("reports a loading error and successfully retries", async () => {
    const fetchMock = mockFetchSequence(
      { ok: false, status: 500, body: { message: "Unavailable" } },
      { ok: true, body: MONTHS }
    );
    renderWall();

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t load the photos right now."
    );
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));

    expect(await screen.findByRole("button", { name: "A birthday cake" })).toBeVisible();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});

describe("Memory Wall: open photo viewer", () => {
  it("opens on the selected thumbnail with its image, caption, date and position", async () => {
    await showGallery();
    const { viewer } = openPhoto("A birthday cake");

    expect(viewer.getByRole("img", { name: "A birthday cake" })).toHaveAttribute(
      "src",
      expect.stringMatching(/\/api\/memory-wall\/photos\/2\/image$/)
    );
    expect(viewer.getByText("A birthday cake")).toBeInTheDocument();
    expect(viewer.getByText(/Photo 2 of 3/)).toHaveTextContent("October 5, 2026");
    expect(viewer.getByRole("button", { name: "Pause slideshow" })).toBeVisible();
  });

  it("supports both side arrows and wraps between the last and first photos", async () => {
    await showGallery();
    const { viewer } = openPhoto("Children at the park");

    fireEvent.click(viewer.getByRole("button", { name: "Previous photo" }));
    expect(viewer.getByRole("img", { name: "A butterfly on a flower" })).toBeVisible();

    fireEvent.click(viewer.getByRole("button", { name: "Next photo" }));
    expect(viewer.getByRole("img", { name: "Children at the park" })).toBeVisible();
  });

  it("supports keyboard arrows without pausing playback", async () => {
    await showGallery();
    const { dialog, viewer } = openPhoto("A birthday cake");

    fireEvent.keyDown(dialog, { key: "ArrowRight" });
    expect(viewer.getByRole("img", { name: "A butterfly on a flower" })).toBeVisible();

    fireEvent.keyDown(dialog, { key: "ArrowLeft" });
    expect(viewer.getByRole("img", { name: "A birthday cake" })).toBeVisible();
    expect(viewer.getByRole("button", { name: "Pause slideshow" })).toBeVisible();
  });

  it("closes the viewer and returns focus to the thumbnail that opened it", async () => {
    await showGallery();
    const { thumbnail, viewer } = openPhoto("A birthday cake");

    const close = viewer.getByRole("button", { name: "Close" });
    close.focus();
    fireEvent.click(close);

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(thumbnail).toHaveFocus();
  });

  it("opens a single photo without arrows or playback controls", async () => {
    await showGallery([SEPTEMBER]);
    const { viewer } = openPhoto("A butterfly on a flower");

    expect(viewer.getByText(/Photo 1 of 1/)).toBeVisible();
    expect(viewer.queryByRole("button", { name: "Previous photo" })).not.toBeInTheDocument();
    expect(viewer.queryByRole("button", { name: "Next photo" })).not.toBeInTheDocument();
    expect(viewer.queryByRole("button", { name: /slideshow/i })).not.toBeInTheDocument();
    expect(viewer.getByRole("button", { name: "Close" })).toBeVisible();
  });
});

describe("Memory Wall: slideshow timing", () => {
  it("advances automatically seven seconds after opening and wraps to the first photo", async () => {
    await showGallery();
    vi.useFakeTimers();
    const { viewer } = openPhoto("A butterfly on a flower");

    advance(SLIDE_MS - 1);
    expect(viewer.getByRole("img", { name: "A butterfly on a flower" })).toBeVisible();

    advance(1);
    expect(viewer.getByRole("img", { name: "Children at the park" })).toBeVisible();

    advance(SLIDE_MS);
    expect(viewer.getByRole("img", { name: "A birthday cake" })).toBeVisible();
  });

  it("keeps playing after an arrow click and gives the chosen photo a fresh seven seconds", async () => {
    await showGallery();
    vi.useFakeTimers();
    const { viewer } = openPhoto("Children at the park");

    advance(6000);
    fireEvent.click(viewer.getByRole("button", { name: "Next photo" }));
    expect(viewer.getByRole("img", { name: "A birthday cake" })).toBeVisible();
    expect(viewer.getByRole("button", { name: "Pause slideshow" })).toBeVisible();

    // The old timer would have fired one second after the click.
    // Even after 6,999 ms, the manually selected photo must still be visible.
    advance(6999);
    expect(viewer.getByRole("img", { name: "A birthday cake" })).toBeVisible();

    advance(1);
    expect(viewer.getByRole("img", { name: "A butterfly on a flower" })).toBeVisible();
  });

  it("keeps a manually paused slideshow paused after an arrow click, until Play is pressed", async () => {
    await showGallery();
    vi.useFakeTimers();
    const { viewer } = openPhoto("Children at the park");

    fireEvent.click(viewer.getByRole("button", { name: "Pause slideshow" }));
    fireEvent.click(viewer.getByRole("button", { name: "Next photo" }));
    advance(SLIDE_MS * 2);

    expect(viewer.getByRole("img", { name: "A birthday cake" })).toBeVisible();

    fireEvent.click(viewer.getByRole("button", { name: "Play slideshow" }));
    advance(SLIDE_MS);
    expect(viewer.getByRole("img", { name: "A butterfly on a flower" })).toBeVisible();
  });

  it("starts paused for reduced motion and plays only when explicitly requested", async () => {
    await showGallery(MONTHS, true);
    vi.useFakeTimers();
    const { viewer } = openPhoto("A birthday cake");

    expect(viewer.getByRole("button", { name: "Play slideshow" })).toBeVisible();
    advance(SLIDE_MS * 2);
    expect(viewer.getByRole("img", { name: "A birthday cake" })).toBeVisible();

    fireEvent.click(viewer.getByRole("button", { name: "Play slideshow" }));
    advance(SLIDE_MS);
    expect(viewer.getByRole("img", { name: "A butterfly on a flower" })).toBeVisible();
  });
});
describe("Memory Wall: mobile swipe", () => {
  function swipe(image: HTMLElement, dx: number, dy = 0) {
    const start = { identifier: 1, clientX: 150, clientY: 120 };
    const end = { ...start, clientX: 150 + dx, clientY: 120 + dy };

    fireEvent.touchStart(image, { touches: [start], changedTouches: [start] });
    fireEvent.touchEnd(image, { touches: [], changedTouches: [end] });
  }

  it("swipes left and right without changing the visitor's playback choice", async () => {
    await showGallery();
    vi.useFakeTimers();
    const { viewer } = openPhoto("Children at the park");
    const image = () => viewer.getByRole("img");

    advance(6000);
    swipe(image(), -90);
    expect(image()).toHaveAccessibleName("A birthday cake");

    // The swipe gives the new photo a fresh seven seconds.
    advance(6999);
    expect(image()).toHaveAccessibleName("A birthday cake");
    advance(1);
    expect(image()).toHaveAccessibleName("A butterfly on a flower");

    fireEvent.click(viewer.getByRole("button", { name: "Pause slideshow" }));
    swipe(image(), 90);
    expect(image()).toHaveAccessibleName("A birthday cake");

    advance(SLIDE_MS * 2);
    expect(image()).toHaveAccessibleName("A birthday cake");
    expect(viewer.getByRole("button", { name: "Play slideshow" })).toBeVisible();
  });

  it("ignores a short tap, vertical scrolling, and a cancelled gesture", async () => {
    await showGallery(MONTHS, true);
    const { viewer } = openPhoto("Children at the park");
    const image = viewer.getByRole("img");

    swipe(image, -8, 3);
    swipe(image, -55, 110);

    const start = { identifier: 2, clientX: 150, clientY: 120 };
    fireEvent.touchStart(image, { touches: [start] });
    fireEvent.touchCancel(image);
    fireEvent.touchEnd(image, {
      touches: [],
      changedTouches: [{ ...start, clientX: 30 }],
    });

    expect(image).toHaveAccessibleName("Children at the park");
  });
});