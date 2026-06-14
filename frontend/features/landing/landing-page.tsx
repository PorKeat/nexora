"use client";

import * as React from "react";
import Link from "next/link";
import { motion } from "framer-motion";
import {
  ArrowRight,
  Check,
  Eye,
  FileKey2,
  GitCompareArrows,
  History,
  KeyRound,
  Lock,
  Moon,
  RefreshCw,
  Server,
  ShieldCheck,
  Sun,
  Terminal,
  Workflow,
} from "lucide-react";
import { BrandHeroImage, Logo } from "@/components/logo";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { useAuth } from "@/lib/auth";
import { useTheme } from "@/components/theme-provider";

const fadeUp = {
  hidden: { opacity: 0, y: 14 },
  show: { opacity: 1, y: 0 },
};

function Reveal({ children, delay = 0, className }: { children: React.ReactNode; delay?: number; className?: string }) {
  return (
    <motion.div
      variants={fadeUp}
      initial="hidden"
      whileInView="show"
      viewport={{ once: true, margin: "-80px" }}
      transition={{ duration: 0.5, delay, ease: [0.22, 1, 0.36, 1] }}
      className={className}
    >
      {children}
    </motion.div>
  );
}

const features = [
  {
    icon: Lock,
    title: "Encrypted by default",
    body: "Secret values are encrypted with AES-256-GCM before they touch PostgreSQL. Per-organization data keys are wrapped by a master key that never lives in the database.",
  },
  {
    icon: RefreshCw,
    title: "Conflict-safe sync",
    body: "Every change creates a version. The CLI checks ETags, handles unchanged pulls with 304s, uploads only changed values, and refuses to overwrite concurrent edits.",
  },
  {
    icon: Terminal,
    title: "Native .env workflow",
    body: "Developers keep using .env files. nexora pull, push, diff, and run feel instant — parsing, hashing, and atomic writes happen locally.",
  },
  {
    icon: Eye,
    title: "Reveal is a permission",
    body: "Secrets stay masked in the dashboard. Revealing one is a separate, audited action with its own policy. Admins get notified, and values never enter audit logs.",
  },
  {
    icon: Workflow,
    title: "Built for CI/CD",
    body: "Scoped, expiring API tokens bound to a project or environment. Inject secrets into builds and deployments with nexora run — nothing printed to logs.",
  },
  {
    icon: Server,
    title: "Self-hosted and focused",
    body: "One Spring Boot backend, one Next.js dashboard, one PostgreSQL database. No Redis, Vault, or Kafka required to get started.",
  },
];

const steps = [
  { n: "01", title: "Create a project", body: "Add environments for development, staging, and production. Production starts restricted with admin-only secret reveal." },
  { n: "02", title: "Add or import variables", body: "Paste your .env, import JSON or YAML, or push from the CLI. Duplicate keys and invalid values are caught before anything is stored." },
  { n: "03", title: "Sync everywhere", body: "Teammates run nexora pull. Pipelines run nexora run --env production -- your command. Every change is versioned and reversible." },
];

export function LandingPage() {
  const { me } = useAuth();
  const { theme, toggleTheme } = useTheme();
  const primaryHref = me ? "/app" : "/register";
  const primaryLabel = me ? "Open dashboard" : "Start free";

  return (
    <div className="min-h-screen overflow-x-hidden bg-background">
      <header className="sticky top-0 z-40 border-b border-border/70 bg-background/80 backdrop-blur-xl">
        <div className="mx-auto flex h-14 max-w-6xl items-center gap-6 px-5">
          <Logo />
          <nav className="ml-4 hidden items-center gap-6 text-[13px] text-muted-foreground md:flex" aria-label="Landing navigation">
            <a href="#product" className="transition-colors hover:text-foreground">Product</a>
            <a href="#workflow" className="transition-colors hover:text-foreground">Workflow</a>
            <a href="#security" className="transition-colors hover:text-foreground">Security</a>
            <a href="#stack" className="transition-colors hover:text-foreground">Architecture</a>
          </nav>
          <div className="ml-auto flex items-center gap-2">
            <Button variant="ghost" size="icon-sm" onClick={toggleTheme} aria-label="Toggle theme">
              {theme === "dark" ? <Sun /> : <Moon />}
            </Button>
            {me ? (
              <Button asChild size="sm">
                <Link href="/app">Open dashboard <ArrowRight /></Link>
              </Button>
            ) : (
              <>
                <Button asChild variant="ghost" size="sm" className="hidden sm:inline-flex">
                  <Link href="/login">Sign in</Link>
                </Button>
                <Button asChild size="sm">
                  <Link href="/register">Get started</Link>
                </Button>
              </>
            )}
          </div>
        </div>
      </header>

      {/* Hero */}
      <section className="relative">
        <div aria-hidden className="grid-bg mask-fade-b pointer-events-none absolute inset-0 opacity-40" />
        <div
          aria-hidden
          className="pointer-events-none absolute left-1/2 top-[-120px] h-[320px] w-[620px] -translate-x-1/2 rounded-full bg-primary/[0.08] blur-[130px]"
        />
        <div className="relative mx-auto max-w-6xl px-5 pb-16 pt-10 sm:pt-14">
          <motion.div initial="hidden" animate="show" transition={{ staggerChildren: 0.08 }} className="mx-auto max-w-3xl text-center">
            <motion.div variants={fadeUp} transition={{ duration: 0.55 }} className="mb-2 flex justify-center">
              <BrandHeroImage className="w-full max-w-[520px]" />
            </motion.div>
            <motion.div variants={fadeUp} transition={{ duration: 0.5 }} className="mb-6 flex justify-center">
              <span className="inline-flex items-center gap-2 rounded-full border bg-card/70 px-3 py-1 text-xs font-medium text-muted-foreground shadow-sm backdrop-blur">
                <span className="h-1.5 w-1.5 rounded-full bg-primary animate-pulse-dot" />
                Environment &amp; secrets management for engineering teams
              </span>
            </motion.div>
            <motion.h1
              variants={fadeUp}
              transition={{ duration: 0.55 }}
              className="text-balance text-[40px] font-semibold leading-[1.05] tracking-[-0.035em] sm:text-6xl"
            >
              One source of truth for
              <span className="relative mx-2 inline-block text-primary">
                every .env
                <svg aria-hidden className="absolute -bottom-1.5 left-0 h-2.5 w-full text-primary/35" viewBox="0 0 200 10" preserveAspectRatio="none">
                  <path d="M2 7 Q 50 1, 100 6 T 198 5" stroke="currentColor" strokeWidth="3" fill="none" strokeLinecap="round" />
                </svg>
              </span>
            </motion.h1>
            <motion.p variants={fadeUp} transition={{ duration: 0.55 }} className="mx-auto mt-6 max-w-2xl text-balance text-base leading-relaxed text-muted-foreground sm:text-lg">
              Nexora keeps configuration and secrets encrypted, versioned, and synchronized across developers, servers, and CI/CD pipelines.
              Create once. Manage centrally. Synchronize everywhere.
            </motion.p>
            <motion.div variants={fadeUp} transition={{ duration: 0.55 }} className="mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row">
              <Button asChild size="lg" className="w-full sm:w-auto">
                <Link href={primaryHref}>{primaryLabel} <ArrowRight /></Link>
              </Button>
              <Button asChild variant="outline" size="lg" className="w-full sm:w-auto">
                {me ? <Link href="/app/projects">Browse projects</Link> : <Link href="/login">Sign in to your workspace</Link>}
              </Button>
            </motion.div>
            <motion.div variants={fadeUp} transition={{ duration: 0.55 }} className="mt-5 flex flex-wrap items-center justify-center gap-x-5 gap-y-1.5 text-xs text-muted-foreground">
              <span className="inline-flex items-center gap-1.5"><Check className="h-3.5 w-3.5 text-primary" /> Self-hosted in minutes</span>
              <span className="inline-flex items-center gap-1.5"><Check className="h-3.5 w-3.5 text-primary" /> AES-256-GCM envelope encryption</span>
              <span className="inline-flex items-center gap-1.5"><Check className="h-3.5 w-3.5 text-primary" /> PostgreSQL is the only stateful dependency</span>
            </motion.div>
          </motion.div>

          {/* Product visual */}
          <Reveal delay={0.12} className="relative mx-auto mt-14 max-w-5xl">
            <div className="overflow-hidden rounded-xl border bg-card/80 shadow-[0_30px_90px_-40px_rgba(0,0,0,0.55)] backdrop-blur">
              <div className="flex items-center gap-2 border-b bg-muted/40 px-4 py-2.5">
                <span className="flex gap-1.5">
                  <span className="h-2.5 w-2.5 rounded-full bg-border" />
                  <span className="h-2.5 w-2.5 rounded-full bg-border" />
                  <span className="h-2.5 w-2.5 rounded-full bg-border" />
                </span>
                <span className="ml-2 font-mono text-[11px] text-muted-foreground">acme / payments-api</span>
                <Badge variant="orange" className="ml-auto hidden sm:inline-flex">Production · v42</Badge>
              </div>
              <div className="grid gap-0 md:grid-cols-[1.15fr_0.85fr]">
                <div className="border-b p-5 md:border-b-0 md:border-r">
                  <div className="mb-4 flex items-center justify-between">
                    <div>
                      <div className="text-sm font-semibold">payments-api</div>
                      <div className="mt-0.5 text-xs text-muted-foreground">Core checkout and billing service</div>
                    </div>
                    <div className="hidden gap-1.5 sm:flex">
                      <span className="rounded-md border bg-background px-2 py-1 text-[11px] font-medium">Development</span>
                      <span className="rounded-md border bg-background px-2 py-1 text-[11px] font-medium">Staging</span>
                      <span className="rounded-md border border-primary/40 bg-primary/10 px-2 py-1 text-[11px] font-medium text-primary">Production</span>
                    </div>
                  </div>
                  <div className="overflow-hidden rounded-lg border">
                    <div className="grid grid-cols-[1.2fr_0.8fr_1.3fr] gap-2 border-b bg-muted/40 px-3 py-2 text-[10px] font-semibold uppercase tracking-wider text-muted-foreground">
                      <span>Variable</span><span>Type</span><span>Value</span>
                    </div>
                    {[
                      { key: "DATABASE_HOST", type: "Config", value: "postgres.internal", secret: false },
                      { key: "DATABASE_PORT", type: "Config", value: "5432", secret: false, changed: true },
                      { key: "DATABASE_PASSWORD", type: "Secret", value: "••••••••••••••••", secret: true },
                      { key: "STRIPE_SECRET_KEY", type: "Secret", value: "••••••••••••••••", secret: true },
                      { key: "FEATURE_CHECKOUT_V2", type: "Config", value: "true", secret: false },
                    ].map((row) => (
                      <div key={row.key} className="grid grid-cols-[1.2fr_0.8fr_1.3fr] items-center gap-2 border-b px-3 py-2.5 text-xs last:border-b-0">
                        <span className="truncate font-mono text-[11.5px] font-medium">{row.key}</span>
                        <span>
                          <Badge variant={row.secret ? "warning" : "neutral"}>{row.secret ? "Secret" : "Config"}</Badge>
                        </span>
                        <span className={row.secret ? "font-mono tracking-tight text-muted-foreground" : "truncate font-mono text-[11.5px] text-muted-foreground"}>
                          {row.value}
                          {row.changed ? <span className="ml-2 inline-block h-1.5 w-1.5 rounded-full bg-primary align-middle" /> : null}
                        </span>
                      </div>
                    ))}
                  </div>
                  <div className="mt-3 flex items-center justify-between text-[11px] text-muted-foreground">
                    <span>5 variables · 2 secrets</span>
                    <span className="inline-flex items-center gap-1.5"><span className="h-1.5 w-1.5 rounded-full bg-emerald-500" /> Synced 2 minutes ago</span>
                  </div>
                </div>
                <div className="flex flex-col bg-[#0b0b0e] p-5 font-mono text-[12px] leading-relaxed text-neutral-300 dark:bg-[#08080a]">
                  <div className="mb-3 flex items-center gap-2 text-[11px] text-neutral-500">
                    <Terminal className="h-3.5 w-3.5" /> nexora CLI
                  </div>
                  <div><span className="text-primary">$</span> nexora env production</div>
                  <div className="text-neutral-500">Switched to Production. Run &apos;nexora pull&apos;.</div>
                  <div className="mt-3"><span className="text-primary">$</span> nexora pull</div>
                  <div className="flex items-center gap-1.5 text-neutral-400"><Check className="h-3.5 w-3.5 text-emerald-400" /> Pulled Production v42</div>
                  <div className="mt-3"><span className="text-primary">$</span> nexora diff</div>
                  <div className="text-neutral-500">No differences. Local matches remote.</div>
                  <div className="mt-3"><span className="text-primary">$</span> nexora run --env production -- npm run build</div>
                  <div className="text-neutral-500">› injecting 5 variables…</div>
                  <div className="text-emerald-400">✓ build completed in 14.2s</div>
                  <div className="mt-auto pt-5">
                    <div className="rounded-md border border-white/10 bg-white/[0.03] px-3 py-2 text-[11px] text-neutral-400">
                      <span className="text-neutral-200">Conflict detected?</span> Nexora stops and asks you to diff. It never overwrites silently.
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </Reveal>
        </div>
      </section>

      {/* Product / problems */}
      <section id="product" className="mx-auto max-w-6xl px-5 py-20 sm:py-24">
        <Reveal className="mx-auto max-w-2xl text-center">
          <Badge variant="outline" className="mb-4">Why teams drift</Badge>
          <h2 className="text-balance text-3xl font-semibold tracking-tight sm:text-4xl">
            Your .env files are probably out of sync right now.
          </h2>
          <p className="mt-4 text-muted-foreground">
            Configuration lives in chat messages, personal laptops, CI secrets pages, and a spreadsheet nobody trusts.
            Nexora replaces that with one versioned, permissioned source of truth.
          </p>
        </Reveal>

        <div className="mt-12 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {features.map((feature, index) => (
            <Reveal key={feature.title} delay={index * 0.04}>
              <div className="group h-full rounded-lg border bg-card p-5 shadow-soft transition-colors hover:border-primary/30">
                <div className="mb-4 flex h-9 w-9 items-center justify-center rounded-md border border-primary/20 bg-primary/10 text-primary">
                  <feature.icon className="h-4 w-4" />
                </div>
                <h3 className="text-[15px] font-semibold tracking-tight">{feature.title}</h3>
                <p className="mt-2 text-sm leading-relaxed text-muted-foreground">{feature.body}</p>
              </div>
            </Reveal>
          ))}
        </div>
      </section>

      {/* Workflow */}
      <section id="workflow" className="border-y bg-muted/30">
        <div className="mx-auto max-w-6xl px-5 py-20 sm:py-24">
          <div className="grid gap-12 lg:grid-cols-[0.9fr_1.1fr] lg:items-start">
            <Reveal>
              <Badge variant="outline" className="mb-4">Workflow</Badge>
              <h2 className="text-balance text-3xl font-semibold tracking-tight sm:text-4xl">From a local .env to every pipeline in three steps.</h2>
              <p className="mt-4 leading-relaxed text-muted-foreground">
                No new file format to learn. Nexora works with standard .env syntax, including quoted values, multiline secrets, comments, and special characters.
              </p>
              <div className="mt-8 space-y-2">
                {["Create once", "Manage centrally", "Synchronize everywhere"].map((item, i) => (
                  <div key={item} className="flex items-center gap-3 text-sm">
                    <span className="flex h-6 w-6 items-center justify-center rounded-full bg-primary/15 text-[11px] font-semibold text-primary">{i + 1}</span>
                    <span className="font-medium">{item}</span>
                  </div>
                ))}
              </div>
            </Reveal>
            <div className="space-y-4">
              {steps.map((step, index) => (
                <Reveal key={step.n} delay={index * 0.06}>
                  <div className="flex gap-4 rounded-lg border bg-card p-5 shadow-soft">
                    <span className="font-mono text-xs font-semibold text-primary">{step.n}</span>
                    <div>
                      <h3 className="text-[15px] font-semibold tracking-tight">{step.title}</h3>
                      <p className="mt-1.5 text-sm leading-relaxed text-muted-foreground">{step.body}</p>
                    </div>
                  </div>
                </Reveal>
              ))}
              <Reveal delay={0.2}>
                <div className="overflow-hidden rounded-lg border bg-[#0b0b0e] font-mono text-[12px] text-neutral-300 shadow-soft">
                  <div className="flex items-center gap-2 border-b border-white/[0.07] px-4 py-2.5 text-[11px] text-neutral-500">
                    <Terminal className="h-3.5 w-3.5" /> Quick start
                  </div>
                  <div className="space-y-1.5 p-4 leading-relaxed">
                    <div><span className="text-primary">$</span> nexora login</div>
                    <div><span className="text-primary">$</span> nexora init --project payments-api --env development</div>
                    <div className="text-neutral-500">Initialized .nexora.json · pulled Development v12</div>
                    <div><span className="text-primary">$</span> nexora push -m &quot;Add pool size&quot;</div>
                    <div className="text-emerald-400">✓ Pushed to Development v13 (+1 ~0 -0)</div>
                  </div>
                </div>
              </Reveal>
            </div>
          </div>
        </div>
      </section>

      {/* Security */}
      <section id="security" className="mx-auto max-w-6xl px-5 py-20 sm:py-24">
        <div className="noise relative overflow-hidden rounded-2xl border border-white/10 bg-[#0b0b0e] p-7 text-neutral-100 sm:p-10 lg:p-12">
          <div aria-hidden className="pointer-events-none absolute -right-24 -top-24 h-[360px] w-[360px] rounded-full bg-orange-500/20 blur-[100px]" />
          <div aria-hidden className="dot-bg pointer-events-none absolute inset-0 opacity-[0.08]" />
          <div className="relative z-10 grid gap-10 lg:grid-cols-[1.05fr_0.95fr]">
            <div>
              <div className="mb-5 inline-flex items-center gap-2 rounded-full border border-white/10 bg-white/[0.04] px-3 py-1 text-[11px] font-medium text-neutral-300">
                <ShieldCheck className="h-3.5 w-3.5 text-orange-400" /> Security architecture
              </div>
              <h2 className="text-balance text-3xl font-semibold tracking-tight sm:text-4xl">
                Encrypted before PostgreSQL ever sees it.
              </h2>
              <p className="mt-4 max-w-lg text-[15px] leading-relaxed text-neutral-400">
                Each organization has its own data encryption keys. Values are sealed with AES-256-GCM using a fresh nonce and tenant-bound authenticated data. Only the wrapped keys live in the database; the master key lives outside it.
              </p>
              <ul className="mt-7 space-y-3 text-sm text-neutral-300">
                {[
                  "Master key from environment or mounted secret file — never in the database or source control",
                  "Role-based access at organization, project, and environment level",
                  "Secret reveals are separate permissions with audit events and admin notifications",
                  "Version rollback re-encrypts historical secrets under the active key",
                  "Transactional key rotation with a documented KEK re-wrap runbook",
                ].map((item) => (
                  <li key={item} className="flex gap-2.5">
                    <Check className="mt-0.5 h-4 w-4 shrink-0 text-orange-400" />
                    <span>{item}</span>
                  </li>
                ))}
              </ul>
            </div>
            <div className="space-y-3">
              {[
                { icon: KeyRound, title: "KEK → DEK → secret", body: "Envelope encryption with versioned keys. Retired keys stay available only while ciphertext references them." },
                { icon: FileKey2, title: "Database-only compromise", body: "An attacker with a database dump gets wrapped DEKs, ciphertext, and non-secret config — not secret values." },
                { icon: History, title: "Immutable history", body: "Snapshots store ciphertext, never plaintext. Version diffs return only masked flags for secret fields." },
                { icon: GitCompareArrows, title: "Honest trust model", body: "Nexora is not zero-knowledge: the backend decrypts in memory during authorized operations. We document exactly what that means." },
              ].map((item) => (
                <div key={item.title} className="rounded-lg border border-white/10 bg-white/[0.035] p-4 backdrop-blur-sm">
                  <div className="flex items-center gap-2.5">
                    <item.icon className="h-4 w-4 text-orange-400" />
                    <h3 className="text-sm font-semibold">{item.title}</h3>
                  </div>
                  <p className="mt-1.5 text-[13px] leading-relaxed text-neutral-400">{item.body}</p>
                </div>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* Stack */}
      <section id="stack" className="mx-auto max-w-6xl px-5 pb-20 sm:pb-24">
        <Reveal className="mx-auto max-w-2xl text-center">
          <Badge variant="outline" className="mb-4">Architecture</Badge>
          <h2 className="text-balance text-3xl font-semibold tracking-tight sm:text-4xl">Boring infrastructure. Fast developer experience.</h2>
          <p className="mt-4 text-muted-foreground">
            A modular monolith and one database. Optional adapters for OIDC, external KMS, and Redis exist as seams — not prerequisites.
          </p>
        </Reveal>
        <div className="mt-10 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          {[
            { title: "Spring Boot · Java 25", body: "Auth, RBAC, encryption, versioning, audit, webhooks, and sync in one deployable service." },
            { title: "PostgreSQL 17", body: "The only required stateful dependency. Flyway migrations, indexed queries, pessimistic write locks for versions." },
            { title: "Go + Cobra CLI", body: "Single static binary for Linux, macOS, and Windows. Local parsing, diffing, atomic .env writes." },
            { title: "Next.js + TypeScript", body: "Strict-mode App Router dashboard with same-origin API proxy, accessible primitives, and dark/light themes." },
          ].map((item, i) => (
            <Reveal key={item.title} delay={i * 0.05}>
              <div className="h-full rounded-lg border bg-card p-5 shadow-soft">
                <h3 className="text-sm font-semibold tracking-tight">{item.title}</h3>
                <p className="mt-2 text-[13px] leading-relaxed text-muted-foreground">{item.body}</p>
              </div>
            </Reveal>
          ))}
        </div>

        <Reveal delay={0.1} className="mt-14">
          <div className="flex flex-col items-center justify-between gap-5 rounded-xl border bg-card px-6 py-7 shadow-soft sm:flex-row sm:px-8">
            <div>
              <h3 className="text-lg font-semibold tracking-tight">Ready to stop chasing .env files?</h3>
              <p className="mt-1 text-sm text-muted-foreground">Create an organization, add a project, and pull your first environment in minutes.</p>
            </div>
            <div className="flex shrink-0 gap-2">
              <Button asChild size="lg">
                <Link href={primaryHref}>{primaryLabel} <ArrowRight /></Link>
              </Button>
            </div>
          </div>
        </Reveal>
      </section>

      <footer className="border-t">
        <div className="mx-auto flex max-w-6xl flex-col items-center justify-between gap-4 px-5 py-8 text-xs text-muted-foreground sm:flex-row">
          <Logo />
          <p>Create once. Manage centrally. Synchronize everywhere.</p>
          <div className="flex items-center gap-4">
            <Link href="/login" className="hover:text-foreground">Sign in</Link>
            <Link href="/register" className="hover:text-foreground">Create account</Link>
          </div>
        </div>
      </footer>
    </div>
  );
}
