"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { apiFetch, ApiError } from "@/lib/api";
import type { Me, OrgMembership, User } from "@/types/api";

interface AuthContextValue {
  me: Me | null | undefined;
  isLoading: boolean;
  user: User | null;
  organizations: OrgMembership[];
  activeOrgId: string | null;
  activeOrg: OrgMembership | null;
  setActiveOrgId: (orgId: string) => void;
  refresh: () => Promise<unknown>;
  logout: () => Promise<void>;
}

const AuthContext = React.createContext<AuthContextValue | null>(null);
const ACTIVE_ORG_KEY = "nexora.activeOrgId";

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
  const [activeOrgId, setActiveOrgIdState] = React.useState<string | null>(null);

  const query = useQuery<Me | null>({
    queryKey: ["me"],
    queryFn: async () => {
      try {
        return await apiFetch<Me>("/auth/me", { suppressUnauthorizedEvent: true });
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) return null;
        throw error;
      }
    },
    retry: false,
    staleTime: 20_000,
  });

  const me = query.data;

  React.useEffect(() => {
    const onUnauthorized = () => {
      queryClient.setQueryData(["me"], null);
    };
    window.addEventListener("nexora:unauthorized", onUnauthorized);
    return () => window.removeEventListener("nexora:unauthorized", onUnauthorized);
  }, [queryClient]);

  React.useEffect(() => {
    const organizations = me?.organizations ?? [];
    if (organizations.length === 0) {
      if (activeOrgId !== null) setActiveOrgIdState(null);
      return;
    }
    const stored = activeOrgId ?? (typeof window !== "undefined" ? window.localStorage.getItem(ACTIVE_ORG_KEY) : null);
    if (!stored || !organizations.some((org) => org.id === stored)) {
      setActiveOrgIdState(organizations[0]!.id);
      window.localStorage.setItem(ACTIVE_ORG_KEY, organizations[0]!.id);
    } else if (stored !== activeOrgId) {
      setActiveOrgIdState(stored);
    }
  }, [me, activeOrgId]);

  const setActiveOrgId = React.useCallback((orgId: string) => {
    setActiveOrgIdState(orgId);
    if (typeof window !== "undefined") window.localStorage.setItem(ACTIVE_ORG_KEY, orgId);
  }, []);

  const refresh = React.useCallback(async () => {
    await queryClient.invalidateQueries({ queryKey: ["me"] });
  }, [queryClient]);

  const logout = React.useCallback(async () => {
    try {
      await apiFetch<void>("/auth/logout", { method: "POST" });
    } catch {
      // Session may already be gone; still clear the local application state.
    }
    queryClient.clear();
    queryClient.setQueryData(["me"], null);
    window.location.assign("/login");
  }, [queryClient]);

  const organizations = React.useMemo(() => me?.organizations ?? [], [me]);
  const activeOrg = React.useMemo(
    () => organizations.find((org) => org.id === activeOrgId) ?? organizations[0] ?? null,
    [organizations, activeOrgId],
  );

  const value = React.useMemo<AuthContextValue>(
    () => ({
      me,
      isLoading: query.isLoading,
      user: me?.user ?? null,
      organizations,
      activeOrgId: activeOrg?.id ?? null,
      activeOrg,
      setActiveOrgId,
      refresh,
      logout,
    }),
    [me, query.isLoading, organizations, activeOrg, setActiveOrgId, refresh, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

// Safe during production SSR when client-module context is not available (for example, route prerendering).
// On the server the app renders its loading/unauthenticated shell, then hydrates with the real provider state.
const FALLBACK_AUTH: AuthContextValue = {
  me: undefined,
  isLoading: true,
  user: null,
  organizations: [],
  activeOrgId: null,
  activeOrg: null,
  setActiveOrgId: () => undefined,
  refresh: async () => undefined,
  logout: async () => undefined,
};

export function useAuth(): AuthContextValue {
  return React.useContext(AuthContext) ?? FALLBACK_AUTH;
}

/** Safe inside the authenticated shell, which guarantees an active organization before rendering pages. */
export function useActiveOrg(): OrgMembership {
  const { activeOrg } = useAuth();
  if (!activeOrg) throw new Error("No active organization");
  return activeOrg;
}

export function canManageOrg(role: OrgMembership["role"] | undefined): boolean {
  return role === "OWNER" || role === "ADMIN";
}
