"use client";

import { useQuery } from "@tanstack/react-query";

export interface AuthProviders {
  localEnabled: boolean;
  google: boolean;
  github: boolean;
}

export type OAuthProviderId = "google" | "github";

async function fetchAuthProviders(): Promise<AuthProviders> {
  try {
    const response = await fetch("/api/v1/auth/oauth2/providers", {
      cache: "no-store",
      credentials: "include",
    });
    if (!response.ok) {
      return { localEnabled: true, google: false, github: false };
    }
    const data = (await response.json()) as Partial<AuthProviders>;
    return {
      localEnabled: data.localEnabled !== false,
      google: data.google === true,
      github: data.github === true,
    };
  } catch {
    return { localEnabled: true, google: false, github: false };
  }
}

export function useAuthProviders() {
  return useQuery<AuthProviders>({
    queryKey: ["auth-providers"],
    queryFn: fetchAuthProviders,
    staleTime: 60_000,
    retry: false,
  });
}

export function hasOAuthProvider(providers?: AuthProviders | null): boolean {
  return Boolean(providers && (providers.google || providers.github));
}

export function safeNextPath(nextPath?: string | null): string {
  if (!nextPath) return "/app";
  return nextPath.startsWith("/app") || nextPath.startsWith("/invite/") ? nextPath : "/app";
}

export function oauthStartUrl(provider: OAuthProviderId, nextPath?: string): string {
  const next = safeNextPath(nextPath);
  const params = new URLSearchParams();
  if (next !== "/app") params.set("next", next);
  const query = params.toString();
  return `/api/v1/auth/oauth2/${provider}${query ? `?${query}` : ""}`;
}

export function oauthErrorMessage(code: string | null): string | null {
  if (!code) return null;
  switch (code) {
    case "access_denied":
      return "Sign-in was cancelled.";
    case "invalid_state":
      return "Your sign-in session expired or is invalid. Please try again.";
    case "provider_unavailable":
      return "That sign-in provider is not available right now. Please try another option.";
    case "email_unavailable":
    case "email_not_verified":
      return "We couldn't read a verified email address from that account. Verify your email with the provider and try again.";
    case "mfa_required":
      return "Multi-factor authentication is required for this account. Sign in with your email, password, and authenticator code.";
    case "oauth_exchange_failed":
    case "profile_unavailable":
    case "oauth_failed":
    case "oauth_account_error":
      return "We couldn't complete sign-in with that provider. Please try again.";
    default:
      return "Sign-in with that provider failed. Please try again.";
  }
}
