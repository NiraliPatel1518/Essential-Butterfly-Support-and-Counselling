// End-to-end tests for the Memory Wall slideshow (UC-15) in a real browser.
//
// Checks: the page works through the whole running stack (browser, gateway,
//         frontend, backend API and database), and the slideshow behaves
//         correctly with published photos.
// How:    Playwright opens Chromium. Test 1 uses the real stack and whatever is
//         in the database. Tests 2 to 4 answer the photo list with three fake
//         published photos, open the slideshow from the gallery and test it on an
//         empty database.
//         Any failed check sets a non-zero exit code, so the CI/CD pipeline
//         stops and nothing is deployed.
import { chromium } from "playwright";
import { mkdir, writeFile } from "node:fs/promises";

const baseURL = process.env.E2E_BASE_URL || "http://localhost:5173";
const SLIDE_MS = 7000;

// A 1 x 1 pixel PNG, used as the photo.
const PIXEL = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64"
);

const THREE_PHOTOS = [
  {
    key: "2026-10",
    label: "October 2026",
    photos: [
      { id: 1, altText: "Children at the park", uploadedAt: "2026-10-12T10:00:00", uploadedOn: "October 12, 2026" },
      { id: 2, altText: "A birthday cake", uploadedAt: "2026-10-05T10:00:00", uploadedOn: "October 5, 2026" },
    ],
  },
  {
    key: "2026-09",
    label: "September 2026",
    photos: [
      { id: 3, altText: "A butterfly on a flower", uploadedAt: "2026-09-20T10:00:00", uploadedOn: "September 20, 2026" },
    ],
  },
];

const report = [];
const browser = await chromium.launch();

async function check(name, run) {
  try {
    await run();
    report.push({ name, passed: true });
    console.log(`PASS ${name}`);
  } catch (error) {
    report.push({ name, passed: false, error: error.message.split("\n")[0] });
    console.log(`FAIL ${name}: ${error.message.split("\n")[0]}`);
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

// Opens the page with the photo list answered by a fake list of photos.
async function openWithPhotos(context) {
  const page = await context.newPage();
  await page.route("**/api/memory-wall", (route) => route.fulfill({ json: THREE_PHOTOS }));
  await page.route("**/api/memory-wall/photos/*/image", (route) =>
    route.fulfill({ contentType: "image/png", body: PIXEL })
  );
  await page.clock.install();
  await page.goto(new URL("/memory-wall", baseURL).href);
  await page.getByRole("region", { name: "Community memories" }).waitFor({ state: "visible", timeout: 10000 });
  return page;
}

const position = (page, text) =>
  page.getByText(text).first().waitFor({ state: "visible", timeout: 5000 });

try {
  await check("the Memory Wall page works through the gateway, API and database", async () => {
    const context = await browser.newContext();
    try {
      const page = await context.newPage();
      const [apiAnswer] = await Promise.all([
        page.waitForResponse((response) => new URL(response.url()).pathname === "/api/memory-wall"),
        page.goto(new URL("/memory-wall", baseURL).href),
      ]);

      assert(apiAnswer.status() === 200, `The photo list answered ${apiAnswer.status()}`);
      const months = await apiAnswer.json();
      assert(Array.isArray(months), "The photo list is not a list");

      await page.getByRole("heading", { level: 1, name: /memory wall/i }).waitFor({ state: "visible", timeout: 10000 });
      const photoCount = months.flatMap((month) => month.photos).length;
      if (photoCount === 0) {
        await position(page, "No photos have been published yet");
      } else {
        await page.getByRole("region", { name: "Community memories" }).waitFor({ state: "visible", timeout: 10000 });
      }
    } finally {
      await context.close();
    }
  });

  // The wall shows a gallery of photos. Choosing one opens the slideshow in a popup.
  const slideshow = (page) => page.getByRole("dialog", { name: "Memory slideshow" });

  await check("choosing a photo opens the slideshow, which moves on by itself", async () => {
    const context = await browser.newContext();
    try {
      const page = await openWithPhotos(context);
      await page.getByRole("button", { name: "Children at the park" }).click();

      await slideshow(page).waitFor({ state: "visible", timeout: 5000 });
      await position(page, "Photo 1 of 3");
      await slideshow(page).getByRole("img", { name: "Children at the park" }).waitFor({ state: "visible" });

      await page.clock.runFor(SLIDE_MS + 500);
      await position(page, "Photo 2 of 3");
    } finally {
      await context.close();
    }
  });

  await check("a visitor can choose a photo, move between photos, pause and play", async () => {
    const context = await browser.newContext();
    try {
      const page = await openWithPhotos(context);

      await page.getByRole("button", { name: "A butterfly on a flower" }).click();
      await position(page, "Photo 3 of 3");
      await page.getByRole("button", { name: "Pause slideshow" }).waitFor({ state: "visible" });

      await page.getByRole("button", { name: "Next photo" }).click();
      await position(page, "Photo 1 of 3");
      await page.getByRole("button", { name: "Previous photo" }).click();
      await position(page, "Photo 3 of 3");

      await page.getByRole("button", { name: "Pause slideshow" }).click();
      await page.getByRole("button", { name: "Play slideshow" }).waitFor({ state: "visible" });

      await page.getByRole("button", { name: "Play slideshow" }).click();
      await page.getByRole("button", { name: "Pause slideshow" }).waitFor({ state: "visible" });
    } finally {
      await context.close();
    }
  });

  await check("the slideshow does not start by itself when the visitor prefers reduced motion", async () => {
    const context = await browser.newContext({ reducedMotion: "reduce" });
    try {
      const page = await openWithPhotos(context);
      await page.getByRole("button", { name: "Children at the park" }).click();

      await page.getByRole("button", { name: "Play slideshow" }).waitFor({ state: "visible" });
      await position(page, "Photo 1 of 3");

      await page.clock.runFor(SLIDE_MS * 2);
      await position(page, "Photo 1 of 3");
      assert(
        (await page.getByText("Photo 2 of 3").count()) === 0,
        "The slideshow moved on although the visitor prefers reduced motion"
      );
    } finally {
      await context.close();
    }
  });
} finally {
  await browser.close();
}

await mkdir("test-results", { recursive: true });
await writeFile("test-results/e2e-memory-wall.json", JSON.stringify(report, null, 2));

const failed = report.filter((item) => !item.passed).length;
console.log(`\n${report.length - failed} of ${report.length} checks passed.`);
if (failed > 0) process.exitCode = 1;
