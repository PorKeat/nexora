"use client";

import * as React from "react";
import { Check, Lock, Moon, RefreshCw, ShieldCheck, Sun, Terminal } from "lucide-react";
import { BrandHeroImage, Logo } from "@/components/logo";
import { Button } from "@/components/ui/button";
import { useTheme } from "@/components/theme-provider";

function BrandPanel() {
  return (
    <aside className="noise relative hidden overflow-hidden bg-[#0a0a0c] text-neutral-100 lg:flex lg:flex-col lg:justify-between lg:p-10 xl:p-14">
      <div
        aria-hidden
        className="pointer-events-none absolute -right-32 -top-32 h-[420px] w-[420px] rounded-full bg-orange-500/20 blur-[110px]"
      />
      <div
        aria-hidden
        className="pointer-events-none absolute -bottom-40 -left-24 h-[380px] w-[380px] rounded-full bg-orange-600/10 blur-[100px]"
      />
      <div aria-hidden className="grid-bg pointer-events-none absolute inset-0 opacity-[0.13]" />

      <div className="relative z-10 flex items-center gap-2 text-[13px] font-medium text-neutral-400">
        <span className="inline-flex h-5 w-5 items-center justify-center rounded bg-white/10">
          <Lock className="h-3 w-3" />
        </span>
        Encrypted in transit and at rest
      </div>

      <div className="relative z-10 max-w-lg">
        <BrandHeroImage className="mb-1 ml-[-14px] w-[260px] mix-blend-screen [mask-image:radial-gradient(ellipse_70%_66%_at_50%_50%,black_58%,transparent_100%)]" />
        <div className="mb-4 inline-flex items-center gap-2 rounded-full border border-white/10 bg-white/[0.04] px-3 py-1 text-[11px] font-medium text-neutral-300">
          <span className="h-1.5 w-1.5 rounded-full bg-orange-400 animate-pulse-dot" />
          One source of truth for every environment
        </div>
        <h2 className="text-balance text-[31px] font-semibold leading-[1.12] tracking-tight xl:text-[36px]">
          Stop pasting secrets in chat.
          <span className="block text-neutral-400">Sync environments in one command.</span>
        </h2>
        <p className="mt-4 max-w-md text-[14.5px] leading-relaxed text-neutral-400">
          Nexora keeps development, staging, and production configuration versioned, encrypted, and audited — while developers keep their local <code className="rounded bg-white/[0.06] px-1.5 py-0.5 font-mono text-[13px] text-neutral-200">.env</code> workflow.
        </p>

        <div className="mt-6 overflow-hidden rounded-xl border border-white/10 bg-[#101013]/90 shadow-2xl backdrop-blur">
          <div className="flex items-center gap-2 border-b border-white/[0.07] px-4 py-2.5">
            <span className="flex gap-1.5">
              <span className="h-2.5 w-2.5 rounded-full bg-white/15" />
              <span className="h-2.5 w-2.5 rounded-full bg-white/15" />
              <span className="h-2.5 w-2.5 rounded-full bg-orange-500/80" />
            </span>
            <span className="ml-2 flex items-center gap-1.5 font-mono text-[11px] text-neutral-500">
              <Terminal className="h-3 w-3" /> payments-api — zsh
            </span>
          </div>
          <div className="space-y-2 p-4 font-mono text-[12.5px] leading-relaxed">
            <div className="text-neutral-300">
              <span className="text-orange-400">$</span> nexora pull
            </div>
            <div className="flex items-center gap-2 text-neutral-400">
              <Check className="h-3.5 w-3.5 text-emerald-400" />
              Pulled <span className="text-neutral-200">staging</span> <span className="text-neutral-500">v18</span> · 24 variables · 6 secrets
            </div>
            <div className="text-neutral-300">
              <span className="text-orange-400">$</span> nexora diff
            </div>
            <div className="text-neutral-400">
              <span className="text-emerald-400">+</span> DATABASE_POOL_SIZE=12
            </div>
            <div className="text-neutral-400">
              <span className="text-amber-400">~</span> REDIS_URL=<span className="rounded bg-white/[0.06] px-1 text-neutral-200">••••••••••••</span>
            </div>
            <div className="text-neutral-300">
              <span className="text-orange-400">$</span> nexora push -m &quot;Tune pool size&quot;
            </div>
            <div className="flex items-center gap-2 text-neutral-400">
              <Check className="h-3.5 w-3.5 text-emerald-400" />
              Pushed to <span className="text-neutral-200">staging</span> <span className="text-neutral-500">v19</span> · +1 ~1 -0
            </div>
          </div>
        </div>
      </div>

      <div className="relative z-10 grid grid-cols-3 gap-4 border-t border-white/[0.08] pt-6 text-[12px] text-neutral-400">
        <div className="flex items-start gap-2">
          <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-orange-400" />
          <span>AES-256-GCM envelope encryption</span>
        </div>
        <div className="flex items-start gap-2">
          <RefreshCw className="mt-0.5 h-4 w-4 shrink-0 text-orange-400" />
          <span>Versioned, conflict-safe sync</span>
        </div>
        <div className="flex items-start gap-2">
          <Lock className="mt-0.5 h-4 w-4 shrink-0 text-orange-400" />
          <span>Every reveal is audited</span>
        </div>
      </div>
    </aside>
  );
}

export function AuthShell({ children }: { children: React.ReactNode }) {
  const { theme, toggleTheme } = useTheme();
  return (
    <div className="grid min-h-screen bg-background lg:grid-cols-[minmax(0,1fr)_minmax(44%,540px)]">
      <div className="flex min-h-screen flex-col px-5 py-6 sm:px-8 lg:px-12">
        <div className="flex items-center justify-between">
          <Logo href="/" />
          <Button variant="ghost" size="icon-sm" onClick={toggleTheme} aria-label="Toggle theme">
            {theme === "dark" ? <Sun /> : <Moon />}
          </Button>
        </div>
        <div className="flex flex-1 items-center justify-center py-10">
          <div className="w-full max-w-[400px]">{children}</div>
        </div>
        <div className="flex items-center justify-between text-[11px] text-muted-foreground">
          <span>© {new Date().getFullYear()} Nexora</span>
          <span className="hidden sm:inline">Create once. Manage centrally. Synchronize everywhere.</span>
        </div>
      </div>
      <BrandPanel />
    </div>
  );
}

export function AuthError({ message }: { message: string }) {
  return (
    <div role="alert" className="rounded-md border border-destructive/30 bg-destructive/10 px-3 py-2.5 text-sm text-destructive">
      {message}
    </div>
  );
}

export function AuthNotice({ children }: { children: React.ReactNode }) {
  return (
    <div className="rounded-md border border-primary/25 bg-primary/[0.07] px-3 py-2.5 text-sm text-foreground/90">
      {children}
    </div>
  );
}

export function PasswordInput({
  id,
  autoComplete,
  placeholder,
  ...props
}: React.InputHTMLAttributes<HTMLInputElement>) {
  return (
    <div className="relative">
      <input
        id={id}
        type="password"
        autoComplete={autoComplete}
        placeholder={placeholder}
        className="flex h-9 w-full rounded-md border border-input bg-background px-3 py-1 text-sm shadow-sm transition-colors placeholder:text-muted-foreground/70 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/60 focus-visible:border-ring"
        {...props}
      />
    </div>
  );
}
