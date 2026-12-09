import { supabase } from '@/auth/supabaseClient';

export const API_BASE_URL: string = (import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080').replace(/\/+$/, '');

export class ApiError extends Error {
  status: number;
  detail: string;
  errors?: Record<string, string>;
  code?: string;
  approvedTitle?: string;
  /** The ingredients a 400 `invalid_request` names, each with why it clashes with the user's food preferences. */
  conflicts?: { ingredient: string; reason: string }[];

  constructor(
    status: number,
    detail: string,
    errors?: Record<string, string>,
    code?: string,
    approvedTitle?: string,
    conflicts?: { ingredient: string; reason: string }[],
  ) {
    super(detail);
    this.status = status;
    this.detail = detail;
    this.errors = errors;
    this.code = code;
    this.approvedTitle = approvedTitle;
    this.conflicts = conflicts;
  }
}

let mfaRequiredHandler: (() => void) | null = null;

/** Registers the callback run when the API answers 401 `mfa_required` (half signed-in session). */
export function setMfaRequiredHandler(fn: (() => void) | null): void {
  mfaRequiredHandler = fn;
}

let usernameRequiredHandler: (() => void) | null = null;

/** Registers the callback run when the API answers 403 `username_required` (the person has no username yet). */
export function setUsernameRequiredHandler(fn: (() => void) | null): void {
  usernameRequiredHandler = fn;
}

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  const headers = new Headers(init.headers);
  // A FormData body needs the browser's own multipart Content-Type (with its boundary).
  if (init.body && !(init.body instanceof FormData)) headers.set('Content-Type', 'application/json');
  const { data } = await supabase.auth.getSession();
  const token = data.session?.access_token;
  if (token) headers.set('Authorization', `Bearer ${token}`);

  const res = await fetch(`${API_BASE_URL}${path}`, { ...init, headers });
  if (res.ok) return res;

  const problem = await res.json().catch(() => null);
  if (res.status === 401) {
    if (problem?.code === 'mfa_required') {
      // Signed in but not yet at the second factor: keep the session, let the app route to verification.
      mfaRequiredHandler?.();
    } else {
      await supabase.auth.signOut(); // expired/invalid token — routing reacts to session loss
    }
  }
  if (res.status === 403 && problem?.code === 'username_required') usernameRequiredHandler?.();
  throw new ApiError(res.status, problem?.detail ?? `Request failed (${res.status})`, problem?.errors, problem?.code, problem?.approvedTitle, problem?.conflicts);
}

/** JSON-returning call. */
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await request(path, init);
  return res.json() as Promise<T>;
}

/** 204-returning call. */
export async function apiVoid(path: string, init: RequestInit = {}): Promise<void> {
  await request(path, init);
}
