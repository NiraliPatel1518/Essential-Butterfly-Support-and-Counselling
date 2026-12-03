import { describe, it, expect, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import AccountDisabledDialog from "./AccountDisabledDialog";

/*
 * Tests for AccountDisabledDialog (UC-18).
 *
 * This is the popup a disabled customer sees. It checks that:
 *   - It shows "Please contact the administrator." and the explanation.
 *   - The "Dear ..." notice is shown only when there is one.
 *   - OK calls the continue action exactly once.
 */

describe("AccountDisabledDialog", () => {
  /*
   * Checks: The popup has a title, a text and an OK button, and is named for screen readers.
   * How:    Render without a notice. The dialog is named by its title and described by its text.
   */
  it("shows the message, the explanation and an OK button", () => {
    render(<AccountDisabledDialog notice={null} onOk={() => {}} />);

    const dialog = screen.getByRole("dialog", { name: "Please contact the administrator." });
    expect(dialog).toHaveAttribute("aria-describedby", "account-disabled-text");
    expect(
      screen.getByText("Your account has been disabled, so you cannot sign in right now.")
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "OK" })).toBeInTheDocument();
  });

  /*
   * Checks: The notice about cancelled appointments is shown when there is one.
   * How:    Render with a notice and look for its text.
   */
  it("shows the notice about cancelled appointments", () => {
    render(
      <AccountDisabledDialog
        notice="Dear Ava, your access has been disabled and your upcoming appointment has been cancelled."
        onOk={() => {}}
      />
    );

    expect(screen.getByText(/your upcoming appointment has been cancelled/)).toBeInTheDocument();
  });

  /*
   * Checks: No notice paragraph is shown when there is no notice.
   * How:    Render without a notice. The dialog text has only the one explanation paragraph.
   */
  it("shows no notice when there is none", () => {
    render(<AccountDisabledDialog notice={null} onOk={() => {}} />);

    expect(screen.queryByText(/^Dear /)).not.toBeInTheDocument();
  });

  /*
   * Checks: OK calls the continue action once.
   * How:    Click OK and count the calls.
   */
  it("calls onOk once when OK is clicked", async () => {
    const onOk = vi.fn();
    render(<AccountDisabledDialog notice={null} onOk={onOk} />);

    await userEvent.setup().click(screen.getByRole("button", { name: "OK" }));

    expect(onOk).toHaveBeenCalledTimes(1);
  });
});
