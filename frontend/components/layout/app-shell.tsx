"use client";

import * as React from "react";
import { useRouter } from "next/navigation";
import { Loader2 } from "lucide-react";
import { useAuth } from "@/lib/auth";
import { DashboardShell } from "@/components/layout/dashboard-shell";

/**
 * Client-side authentication guard and application chrome for every /app route.
 * The route layout is dynamic (never statically prerendered) because auth state is per request.
 */
export function AppShell({ children }: { children: React.ReactNode }) {
  const { me, isLoading } = useAuth();
  const router = useRouter();

  React.useEffect(() => {
    if (!isLoading && me === null) {
      const next = typeof window !== "undefined" ? window.location.pathname + window.location.search : "/app";
      router.replace(`/login?next=${encodeURIComponent(next)}`);
    }
  }, [isLoading, me, router]);

  if (isLoading || me === undefined) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-background">
        <div className="flex items-center gap-2.5 text-sm text-muted-foreground">
          <Loader2 className="h-4 w-4 animate-spin text-primary" /> Loading workspace…
        </div>
      </div>
    );
  }
  if (me === null) {
    return <div className="min-h-screen bg-background" />;
  }
  return <DashboardShell>{children}</DashboardShell>;
}
