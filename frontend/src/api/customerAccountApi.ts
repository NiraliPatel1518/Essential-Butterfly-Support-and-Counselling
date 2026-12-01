import { ApiError, requestJson } from "./contentApi";

/*
 * Everything the customer-management screen says to the backend (UC-18).
 * Addresses go through apiUrl() inside the shared helpers of contentApi.ts,
 * so no server address is written here. Every function either returns data
 * or throws an ApiError whose message is safe to show to a person (status 401
 * means the administrator's sign-in expired).
 */

export type CustomerStatus = "ACTIVE" | "DISABLED";

export type CustomerAccount = {
  id: number;
  fullName: string;
  email: string;
  createdAt: string;
  status: CustomerStatus;
  emailVerified: boolean;
  // Enabled again and the "account enabled" e-mail is not sent yet.
  notifyPending: boolean;
  disabledAt: string | null;
};

export type UpcomingAppointment = {
  id: number;
  status: "REQUESTED" | "CONFIRMED";
  startsAt: string;
  endsAt: string;
};

export type CustomerActionResult = {
  // null after the account was deleted
  customer: CustomerAccount | null;
  // a follow-up step (e-mail, Google Calendar) that did not work, or null
  warning: string | null;
};

function adminHeaders(extra: Record<string, string> = {}) {
  return {
    Authorization: `Bearer ${localStorage.getItem("adminToken")}`,
    ...extra,
  };
}

const JSON_TYPE = { "Content-Type": "application/json" };

export function fetchCustomers(): Promise<CustomerAccount[]> {
  return requestJson<CustomerAccount[]>("/api/admin/customers", {
    headers: adminHeaders(),
  });
}

// What disabling or deleting this account would cancel.
export function fetchUpcomingAppointments(
  id: number
): Promise<UpcomingAppointment[]> {
  return requestJson<UpcomingAppointment[]>(
    `/api/admin/customers/${id}/upcoming-appointments`,
    { headers: adminHeaders() }
  );
}

// appointmentIds: the upcoming appointments the administrator agreed to cancel.
export function disableCustomer(
  id: number,
  appointmentIds: number[]
): Promise<CustomerActionResult> {
  return requestJson<CustomerActionResult>(
    `/api/admin/customers/${id}/disable`,
    {
      method: "POST",
      headers: adminHeaders(JSON_TYPE),
      body: JSON.stringify({ appointmentIds }),
    }
  );
}

export function enableCustomer(id: number): Promise<CustomerActionResult> {
  return requestJson<CustomerActionResult>(
    `/api/admin/customers/${id}/enable`,
    { method: "POST", headers: adminHeaders() }
  );
}

export function notifyCustomerEnabled(
  id: number
): Promise<CustomerActionResult> {
  return requestJson<CustomerActionResult>(
    `/api/admin/customers/${id}/notify-enabled`,
    { method: "POST", headers: adminHeaders() }
  );
}

export function deleteCustomer(
  id: number,
  appointmentIds: number[]
): Promise<CustomerActionResult> {
  const query = appointmentIds
    .map((value) => `appointmentIds=${encodeURIComponent(value)}`)
    .join("&");

  return requestJson<CustomerActionResult>(
    `/api/admin/customers/${id}${query ? `?${query}` : ""}`,
    { method: "DELETE", headers: adminHeaders() }
  );
}

export { ApiError };
