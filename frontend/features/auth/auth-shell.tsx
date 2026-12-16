"use client";

import * as React from "react";
import { Moon, Sun } from "lucide-react";
import { Logo } from "@/components/logo";
import { Button } from "@/components/ui/button";
import { useTheme } from "@/components/theme-provider";

export function AuthShell({ children }: { children: React.ReactNode }) {
  const { theme, toggleTheme } = useTheme();

  return (
    <div className="flex min-h-screen flex-col bg-background">
      <header className="flex h-14 shrink-0 items-center justify-between border-b border-border px-5 sm:px-8">
        <Logo href="/login" />
        <Button
          variant="ghost"
          size="icon-sm"
          onClick={toggleTheme}
          aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
        >
          {theme === "dark" ? <Sun /> : <Moon />}
        </Button>
      </header>

      <main className="flex flex-1 items-center justify-center px-5 py-10 sm:px-8">
        <div className="w-full max-w-[400px]">
          <div className="rounded-lg border border-border bg-card p-6 sm:p-7">{children}</div>
        </div>
      </main>

      <footer className="flex h-12 shrink-0 items-center justify-between border-t border-border px-5 text-[11px] text-muted-foreground sm:px-8">
        <span>© {new Date().getFullYear()} Nexora</span>
        <span className="hidden sm:inline">Self-hosted environment and secrets management</span>
      </footer>
    </div>
  );
}

export function AuthError({ message }: { message: string }) {
  return (
    <div
      role="alert"
      className="rounded-md border border-destructive/30 bg-destructive/10 px-3 py-2.5 text-[13px] text-destructive"
    >
      {message}
    </div>
  );
}

export function AuthNotice({ children }: { children: React.ReactNode }) {
  return (
    <div className="rounded-md border border-border bg-muted/50 px-3 py-2.5 text-[13px] text-muted-foreground">
      {children}
    </div>
  );
}
