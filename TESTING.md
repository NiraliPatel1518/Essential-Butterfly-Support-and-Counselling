# Testing – Essential Butterfly Support and Counselling

![Tests](https://github.com/NiraliPatel1518/Essential-Butterfly-Support-and-Counselling/actions/workflows/tests.yml/badge.svg)

This document describes how we test the Essential Butterfly website.
It lists our testing tools, how to run the tests, what each group of tests covers, and where to see live test runs.

## Summary

| Area | Tool | Number of tests | Result |
|---|---|---|---|
| Frontend (pages, components, routing, API address) | Vitest + React Testing Library | 1,035 (in 74 files) | 1,035 pass |
| Backend (unit, API, config, security rules, integration with a real database) | JUnit 5 + Mockito + MockMvc + Testcontainers + PostgreSQL | 1,298 | 1,298 pass |
| **Total automated tests** | | **2,333** | **2,333 pass, 0 skipped** |
| Sprint 4 checks that run in the pipeline (accessibility scan, nginx security settings, gateway security, end-to-end) | Playwright, axe-core, Node scripts | 38 page scans + 26 + 8 + 4 checks | All pass |
| Mobile layout (manual) | Chrome DevTools + Playwright screenshots | 12 pages x 3 screen sizes | See "Manual testing" |

Last full run: 9 December 2026 (backend: the CI/CD Pipeline run of the latest pull request; frontend: `npm test`). On 14 November the backend had 1,119 tests (608 service, 126 controller, 60 config and security, 325 integration). Since then 179 more were added; most of them are integration, API and service tests for the newsletter, UC-18, UC-19 and the Memory Wall (see "Sprint 4 automated tests"). Every service, controller and page in the project has its own tests. Frontend line coverage was 91.7% on 14 November (see "Test coverage").

## Testing tools

| Tool | What we use it for |
|---|---|
| **Vitest** | Runs the frontend tests. |
| **React Testing Library** | Opens a page in a fake browser, types into forms and clicks buttons like a real user. |
| **user-event** | Simulates real typing and clicking. |
| **jsdom** | A fake browser, so frontend tests run without opening Chrome. |
| **JUnit 5** | Runs the backend (Java) tests. |
| **Mockito** | Creates fake versions of the database, email sender and other services, so each class is tested on its own. |
| **MockMvc** | Sends HTTP requests to our API (with the real security rules) and checks the status code and response. |
| **Spring Boot Test** | Starts the real application for the integration tests. |
| **Testcontainers + Docker** | Starts a real, temporary PostgreSQL database for the integration tests and removes it afterwards. |
| **GitHub Actions** | Runs the tests automatically on each push and pull request. |
| **Playwright** | Opens a real Chromium browser for the end-to-end tests and the accessibility scan. |
| **axe-core** | Scans each page for accessibility problems (WCAG 2.0 and 2.1, levels A and AA). |
| **Node test scripts** | Small scripts in `frontend/scripts/` that check the nginx settings and send real requests to the running gateway. |
| **Docker Compose** | Starts the whole site (database, backend, frontend, gateway) for the Sprint 4 checks. |
| **Chrome DevTools / Playwright** | Manual and screenshot-based mobile layout testing. |

## How we test (test levels)

1. **Unit tests (backend services):** test one class at a time. The database and email sender are replaced with fakes (mocks), so tests are fast and need no database.
2. **API tests (backend controllers):** send an HTTP request to an endpoint and check the status code (200, 201, 400, 401, 403, 423) and message.
3. **Integration tests (backend flows):** start the real application with a real PostgreSQL database and walk through a full user journey, for example *signup, verify the email, log in*. The real security rules, validation, services and database all work together. Only the outside world is faked (see "Safety").
4. **Frontend component tests:** render one page, fill in the form like a user, and check what the user sees. The backend is replaced with a fake `fetch`, so the backend does not need to be running.
5. **Manual testing:** check the layout on phone and tablet sizes.

Every test follows the same pattern: **Arrange** (set up data), **Act** (do the action), **Assert** (check the result).

## How to run the tests

### Frontend

```bash
cd frontend
npm install
npm run build
npm test
```

`npm run build` is also run by GitHub Actions before the tests. It catches TypeScript errors.

### Backend

Needs Java 17 or newer. **Docker Desktop must be running** (the integration tests start a PostgreSQL container).

```bash
cd essential-butterfly-backend
./mvnw test
```

On Windows use `.\mvnw.cmd` instead of `./mvnw`.

Useful variations:

```bash
# Only the integration tests (needs Docker)
./mvnw test "-Dtest=*IntegrationTest"

# Only the unit and API tests (no Docker needed)
./mvnw test "-Dtest=*ServiceTest,*ControllerTest"

# One test class
./mvnw test "-Dtest=NewsletterFlowIntegrationTest"
```

The first integration run downloads the PostgreSQL image, so it takes longer.

### Sprint 4 checks (security, accessibility, end-to-end)

The nginx check needs only Node. The other three need the whole site running, so start it first (Docker Desktop must be running):

```bash
docker compose up -d --build
docker compose restart gateway   # only needed if the backend was recreated
cd frontend
npm ci
npx playwright install chromium  # first time only

npm run test:nginx     # nginx security settings (no Docker needed)
npm run test:a11y      # accessibility scan of 8 pages at 2 widths
npm run test:gateway   # security headers, upload limit, rate limit
npm run test:e2e       # Memory Wall slideshow in a real browser
```

Wait about a minute after `docker compose up` before the last three, because the backend needs time to start. If the Memory Wall or Appointments pages are switched OFF in the admin area, the scan and the end-to-end tests cannot open them. CI always starts with a fresh database, so this does not happen there.

## Safety: no real SMS or email in tests

- **SMS (Twilio):** the free Twilio plan has only 100 messages and the rest are kept for the demo. The integration tests set the Twilio settings to empty, so the app stops with "Phone verification is not configured" before it contacts Twilio. This is true even if real Twilio keys exist on the computer. The unit tests replace the sender with a fake.
- **Email (Gmail):** the mail sender is replaced by a mock. Tests check *who* would receive an email, but nothing is sent.
- **Codes and tokens:** the tests put known codes into the test database, so the "enter the code" steps can be tested fully.
- **Admin account:** the integration tests that need an admin set a test email and password in the test settings only. No real credentials are used or stored.
- **Clean database:** every integration test is rolled back at the end, and each flow uses its own temporary database.

## Live test runs (GitHub Actions)

Tests run automatically on GitHub every time someone pushes code or opens a pull request.

| Workflow | Job | What it runs |
|---|---|---|
| **Tests** (`.github/workflows/tests.yml`) | Frontend tests (Vitest) | `npm run build`, then all frontend tests |
| **CI/CD Pipeline** (`.github/workflows/ci-cd.yml`) | Build Backend and Run Tests | `mvn clean package`, which builds the backend and runs all 1,298 backend tests (GitHub provides Docker for the integration tests) |
| | Build and Test Frontend | `npm run build` and the frontend tests |
| | Docker Build and Integration Tests | Builds the containers, starts them, checks the database, backend and frontend, then runs the accessibility scan, the nginx security settings check, the end-to-end tests and the gateway security tests |
| | Publish Docker Images | Only on `main`, and only if all jobs above passed |
| **Deploy to ECS** (`.github/workflows/deploy.yml`) | Deploy | Only on `main`, only after the CI/CD Pipeline succeeded; then the post-deployment smoke test |

**If any test fails, the pipeline stops:** the failed job turns red, the images are not published and the site is not deployed. Test reports (accessibility, nginx, gateway, end-to-end) are saved with each run as the `accessibility-and-integration-reports` artifact.

**How to see them:**

1. Open the repository on GitHub.
2. Click the **Actions** tab.
3. Click the latest run.
4. Green tick = all tests passed. Red cross = a test failed.
5. Open a failed job and scroll to the red lines to see the name of the failed test.

The badge at the top of this file shows the result of the latest **Tests** run.

## Sprint 4 automated tests

These tests cover only the new Sprint 4 use cases. They run automatically in the pipeline.

| Use case | What is tested | Tests | Tool | Pipeline job |
|---|---|---|---|---|
| UC-13 CI/CD pipeline | Every push builds and tests the site. A failed test stops publishing and deploying. | Pipeline itself | GitHub Actions | All jobs |
| UC-13 / security | Both nginx files (development gateway and production) keep the security headers, the 26 MB upload limit, the request rate limit, the connection limit and the hidden server version | 26 checks (13 per file) | Node script `nginx-config-check.mjs` | Docker Build and Integration Tests |
| UC-13 / security | The running gateway sends the security headers on pages, API answers and error pages, hides the nginx version, answers 200 on `/gateway-health`, refuses an upload over 26 MB with 413, does not refuse a small request, and slows down 150 requests sent at once | 8 checks | Node script `gateway-security.mjs` | Docker Build and Integration Tests |
| UC-14 real database and photo storage | Photos are stored through local or S3 storage with the same rules (type, size, name) | `LocalPhotoStorageTest` (13), `S3PhotoStorageTest` (7) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-15 Memory Wall gallery and slideshow | Heading, loading, empty and error states with retry, named thumbnails, opening a photo with caption, date and position, side arrows and keyboard arrows, closing and returning focus, one photo has no controls, auto-advance after seven seconds and wrap, pause and play, reduced motion, swipe gestures | 16 | Vitest + React Testing Library (`MemoryWall.test.tsx`) | Build and Test Frontend |
| UC-15 Memory Wall slideshow | The page works through the gateway, API and database; the slideshow moves on by itself; a visitor can choose a photo, pause and play; no auto-play with reduced motion | 4 | Playwright (`e2e-memory-wall.mjs`) | Docker Build and Integration Tests |
| UC-15 / UC-16 accessibility | 19 pages (every public page, the legal pages, the sitemap and the not-found page) at 1280 px and 390 px have no WCAG 2.0 and 2.1 A and AA errors | 38 page scans | Playwright + axe-core (`accessibility.mjs`) | Docker Build and Integration Tests |
| UC-18 administrator manages customer accounts | Disable, enable and delete; only the appointments the administrator saw are cancelled; if the list changed nothing is changed; no double disable or enable; the "Notify customer" e-mail is due once; the text a disabled customer sees; calendar or e-mail problems give a warning and never undo the change | `CustomerAccountServiceTest` (18), `CustomerAccountWorkflowServiceTest` (7) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-18 disabled account | A signed-in client whose account is disabled gets 403 `AccountDisabledException` on every request; administrators, visitors, active clients and deleted accounts pass | `ActiveClientFilterTest` (5) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-19 customer cancels a booking | A reason is required; only the client's own requested or confirmed bookings that have not started can be cancelled; at most 2 cancellations a day; the booking is marked as cancelled by the client | `ClientCancelBookingTest` (12) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-19 follow-up steps | The calendar event is removed and the administrators are e-mailed; a calendar or e-mail problem never undoes the cancellation | `ClientCancellationWorkflowServiceTest` (4) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-18 API endpoints | The customer list, upcoming appointments, disable, enable, notify and delete pass the right values to the services and the signed-in administrator; missing bodies mean no appointments are cancelled | `AdminCustomerControllerTest` (10) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-19 API endpoints | The cancel endpoint passes the booking, the reason and the client on and passes service refusals on; the administrator gets the ids of the newest client cancellations | `ClientCancelControllerTest` (4) | JUnit 5 + Mockito | Build Backend and Run Tests |
| UC-18 and UC-19 full flows | Through the real security chain, services and a real database: a client cancels a booking and the slot opens again; the administrators are e-mailed; a reason is required; another client's booking is a 404; a booking cannot be cancelled twice; the administrator disables a customer and the agreed bookings are cancelled and their slots freed; a disabled customer gets 403 on the next request and works again once enabled; "account enabled" e-mail is sent once; deleting removes the account; access rules (401 and 403) | `CustomerAccountAndCancelFlowIntegrationTest` (17) | JUnit 5 + MockMvc + Testcontainers PostgreSQL | Build Backend and Run Tests |
| UC-15 Memory Wall photo life cycle | Without rolling back: upload, database row, file in the storage folder with the same bytes, publish, public picture, then delete removes the row **and the file**; a refused upload leaves no row and no file; deleting one photo keeps the other photo's file. Test rows and files are removed after every test | `MemoryWallLifecycleIntegrationTest` (3) | JUnit 5 + MockMvc + Testcontainers PostgreSQL | Build Backend and Run Tests |
| UC-13 post-deployment smoke test | After every deploy, the live site is tested: home page is the React app, the API answers, a protected route refuses a visitor (401), security headers are present, the server version is hidden. The deploy turns red if one fails | `scripts/deploy/post-deploy-smoke.sh` (5 checks) | Bash + curl | Deploy to ECS (needs the `SITE_URL` variable) |
| UC-18 screens | Admin customers page (list, disable, enable, notify, delete and their warnings), the account status check, the "account disabled" popup, the watcher that signs a disabled customer out, and the customer API calls | 58 (`AdminCustomers.test.tsx` 24, `ClientAccountWatch.test.tsx` 11, `customerAccountApi.test.ts` 11, `accountStatus.test.ts` 8, `AccountDisabledDialog.test.tsx` 4) | Vitest + React Testing Library | Build and Test Frontend |
| UC-19 screens | My Bookings: the Cancel Booking button, the popup, the required reason, the daily limit message, what the page shows afterwards; admin booking card: the customer's reason; admin dashboard: the new-cancellations badge | 42 (`MyBookingsCancel.test.tsx` 18, `AdminAppointmentCardClientCancel.test.tsx` 9, `AdminDashboardCancellationBadge.test.tsx` 7, `cancellationBadge.test.ts` 8) | Vitest + React Testing Library | Build and Test Frontend |

Each script writes a report to `frontend/test-results/`. Each test has a comment that says what it checks and how.

### How the security tests work

- **Config check (static):** reads both nginx files as text and looks for every required setting. If one is missing, the script exits with an error and the pipeline stops. It needs no Docker.
- **Gateway check (live):** sends real HTTP requests to the running site. The backend and the gateway both send some headers, so the script accepts a header that appears twice as long as every copy has the correct value.
- **Rate limit:** the gateway allows 15 requests a second on `/api/` with a burst of 30. The test sends 150 requests at once and expects some to be refused and some to be allowed.

### How the end-to-end tests work

The first test uses the real site and whatever is in the database. The other three answer the photo list with three fake published photos, so the slideshow can be tested even when the database is empty (as it is in CI).

## Backend integration test flows (325 tests, counted on 14 November)

Each flow is one file in `essential-butterfly-backend/src/test/java/ca/sheridancollege/shtirthb/integration/`.

| Flow | File | Tests | What it checks |
|---|---|---|---|
| Signup, email verification, login | `AuthFlowIntegrationTest` | 19 | Signup creates an unverified account and sends a code; wrong, expired and too many codes; unverified login is blocked; client login; admin login with an email code; admin token opens the admin area |
| Intake request | `IntakeFlowIntegrationTest` | 18 | Client submits an intake (phone must be verified); duplicate rule; status page; admin accepts or rejects with a reason; clients cannot use admin pages |
| Testimonials | `TestimonialFlowIntegrationTest` | 23 | Consent, text and photo rules; admin approves, rejects, removes; where it is shown; at most 2 on the home page; website switch turns it off |
| Newsletter | `NewsletterFlowIntegrationTest` | 27 | Subscribe with consent; unsubscribe link and re-subscribe; admin draft, edit, preview, send; only active people get it; failed emails and retry |
| Password reset | `PasswordResetFlowIntegrationTest` | 15 | One-time token that lasts 30 minutes; same answer for unknown emails; new password works and old one stops; used, expired and wrong tokens; admin lock is cleared |
| Contact form | `ContactFlowIntegrationTest` | 11 | Visitor sends a message without logging in; validation; admin inbox, newest first; opening a message marks it viewed |
| Website updates | `WebsiteUpdateFlowIntegrationTest` | 24 | Admin creates, edits, publishes, unpublishes, deletes; photo and link rules; visitors see a preview, logged-in users see the full text; drafts stay hidden; website switch |
| Phone verification | `PhoneVerificationFlowIntegrationTest` | 19 | Phone format; code entry; wrong, expired and 5 wrong codes; new number replaces the old one only after its code works; resend limits. No SMS is sent |
| Admin account | `AdminAccountFlowIntegrationTest` | 20 | Admin profile; changing the login email with a code sent to the new address; wrong codes; the old token stops working; resend limits |
| Website pages and Resource Library | `ContentAndResourcesFlowIntegrationTest` | 26 | Admin edits and publishes the Services, About and Privacy pages; drafts stay hidden from visitors; resources with links or files are added, changed, published, hidden and removed; unsafe files and links are refused and recorded; the recent-changes log; website switch |
| Memory Wall | `MemoryWallFlowIntegrationTest` | 31 | Admin uploads photos (they start as pending); photo and size limits; admin selects which photos are public; testimonial photos need an approved testimonial; delete removes the photo; visitors see only published photos, grouped by month; website switch turns the wall off |
| Appointments | `AppointmentsFlowIntegrationTest` | 57 | Weekly availability and open times; client requests a time; admin confirms, declines or cancels with a reason; calendar and invitation email; session feedback; clients see only their own bookings; clients cannot use admin pages |
| Startup and database | `ApplicationStartupIntegrationTest` and 3 repository test files | 35 | The whole app starts on PostgreSQL; all tables are created; admin account is created from the settings; database rules (for example, two accounts cannot share an email) |

## Frontend tests (1,035 tests in 74 files; the per-file counts below were taken on 14 November, so newer files are listed in "Sprint 4 automated tests")

Each test file sits next to the page or component it tests.

| File | Tests |
|---|---|
| `src/App.test.tsx` | 14 |
| `src/api/api.test.ts` | 5 |
| `src/api/appointmentApi.test.ts` | 43 |
| `src/api/contentApi.test.ts` | 28 |
| `src/api/memoryWallApi.test.ts` | 19 |
| `src/components/AdminAccountSettings.test.tsx` | 13 |
| `src/components/AdminLoginOtpModal.test.tsx` | 11 |
| `src/components/Footer.test.tsx` | 1 |
| `src/components/IntakeAccessGuard.test.tsx` | 12 |
| `src/components/Navbar.test.tsx` | 5 |
| `src/components/NewsletterSignup.test.tsx` | 3 |
| `src/components/PhoneVerificationModal.test.tsx` | 15 |
| `src/components/ProtectedRoute.test.tsx` | 9 |
| `src/components/PublicFeatureRoute.test.tsx` | 4 |
| `src/components/SessionTimeout.test.tsx` | 7 |
| `src/content/pageLayouts.test.ts` | 29 |
| `src/context/PublicFeatureContext.test.tsx` | 5 |
| `src/hooks/useAdminSession.test.tsx` | 7 |
| `src/hooks/usePageContent.test.tsx` | 5 |
| `src/hooks/usePublishedContent.test.tsx` | 7 |
| `src/pages/About.test.tsx` | 8 |
| `src/pages/AdminAppointmentCard.test.tsx` | 49 |
| `src/pages/AdminAppointments.test.tsx` | 45 |
| `src/pages/AdminContent.test.tsx` | 5 |
| `src/pages/AdminContentActivity.test.tsx` | 27 |
| `src/pages/AdminContentPages.test.tsx` | 40 |
| `src/pages/AdminDashboard.test.tsx` | 8 |
| `src/pages/AdminDashboardOverview.test.tsx` | 3 |
| `src/pages/AdminMemoryWall.test.tsx` | 52 |
| `src/pages/AdminNewsletter.test.tsx` | 13 |
| `src/pages/AdminResources.test.tsx` | 57 |
| `src/pages/AdminTestimonials.test.tsx` | 6 |
| `src/pages/AdminUpdates.test.tsx` | 17 |
| `src/pages/Appointments.test.tsx` | 27 |
| `src/pages/ClientDashboard.test.tsx` | 8 |
| `src/pages/ClientFeedbackContent.test.tsx` | 12 |
| `src/pages/ClientTestimonials.test.tsx` | 11 |
| `src/pages/Contact.test.tsx` | 5 |
| `src/pages/FeatureVisibility.test.tsx` | 10 |
| `src/pages/ForgotPassword.test.tsx` | 3 |
| `src/pages/ForgotPasswordErrors.test.tsx` | 5 |
| `src/pages/FormValidation.test.tsx` | 8 |
| `src/pages/Home.test.tsx` | 18 |
| `src/pages/InformationPages.test.tsx` | 3 |
| `src/pages/Intake.test.tsx` | 4 |
| `src/pages/IntakeErrors.test.tsx` | 8 |
| `src/pages/Login.test.tsx` | 11 |
| `src/pages/MemoryWall.test.tsx` | 16 (rewritten for the gallery and slideshow) |
| `src/pages/MyBookings.test.tsx` | 21 |
| `src/pages/NewsletterUnsubscribe.test.tsx` | 5 |
| `src/pages/PasswordReset.test.tsx` | 7 |
| `src/pages/PublicPages.test.tsx` | 3 |
| `src/pages/PublishedContentPages.test.tsx` | 17 |
| `src/pages/ResetPassword.test.tsx` | 4 |
| `src/pages/Resources.test.tsx` | 28 |
| `src/pages/Services.test.tsx` | 9 |
| `src/pages/Signup.test.tsx` | 7 |
| `src/pages/Testimonials.test.tsx` | 2 |
| `src/pages/Updates.test.tsx` | 2 |
| `src/utils/appointmentFormat.test.ts` | 18 |
| `src/utils/contentFormat.test.ts` | 4 |
| `src/utils/draftStorage.test.ts` | 8 |

## Test coverage (frontend)

Coverage shows how much of the code the tests run. It was measured with Vitest and the V8 coverage tool on 14 November 2026.

| Measure | Coverage |
|---|---|
| Lines | 91.7% (2,909 of 3,171) |
| Statements | 90.2% (3,051 of 3,381) |
| Functions | 88.6% (743 of 839) |
| Branches | 81.5% (1,975 of 2,423) |

The files with the lowest coverage are older Sprint 1 pages: `Updates` (51%), `Signup` (61%), `Testimonials` (69%), `Navbar` (70%), `AdminTestimonials` (73%) and `ClientDashboard` (74%). All other files are above 84%.

To measure it again: `cd frontend`, then `npx vitest run --coverage` (this needs the `@vitest/coverage-v8` package, which is not saved in the project). Backend coverage is not measured yet.

## Sprint 1 test cases (original list)

The tables below are the original Sprint 1 test cases with their IDs. Many more tests have been added since then (see the summary and flow tables above). The IDs below are kept as the Sprint 1 record.

Test IDs:
- `FE-...` = frontend test
- `BE-...` = backend unit test
- `API-...` = backend API (controller) test

Each test file has a comment above every test that explains what it checks.

### UC-01: Create Account / Log In (28 tests)

| ID | Level | Test case | Expected result | Status |
|---|---|---|---|---|
| FE-SIGNUP-01 | Frontend | Correct request is sent | The request goes to /api/auth/signup using POST; Full name, email, password and confirm password are all sent | ✅ Pass |
| FE-SIGNUP-02 | Frontend | Successful signup | A success message is shown; The user is sent to /login (after a short delay) | ✅ Pass |
| FE-SIGNUP-03 | Frontend | Passwords do not match | The message "Passwords do not match." is shown; No request is sent to the backend | ✅ Pass |
| FE-SIGNUP-04 | Frontend | Email already registered | The error message from the backend is shown | ✅ Pass |
| FE-SIGNUP-05 | Frontend | Backend is not running | A friendly "Unable to connect to the server" message is shown | ✅ Pass |
| FE-LOGIN-01 | Frontend | Successful client login | The request goes to the client login API; The token from the backend is saved as "authToken"; The user is sent to /client-dashboard | ✅ Pass |
| FE-LOGIN-02 | Frontend | Wrong email or password | The error message from the backend is shown; No token is saved | ✅ Pass |
| FE-LOGIN-03 | Frontend | Backend is not running | A friendly "Unable to connect to the server" message is shown | ✅ Pass |
| FE-LOGIN-04 | Frontend | Forgot password link | The "Forgot password" link points to /forgot-password | ✅ Pass |
| FE-LOGIN-05 | Frontend | Successful admin login | The request goes to the admin login API; The token is saved as "adminToken" (NOT as "authToken"); The admin is sent to /admin-dashboard | ✅ Pass |
| FE-LOGIN-06 | Frontend | Wrong admin email or password | The error message from the backend is shown; No admin token is saved | ✅ Pass |
| FE-LOGIN-07 | Frontend | Admin forgot password link | The "Forgot password" link points to /admin/forgot-password | ✅ Pass |
| BE-AUTH-01 | Backend unit | Valid signup | Extra spaces are removed from the name and email; The email is saved in lowercase; The password is saved in hashed form, never as plain text | ✅ Pass |
| BE-AUTH-02 | Backend unit | Email already exists | The error "An account with this email already exists" is thrown; No user is saved | ✅ Pass |
| BE-AUTH-03 | Backend unit | Duplicate check ignores email case | "JANE@MAIL.COM" is checked as "jane@mail.com"; So the same person cannot sign up twice using capital letters | ✅ Pass |
| BE-AUTH-04 | Backend unit | Passwords do not match | The error "Passwords do not match" is thrown; No user is saved and the password is not hashed | ✅ Pass |
| BE-AUTH-05 | Backend unit | Correct login | Login returns true when email and password are correct; Extra spaces and capital letters in the email do not matter | ✅ Pass |
| BE-AUTH-06 | Backend unit | Wrong password | Login returns false when the password does not match | ✅ Pass |
| BE-AUTH-07 | Backend unit | Email not registered | Login returns false when no account has this email; The password is not even checked | ✅ Pass |
| API-AUTH-01 | Backend API | Valid signup | The response is 201 Created with "Account created successfully"; The signup service is called | ✅ Pass |
| API-AUTH-02 | Backend API | Email already exists | The response is 400 Bad Request; The error message from the service is sent back | ✅ Pass |
| API-AUTH-03 | Backend API | Wrong email format | The response is 400 Bad Request; The service is never called (blocked by validation) | ✅ Pass |
| API-AUTH-04 | Backend API | Password too short | The response is 400 Bad Request; The service is never called (blocked by validation) | ✅ Pass |
| API-AUTH-05 | Backend API | Full name is empty | The response is 400 Bad Request | ✅ Pass |
| API-AUTH-06 | Backend API | Successful login | The response is 200 OK; The login token is sent back in the response; The token is made with the role "CLIENT" | ✅ Pass |
| API-AUTH-07 | Backend API | Wrong login details | The response is 401 Unauthorized with "Invalid email or password"; No token is created | ✅ Pass |
| API-AUTH-08 | Backend API | Password is empty | The response is 400 Bad Request | ✅ Pass |
| API-AUTH-09 | Backend API | Token should use lowercase email | The login token is created with the lowercase email | ✅ Pass (was skipped in Sprint 1, fixed since) |

### UC-02: Submit Intake Request or Contact Message (23 tests)

| ID | Level | Test case | Expected result | Status |
|---|---|---|---|---|
| FE-INTAKE-01 | Frontend | User is not logged in | The message "Please log in before submitting the intake form." is shown; No request is sent to the backend | ✅ Pass |
| FE-INTAKE-02 | Frontend | Successful submission | The request goes to the correct API URL; The login token is sent in the Authorization header; The form data is sent correctly; A success message is shown; The form is cleared after submission | ✅ Pass |
| FE-INTAKE-03 | Frontend | Backend returns an error | The error message from the backend is shown to the user | ✅ Pass |
| FE-INTAKE-04 | Frontend | Required fields are empty | The form is not sent when the user clicks submit without filling it in | ✅ Pass |
| FE-CONTACT-01 | Frontend | Correct request is sent | The request goes to /api/contact using POST; Name, email, subject and message are all sent | ✅ Pass |
| FE-CONTACT-02 | Frontend | Successful send | The thank you message is shown; The form is empty again | ✅ Pass |
| FE-CONTACT-03 | Frontend | Backend returns an error | The error message from the backend is shown | ✅ Pass |
| FE-CONTACT-04 | Frontend | Backend is not running | An error message is shown instead of a thank you message | ✅ Pass |
| FE-CONTACT-05 | Frontend | Required fields are empty | Nothing is sent when the user clicks "Send Message" with an empty form | ✅ Pass |
| BE-INTAKE-01 | Backend unit | Successful intake submission | The submission is linked to the logged-in user; All form fields are saved correctly; The status is "NEW" and the created date is set | ✅ Pass |
| BE-INTAKE-02 | Backend unit | User account not found | The error "User account not found" is thrown; No submission is saved | ✅ Pass |
| BE-INTAKE-03 | Backend unit | Intake already under review | If the user already has an intake with status "NEW",; No new submission is saved | ✅ Pass |
| BE-INTAKE-04 | Backend unit | Duplicate check uses the correct user and status | Before saving, the service checks for this user's intakes with status "NEW"; When none exist, the new intake is saved | ✅ Pass |
| BE-CONTACT-01 | Backend unit | Message is saved correctly | Extra spaces are removed from all fields; The email is saved in lowercase; The status is "NEW" and the created date is set | ✅ Pass |
| BE-CONTACT-02 | Backend unit | Public visitor (not logged in) | The message is saved without a linked user account | ✅ Pass |
| API-INTAKE-01 | Backend API | Successful intake submission | The response is 200 with "Intake submission received successfully"; The user's email is taken from the login token, not from the form | ✅ Pass |
| API-INTAKE-02 | Backend API | Required fields are empty | The response is 400 Bad Request; The service is never called (blocked by validation) | ✅ Pass |
| API-INTAKE-03 | Backend API | User account not found | The response is 400 with "User account not found"; Example: an admin token is used, but admins are not client accounts | ✅ Pass |
| API-CONTACT-01 | Backend API | Valid contact message | Valid contact message | ✅ Pass |
| API-CONTACT-02 | Backend API | Email format is wrong | Email format is wrong | ✅ Pass |
| API-CONTACT-03 | Backend API | Subject is empty | Subject is empty | ✅ Pass |
| API-CONTACT-04 | Backend API | Message is empty | Message is empty | ✅ Pass |
| API-CONTACT-05 | Backend API | Service throws an error | Service throws an error | ✅ Pass |

### UC-03: Admin Logs In Securely (19 tests)

| ID | Level | Test case | Expected result | Status |
|---|---|---|---|---|
| FE-ADMPWD-01 | Frontend | Reset link has no token | The message "This password reset link is invalid." is shown; No request is sent to the backend | ✅ Pass |
| FE-ADMPWD-02 | Frontend | Password is too short | The message "Password must be at least 8 characters." is shown; No request is sent to the backend | ✅ Pass |
| FE-ADMPWD-03 | Frontend | Passwords do not match | The message "Passwords do not match." is shown; No request is sent to the backend | ✅ Pass |
| FE-ADMPWD-04 | Frontend | Successful admin password reset | The token from the link is sent to the backend with the new password; The admin success message is shown | ✅ Pass |
| FE-ADMPWD-05 | Frontend | Token is expired or already used | The error message from the backend is shown | ✅ Pass |
| BE-ADMAUTH-01 | Backend unit | Correct admin login | The admin account is returned when email and password are correct; Extra spaces and capital letters in the email do not matter | ✅ Pass |
| BE-ADMAUTH-02 | Backend unit | Wrong admin password | Nothing (null) is returned when the password does not match | ✅ Pass |
| BE-ADMAUTH-03 | Backend unit | Email is not an admin | Nothing (null) is returned when no admin has this email; The password is not even checked | ✅ Pass |
| BE-ADMAUTH-04 | Backend unit | Failed attempt is counted | One wrong password changes the count from 0 to 1; The new count is saved to the database | ✅ Pass |
| BE-ADMAUTH-05 | Backend unit | 4 failed attempts | The account is still NOT locked after the 4th wrong password | ✅ Pass |
| BE-ADMAUTH-06 | Backend unit | 5th failed attempt locks the account | After the 5th wrong password, the account is locked; The lock lasts about 15 minutes | ✅ Pass |
| BE-ADMAUTH-07 | Backend unit | Locked account | Login throws an error while the account is locked; This happens even if the password is correct; The password is not even checked | ✅ Pass |
| BE-ADMAUTH-08 | Backend unit | Lock time is over | When the lock has expired, the admin can log in again; The lock and the failed count are cleared | ✅ Pass |
| BE-ADMAUTH-09 | Backend unit | Successful login resets the count | After a correct login, the failed count goes back to 0; So old mistakes do not add up over time | ✅ Pass |
| BE-ADMAUTH-10 | Backend unit | Unlock after password reset | unlockAfterPasswordReset clears the lock and the failed count; The change is saved | ✅ Pass |
| API-ADMAUTH-01 | Backend API | Successful admin login | The response is 200 OK; The admin token is sent back in the response; The token is made with the role "ADMIN" | ✅ Pass |
| API-ADMAUTH-02 | Backend API | Wrong admin details | The response is 401 Unauthorized with "Invalid admin email or password"; No token is created | ✅ Pass |
| API-ADMAUTH-03 | Backend API | Wrong email format | The response is 400 Bad Request; The service is never called (blocked by validation) | ✅ Pass |
| API-ADMAUTH-04 | Backend API | Admin account is locked | The response is 423 Locked; The message tells the admin to use the password reset option; No token is created | ✅ Pass |

### UC-01 + UC-03 shared: tokens, sessions, password reset, navbar (46 tests)

| ID | Level | Test case | Expected result | Status |
|---|---|---|---|---|
| FE-PWD-01 | Frontend | Email field is empty | The message "Please enter your email address." is shown; No request is sent to the backend | ✅ Pass |
| FE-PWD-02 | Frontend | Client requests a reset link | The request uses type=CLIENT; Special characters in the email (like +) are encoded correctly; The same general message is shown (it does not reveal if the email exists) | ✅ Pass |
| FE-PWD-03 | Frontend | Admin requests a reset link | The admin page sends type=ADMIN (not CLIENT) | ✅ Pass |
| FE-PWD-04 | Frontend | Reset link has no token | The message "This password reset link is invalid." is shown; No request is sent to the backend | ✅ Pass |
| FE-PWD-05 | Frontend | Password is too short | The message "Password must be at least 8 characters." is shown; No request is sent to the backend | ✅ Pass |
| FE-PWD-06 | Frontend | Passwords do not match | The message "Passwords do not match." is shown; No request is sent to the backend | ✅ Pass |
| FE-PWD-07 | Frontend | Successful password reset | The token from the link is sent to the backend with the new password; A success message is shown | ✅ Pass |
| FE-PWD-08 | Frontend | Token is expired or already used | The error message from the backend is shown | ✅ Pass |
| FE-NAV-01 | Frontend | Nobody is logged in | "Client Login" is shown and links to /login; "Sign Out" is NOT shown | ✅ Pass |
| FE-NAV-02 | Frontend | Client is logged in | "Sign Out" is shown instead of "Client Login" | ✅ Pass |
| FE-NAV-03 | Frontend | Admin is logged in | "Sign Out" is shown for an admin too | ✅ Pass |
| FE-NAV-04 | Frontend | Sign Out | Both the client and admin tokens are removed; The user is sent to the Home page | ✅ Pass |
| FE-NAV-05 | Frontend | Navigation links | Home, About Casey, Services & Supports, Contact and Intake links exist; Each link points to the correct page | ✅ Pass |
| FE-SESSION-01 | Frontend | Client Login with ?sessionExpired=true | The message "Your session has expired. Please log in again." is shown | ✅ Pass |
| FE-SESSION-02 | Frontend | Normal Client Login visit | The session expired message is NOT shown | ✅ Pass |
| FE-SESSION-03 | Frontend | Admin Login with ?sessionExpired=true | The session expired message is shown on the admin page too | ✅ Pass |
| FE-SESSION-04 | Frontend | Client is inactive for 30 minutes | The client token is removed; The user is sent to /login?sessionExpired=true | ✅ Pass |
| FE-SESSION-05 | Frontend | Admin is inactive for 30 minutes | The admin token is removed; The admin is sent to /admin-login?sessionExpired=true | ✅ Pass |
| FE-SESSION-06 | Frontend | User is active | Moving the mouse restarts the timer; So an active user is NOT logged out after 30 minutes in total | ✅ Pass |
| FE-SESSION-07 | Frontend | Nobody is logged in | The user is not redirected anywhere | ✅ Pass |
| BE-PWD-01 | Backend unit | Client requests a reset link | A CLIENT token is saved for the correct user; The token is not empty and not used yet; The token expires in about 30 minutes | ✅ Pass |
| BE-PWD-02 | Backend unit | Email is not registered | No error is thrown (so attackers cannot tell which emails exist); No token is created | ✅ Pass |
| BE-PWD-03 | Backend unit | Admin requests a reset link | An ADMIN token is saved for the correct admin | ✅ Pass |
| BE-PWD-04 | Backend unit | Admin email not found | No token is created | ✅ Pass |
| BE-PWD-05 | Backend unit | Every request gets a new token | Two reset requests create two different tokens | ✅ Pass |
| BE-PWD-06 | Backend unit | Successful client password reset | The new password is saved in hashed form; The token is marked as used, so it cannot be used again | ✅ Pass |
| BE-PWD-07 | Backend unit | Successful admin password reset | The admin password is changed; A locked admin account is unlocked (failed count back to 0); The client table is not touched | ✅ Pass |
| BE-PWD-08 | Backend unit | Token does not exist | Reset fails; No new password is created | ✅ Pass |
| BE-PWD-09 | Backend unit | Token was already used | Reset fails; The user is not changed | ✅ Pass |
| BE-PWD-10 | Backend unit | Token has expired | Reset fails; The user is not changed | ✅ Pass |
| BE-PWD-11 | Backend unit | User account was deleted | Reset fails; The token is NOT marked as used | ✅ Pass |
| BE-JWT-01 | Backend unit | Token is accepted | A token made by JwtService can be read by the decoder; The token holds the correct email | ✅ Pass |
| BE-JWT-02 | Backend unit | Token lifetime | The token is valid for exactly 24 hours; The token is not already expired | ✅ Pass |
| BE-JWT-03 | Backend unit | Tampered token | If someone changes even the last 2 characters of a token, | ✅ Pass |
| BE-JWT-04 | Backend unit | Fake token | A random string is not accepted as a token | ✅ Pass |
| BE-JWT-05 | Backend unit | Client role | A token made for a client holds role = "CLIENT" | ✅ Pass |
| BE-JWT-06 | Backend unit | Admin role | A token made for an admin holds role = "ADMIN" | ✅ Pass |
| BE-JWT-07 | Backend unit | Spring Security understands the role | An admin token becomes the permission "ROLE_ADMIN"; A client token becomes "ROLE_CLIENT" (and NOT "ROLE_ADMIN") | ✅ Pass |
| API-PWD-01 | Backend API | Client asks for a reset link | The response is 200 OK; Only the client reset is called (not the admin one) | ✅ Pass |
| API-PWD-02 | Backend API | Admin asks for a reset link | The response is 200 OK; The admin reset is called; "admin" in lowercase also works | ✅ Pass |
| API-PWD-03 | Backend API | Unknown account type | The response is 400 with "Invalid account type"; The service is never called | ✅ Pass |
| API-PWD-04 | Backend API | Email is not registered | The response is 200 with the same general message; So nobody can find out which emails have accounts | ✅ Pass |
| API-PWD-05 | Backend API | Successful password reset | The response is 200 with "Password reset successfully" | ✅ Pass |
| API-PWD-06 | Backend API | Passwords do not match | The response is 400 with "Passwords do not match"; The service is never called | ✅ Pass |
| API-PWD-07 | Backend API | Invalid or expired token | The response is 400 with the token error message | ✅ Pass |
| API-PWD-08 | Backend API | New password too short | The response is 400 Bad Request; The service is never called (blocked by validation) | ✅ Pass |

### All use cases: email and phone format checks (16 tests)

| ID | Level | Test case | Expected result | Status |
|---|---|---|---|---|
| FE-VALID-01 | Frontend | Client Login with an incomplete email | The message "Please enter a valid email address such as name@example.com." is shown; No request is sent to the backend | ✅ Pass |
| FE-VALID-02 | Frontend | Admin Login with an incomplete email | The same clear error is shown on the admin page; No request is sent to the backend | ✅ Pass |
| FE-VALID-03 | Frontend | Signup with an incomplete email | The account is not created (no request is sent) | ✅ Pass |
| FE-VALID-04 | Frontend | Contact message with an incomplete email | The message is not sent | ✅ Pass |
| FE-VALID-05 | Frontend | Intake with an incomplete email | When "Email" is the contact method, "alex@mail" is not accepted; The intake form is not sent | ✅ Pass |
| FE-VALID-06 | Frontend | Client Login with a correct email | A normal email is accepted and the login request is sent | ✅ Pass |
| FE-VALID-07 | Frontend | Only numbers are kept | Typing "(416) 555-1234" keeps only "4165551234" | ✅ Pass |
| FE-VALID-08 | Frontend | Maximum 10 digits | Extra digits after the 10th are not added | ✅ Pass |
| FE-VALID-09 | Frontend | Second intake while the first is under review | The message from the backend is shown to the user | ✅ Pass |
| API-EMAIL-01 | Backend API | Signup with an incomplete email | "jane@mail" (no .com) is rejected with 400; The account is not created | ✅ Pass |
| API-EMAIL-02 | Backend API | Login with an incomplete email | "jane@mail" is rejected with 400; No login check and no token | ✅ Pass |
| API-EMAIL-03 | Backend API | Contact message with an incomplete email | "jane@mail" is rejected with 400; The message is not saved | ✅ Pass |
| API-EMAIL-04 | Backend API | Contact message with a correct email | A normal email like jane.doe+test@mail.co is accepted | ✅ Pass |
| API-EMAIL-05 | Backend API | Forgot password with a wrong email | The response is 400 with "Please enter a valid email address"; No reset link is created | ✅ Pass |
| API-EMAIL-06 | Backend API | Forgot password cleans the client email | "  Jane@Mail.COM " is changed to "jane@mail.com" before it is used | ✅ Pass |
| API-EMAIL-07 | Backend API | Forgot password cleans the admin email | "ADMIN@Test.com" is changed to "admin@test.com" before it is used; Only the admin reset is called | ✅ Pass |

## Manual testing: mobile layout

Tested 12 pages on 3 screen sizes: iPhone SE (375px), iPhone Pro Max (430px) and iPad (820px).

| Page | Phone | Tablet |
|---|---|---|
| Home | Navigation menu missing, last section overlaps the image | Last section overlaps the image |
| Login / Signup / Admin Login | Pass | Pass |
| Forgot / Reset Password (client and admin) | Pass | Pass |
| Contact | Pass | Pass |
| Intake | Pass | Pass |
| Navbar (all pages) | No menu button on phones | Pass |
| Footer (all pages) | Phone and location icons missing, small text | Phone and location icons missing |

No page scrolls sideways on any screen size.

## Known issues

| Issue | Found by | Status |
|---|---|---|
| Login token used the email exactly as typed, but the database stores it in lowercase. | Test `API-AUTH-09` (Sprint 1) | Fixed. The test is no longer skipped and passes. |
| Navigation links are hidden on phones and there is no menu button. | Mobile testing (Sprint 1) | Check again after the client design changes. |
| If the Resource Library list cannot be loaded, the admin sees an empty list and no error message. The page clears the error right after it is set. | Frontend tests for `AdminResources` (Sprint 2) | Open. To be passed to the developer. The test describes the current behaviour. |
| If Google cannot be reached at all when a booking is confirmed, the warning says "Google said: null". | Backend tests for `GoogleCalendarService` (Sprint 2) | Open. To be passed to the developer. The booking itself is saved correctly. |
| Both the backend and the gateway send `X-Content-Type-Options` and `X-Frame-Options`, so these two headers appear twice. | Gateway security test (Sprint 4) | Harmless, both copies have the same value. The test accepts it. |
| An old local database created before the Flyway migrations stops the backend at `V1__add_safe_constraints.sql` (`login_otp_attempts` does not exist). A fresh database works. | Docker run on a local computer (Sprint 4) | Not a bug in the code. The backend developer confirmed on 3 December that this was fixed earlier and only happens with a very old local database. Fix: `docker compose down -v` (this deletes local data only). |
| The Home page test still looked for the old logo after the hero image was replaced by the butterfly video. The test passed on the old code and failed on the new code. | Frontend tests on the hero branch (Sprint 4) | Fixed in the same pull request. The test now checks the video and its poster image. |
| Test files can pass on the computer but fail in the pipeline, because the pipeline also type-checks them (`npm run build`). | UC-19 UI tests (Sprint 4) | Fixed. Run `npm run build` before every pull request. |
| Deleting a customer who has upcoming bookings returned a 500 error and nothing was deleted. The cancelled bookings still pointed to the deleted account when Hibernate saved. | Full-flow integration test `delete_removesTheAccount` (Sprint 4) | Fixed on 9 December by the backend developer (PR #83). The test now passes. |

## Not tested yet

- **More end-to-end tests.** Sprint 4 added end-to-end tests for the Memory Wall only. Other journeys (signup, booking, admin pages) are covered by integration and component tests, not by a real browser.
- **Backend coverage report.** It needs the JaCoCo plugin in `pom.xml`, which is a build change for the backend developer.
- **Manual accessibility checks.** The automated scan covers 19 public pages. Keyboard use, a screen reader and colour contrast on gradients still need a manual check, and the signed-in pages (admin and client) are not scanned.
- **Real Amazon S3 (UC-14 and UC-15).** The upload, storage, public picture and delete steps are tested with the real database and the local storage folder (`MemoryWallLifecycleIntegrationTest`). The S3 class is tested with a fake S3 client. Upload to the real bucket on the live site is checked by hand, so the free AWS limits are not used.
- **A browser upload test on the live site.** The end-to-end test checks the gallery and slideshow. It does not upload a photo, because that would add and delete data on the live database. The upload flow is covered by the integration tests above.
- **Performance and load testing.**
- **Other browsers** (Firefox, Safari). The tests run in a fake browser and the manual checks used Chrome.
- **Real outside services** (Twilio, Gmail, Google Calendar with a real account). This is on purpose, so no real messages are sent and the free limits are kept for the demo.
- **Manual mobile checks for the Sprint 2 pages** (Appointments, My Bookings, Memory Wall and the admin content screens).
- The Home, About and Services tests will need small updates if the client design changes again.
