import * as React from "react";
import Link from "next/link";
import { ArrowUpRight, Building2, ShieldCheck, UserRound } from "lucide-react";
import { cn } from "@/lib/utils";

export type SettingsSectionId = "organization" | "security" | "personal";

const SETTINGS_TABS: Array<{
  id: SettingsSectionId;
  href: string;
  label: string;
  hint: string;
  icon: React.ComponentType<{ className?: string }>;
}> = [
  { id: "organization", href: "/app/organization", label: "Organization", hint: "General & session policy", icon: Building2 },
  { id: "security", href: "/app/security", label: "Security", hint: "Keys, encryption & access", icon: ShieldCheck },
  { id: "personal", href: "/app/settings", label: "Personal", hint: "Profile & sign-in", icon: UserRound },
];

export function SettingsHero({
  active,
  icon: Icon,
  title,
  description,
  actions,
  meta,
}: {
  active: SettingsSectionId;
  icon: React.ComponentType<{ className?: string }>;
  title: React.ReactNode;
  description?: React.ReactNode;
  actions?: React.ReactNode;
  meta?: React.ReactNode;
}) {
  return (
    <header className="relative mb-5 overflow-hidden rounded-2xl border border-border/80 bg-card/80 shadow-[0_1px_0_0_hsl(var(--foreground)/0.04)_inset,0_28px_70px_-52px_rgb(0_0_0/0.9)] backdrop-blur">
      <div aria-hidden className="pointer-events-none absolute inset-0">
        <div className="absolute -right-16 -top-28 h-72 w-72 rounded-full bg-primary/[0.16] blur-3xl" />
        <div className="absolute -bottom-28 left-1/4 h-56 w-56 rounded-full bg-primary/[0.07] blur-3xl" />
        <div className="absolute inset-0 opacity-40 [background-image:linear-gradient(to_right,hsl(var(--border)/0.45)_1px,transparent_1px),linear-gradient(to_bottom,hsl(var(--border)/0.45)_1px,transparent_1px)] [background-size:34px_34px] [mask-image:radial-gradient(ellipse_65%_90%_at_82%_0%,black,transparent_76%)]" />
        <div className="absolute inset-x-0 top-0 h-px bg-gradient-to-r from-transparent via-primary/55 to-transparent" />
      </div>

      <div className="relative px-4 pb-4 pt-5 sm:px-6 sm:pb-5 sm:pt-6">
        <div className="flex flex-col gap-4 md:flex-row md:items-start md:justify-between">
          <div className="flex min-w-0 items-start gap-3.5">
            <span className="relative flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-primary/30 bg-gradient-to-br from-primary/25 via-primary/10 to-transparent text-primary shadow-[inset_0_1px_0_0_hsl(var(--foreground)/0.1),0_12px_28px_-16px_hsl(var(--primary)/0.75)]">
              <Icon className="h-[21px] w-[21px]" />
            </span>
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2.5">
                <h1 className="text-balance text-[24px] font-semibold leading-tight tracking-[-0.035em] sm:text-[28px]">{title}</h1>
                {meta}
              </div>
              {description ? <p className="mt-1.5 max-w-2xl text-[13px] leading-relaxed text-muted-foreground">{description}</p> : null}
            </div>
          </div>
          {actions ? <div className="flex shrink-0 flex-wrap items-center gap-2 md:pt-1">{actions}</div> : null}
        </div>
      </div>

      <nav aria-label="Settings sections" className="relative grid grid-cols-3 gap-1 border-t border-border/70 bg-muted/20 px-2 py-2 sm:flex sm:gap-1 sm:px-3">
        {SETTINGS_TABS.map((tab) => {
          const selected = tab.id === active;
          return (
            <Link
              key={tab.id}
              href={tab.href}
              aria-current={selected ? "page" : undefined}
              className={cn(
                "group relative flex min-w-0 flex-col items-center justify-center gap-1 rounded-lg px-2 py-2 text-center text-[11.5px] font-medium transition-all duration-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring sm:flex-1 sm:flex-row sm:justify-start sm:gap-2.5 sm:px-3 sm:text-left sm:text-[12.5px]",
                selected
                  ? "bg-card text-foreground shadow-[0_1px_0_0_hsl(var(--foreground)/0.05)_inset,0_10px_24px_-16px_rgb(0_0_0/0.55)] ring-1 ring-border/90"
                  : "text-muted-foreground hover:bg-accent/50 hover:text-foreground",
              )}
            >
              <span
                className={cn(
                  "flex h-6 w-6 shrink-0 items-center justify-center rounded-md border transition-colors",
                  selected
                    ? "border-primary/30 bg-primary/10 text-primary"
                    : "border-border/70 bg-background/40 text-muted-foreground group-hover:text-foreground",
                )}
              >
                <tab.icon className="h-3.5 w-3.5" />
              </span>
              <span className="min-w-0">
                <span className="block truncate leading-tight">{tab.label}</span>
                <span className="hidden truncate text-[10.5px] font-normal text-muted-foreground sm:block">{tab.hint}</span>
              </span>
              {selected ? (
                <span className="ml-auto hidden h-1.5 w-1.5 shrink-0 rounded-full bg-primary shadow-[0_0_10px_hsl(var(--primary)/0.85)] sm:block" />
              ) : null}
            </Link>
          );
        })}
      </nav>
    </header>
  );
}

export function SettingsCard({
  className,
  children,
  ...props
}: React.HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cn(
        "relative overflow-hidden rounded-2xl border border-border/80 bg-card shadow-[0_1px_0_0_hsl(var(--foreground)/0.035)_inset,0_22px_54px_-46px_rgb(0_0_0/0.8)]",
        className,
      )}
      {...props}
    >
      {children}
    </div>
  );
}

const TILE_TONES = {
  primary: "border-primary/25 bg-primary/10 text-primary",
  sky: "border-sky-500/25 bg-sky-500/10 text-sky-600 dark:text-sky-400",
  violet: "border-violet-500/25 bg-violet-500/10 text-violet-600 dark:text-violet-400",
  emerald: "border-emerald-500/25 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400",
  amber: "border-amber-500/25 bg-amber-500/10 text-amber-600 dark:text-amber-400",
} as const;

export type SettingsTone = keyof typeof TILE_TONES;

export function SettingsIconTile({
  icon: Icon,
  tone = "primary",
  className,
}: {
  icon: React.ComponentType<{ className?: string }>;
  tone?: SettingsTone;
  className?: string;
}) {
  return (
    <span
      className={cn(
        "flex h-9 w-9 shrink-0 items-center justify-center rounded-xl border bg-gradient-to-br from-background/20 to-transparent",
        TILE_TONES[tone],
        className,
      )}
    >
      <Icon className="h-4 w-4" />
    </span>
  );
}

export function SettingsCardHeader({
  icon,
  tone = "primary",
  title,
  description,
  action,
  className,
}: {
  icon?: React.ComponentType<{ className?: string }>;
  tone?: SettingsTone;
  title: React.ReactNode;
  description?: React.ReactNode;
  action?: React.ReactNode;
  className?: string;
}) {
  return (
    <div className={cn("flex flex-col gap-3 border-b border-border/60 bg-muted/[0.16] px-5 py-4 sm:flex-row sm:items-start sm:justify-between", className)}>
      <div className="flex min-w-0 flex-1 items-start gap-3">
        {icon ? <SettingsIconTile icon={icon} tone={tone} /> : null}
        <div className="min-w-0">
          <h2 className="text-[15px] font-semibold leading-tight tracking-[-0.015em]">{title}</h2>
          {description ? <p className="mt-1 max-w-2xl text-xs leading-relaxed text-muted-foreground">{description}</p> : null}
        </div>
      </div>
      {action ? <div className="flex shrink-0 flex-wrap items-center gap-2">{action}</div> : null}
    </div>
  );
}

export function SettingsStat({
  label,
  value,
  hint,
  icon: Icon,
  tone = "primary",
  href,
  actionLabel,
  className,
}: {
  label: string;
  value: React.ReactNode;
  hint?: React.ReactNode;
  icon: React.ComponentType<{ className?: string }>;
  tone?: SettingsTone;
  href?: string;
  actionLabel?: string;
  className?: string;
}) {
  const body = (
    <>
      <div className="flex items-start justify-between gap-3">
        <span className="text-[11px] font-medium tracking-[0.01em] text-muted-foreground">{label}</span>
        <span className={cn("flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border bg-gradient-to-br from-background/30 to-transparent", TILE_TONES[tone])}>
          <Icon className="h-3.5 w-3.5" />
        </span>
      </div>
      <div className="mt-2 text-[22px] font-semibold leading-none tracking-[-0.03em] tabular-nums">{value}</div>
      {hint ? <div className="mt-2 text-[11px] leading-relaxed text-muted-foreground">{hint}</div> : null}
      {href && actionLabel ? (
        <span className="mt-3 inline-flex items-center gap-1 text-[11px] font-medium text-muted-foreground transition-colors group-hover:text-primary">
          {actionLabel} <ArrowUpRight className="h-3 w-3" />
        </span>
      ) : null}
    </>
  );

  if (href) {
    return (
      <Link
        href={href}
        className={cn(
          "group relative block overflow-hidden rounded-xl border border-border/80 bg-card p-4 transition-all duration-200 hover:-translate-y-0.5 hover:border-primary/30 hover:bg-accent/20 hover:shadow-[0_18px_38px_-30px_hsl(var(--primary)/0.65)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
          className,
        )}
      >
        <div aria-hidden className="pointer-events-none absolute -right-8 -top-10 h-24 w-24 rounded-full bg-primary/[0.08] opacity-0 blur-2xl transition-opacity duration-200 group-hover:opacity-100" />
        <div className="relative">{body}</div>
      </Link>
    );
  }

  return (
    <div className={cn("relative overflow-hidden rounded-xl border border-border/80 bg-card p-4", className)}>
      <div aria-hidden className="pointer-events-none absolute -right-8 -top-10 h-24 w-24 rounded-full bg-primary/[0.05] blur-2xl" />
      <div className="relative">{body}</div>
    </div>
  );
}
