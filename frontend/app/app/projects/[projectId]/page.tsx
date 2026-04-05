"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { ArrowRight, ArrowUpRight, GitCompareArrows, History, KeyRound, Layers, Plus, RefreshCw, Users } from "lucide-react";
import { useProject } from "@/features/projects/project-context";
import { CreateEnvironmentDialog } from "@/features/environments/create-environment-dialog";
import { AuditItem } from "@/features/audit/audit-item";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { AccessModeBadge, EnvironmentTypeIcon, RevealPolicyBadge, StatusDot } from "@/components/domain";
import { apiFetch } from "@/lib/api";
import { cn, formatRelative, pluralize } from "@/lib/utils";
import type { AuditLog, EnvironmentSummary } from "@/types/api";

const ENV_ACCENTS: Record<EnvironmentSummary["type"], string> = {
  DEVELOPMENT: "border-emerald-500/25 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400",
  STAGING: "border-sky-500/25 bg-sky-500/10 text-sky-600 dark:text-sky-400",
  PRODUCTION: "border-primary/30 bg-primary/10 text-primary",
  TESTING: "border-violet-500/25 bg-violet-500/10 text-violet-600 dark:text-violet-400",
  CUSTOM: "border-border bg-muted text-muted-foreground",
};

function EnvironmentCard({ env }: { env: EnvironmentSummary }) {
  return (
    <Link
      href={`/app/projects/${env.projectId}/environments/${env.id}`}
      className="group rounded-lg border bg-card p-5 shadow-soft transition-all hover:-translate-y-0.5 hover:border-primary/30 hover:shadow-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
      <div className="flex items-start gap-3">
        <span className={cn("flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border", ENV_ACCENTS[env.type])}>
          <EnvironmentTypeIcon type={env.type} />
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex items-center gap-2">
            <h3 className="truncate text-[15px] font-semibold tracking-tight">{env.name}</h3>
            <ArrowUpRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground opacity-0 transition-opacity group-hover:opacity-100" />
          </div>
          <p className="truncate font-mono text-[11px] text-muted-foreground">{env.slug}</p>
        </div>
        <span className="shrink-0 rounded-md border bg-background px-2 py-1 font-mono text-[11px] font-medium text-muted-foreground">
          v{env.version}
        </span>
      </div>

      <p className="mt-3.5 line-clamp-2 min-h-[38px] text-[13px] leading-relaxed text-muted-foreground">
        {env.description || "No description provided."}
      </p>

      <div className="mt-3.5 flex flex-wrap items-center gap-1.5">
        <AccessModeBadge mode={env.accessMode} />
        <RevealPolicyBadge policy={env.revealPolicy} />
      </div>

      <div className="mt-4 flex items-center justify-between border-t pt-3.5 text-xs">
        <div className="flex items-center gap-4 text-muted-foreground">
          <span className="inline-flex items-center gap-1.5"><Layers className="h-3.5 w-3.5" />{pluralize(env.variableCount, "variable")}</span>
          <span className="inline-flex items-center gap-1.5"><KeyRound className="h-3.5 w-3.5" />{pluralize(env.secretCount, "secret")}</span>
        </div>
        <span className="flex shrink-0 items-center gap-1.5 text-muted-foreground">
          <StatusDot tone={env.lastSyncedAt ? "success" : "neutral"} />
          {env.lastSyncedAt ? `Synced ${formatRelative(env.lastSyncedAt)}` : "Not synced yet"}
        </span>
      </div>
    </Link>
  );
}

export default function ProjectOverviewPage() {
  const { project, projectId } = useProject();
  const activityQuery = useQuery<{ items: AuditLog[] }>({
    queryKey: ["project-activity", projectId, 8],
    queryFn: () => apiFetch<{ items: AuditLog[] }>(`/projects/${projectId}/activity?limit=8`),
  });
  const environmentNames = Object.fromEntries(project.environments.map((env) => [env.id, env.name]));
  const projectNames = { [project.id]: project.name };

  return (
    <div className="space-y-6">
      <div className="grid gap-3 sm:grid-cols-3">
        <div className="flex items-center gap-3 rounded-lg border bg-card px-4 py-3.5 shadow-soft">
          <span className="flex h-8 w-8 items-center justify-center rounded-md bg-primary/10 text-primary"><Layers className="h-4 w-4" /></span>
          <div>
            <div className="text-lg font-semibold leading-none tabular-nums">{project.environments.length}</div>
            <div className="mt-1 text-xs text-muted-foreground">Environments you can access</div>
          </div>
        </div>
        <div className="flex items-center gap-3 rounded-lg border bg-card px-4 py-3.5 shadow-soft">
          <span className="flex h-8 w-8 items-center justify-center rounded-md bg-sky-500/10 text-sky-600 dark:text-sky-400"><Users className="h-4 w-4" /></span>
          <div>
            <div className="text-lg font-semibold leading-none tabular-nums">{project.memberCount}</div>
            <div className="mt-1 text-xs text-muted-foreground">Project members</div>
          </div>
        </div>
        <div className="flex items-center gap-3 rounded-lg border bg-card px-4 py-3.5 shadow-soft">
          <span className="flex h-8 w-8 items-center justify-center rounded-md bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"><KeyRound className="h-4 w-4" /></span>
          <div>
            <div className="text-lg font-semibold leading-none tabular-nums">{project.environments.reduce((sum, env) => sum + env.variableCount, 0)}</div>
            <div className="mt-1 text-xs text-muted-foreground">Variables in accessible environments</div>
          </div>
        </div>
      </div>

      <div>
        <div className="mb-3 flex items-end justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold tracking-tight">Environments</h2>
            <p className="mt-0.5 text-xs text-muted-foreground">Each environment has independent variables, versions, permissions, and reveal policies.</p>
          </div>
        </div>
        {project.environments.length === 0 ? (
          <EmptyState
            icon={<Layers className="h-5 w-5" />}
            title="No environments yet"
            description={project.capabilities.canCreateEnvironment ? "Create an environment to start adding variables." : "A project admin needs to create an environment and grant you access."}
            action={project.capabilities.canCreateEnvironment ? <CreateEnvironmentDialog projectId={projectId} trigger={<Button><Plus /> New environment</Button>} /> : undefined}
          />
        ) : (
          <div className="grid gap-4 lg:grid-cols-2">
            {project.environments.map((env) => (
              <EnvironmentCard key={env.id} env={env} />
            ))}
          </div>
        )}
      </div>

      <div className="grid gap-4 lg:grid-cols-[1.35fr_0.65fr]">
        <Card>
          <CardHeader className="flex-row items-start justify-between space-y-0">
            <div>
              <CardTitle>Recent activity</CardTitle>
              <CardDescription>Latest configuration and access events in this project</CardDescription>
            </div>
            <Button asChild variant="ghost" size="sm" className="text-muted-foreground">
              <Link href={`/app/projects/${projectId}/activity`}>View all <ArrowRight /></Link>
            </Button>
          </CardHeader>
          <CardContent>
            {activityQuery.isLoading ? (
              <div className="space-y-4 py-2">
                {Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}
              </div>
            ) : activityQuery.isError ? (
              <ErrorState message="Project activity could not be loaded." onRetry={() => void activityQuery.refetch()} className="border-0 py-6" />
            ) : !activityQuery.data || activityQuery.data.items.length === 0 ? (
              <p className="py-10 text-center text-sm text-muted-foreground">No activity yet. Add a variable or push from the CLI.</p>
            ) : (
              <div className="divide-y">
                {activityQuery.data.items.map((log) => (
                  <AuditItem
                    key={log.id}
                    log={log}
                    projectNames={projectNames}
                    environmentNames={environmentNames}
                    href={log.environmentId ? `/app/projects/${projectId}/environments/${log.environmentId}` : undefined}
                  />
                ))}
              </div>
            )}
          </CardContent>
        </Card>

        <div className="space-y-4">
          <Card>
            <CardHeader>
              <CardTitle>Configuration tools</CardTitle>
              <CardDescription>Inspect drift and history across environments</CardDescription>
            </CardHeader>
            <CardContent className="space-y-2">
              <Link href={`/app/projects/${projectId}/compare`} className="group flex items-center gap-3 rounded-md border bg-background/60 px-3 py-2.5 transition-colors hover:border-primary/30 hover:bg-accent/50">
                <span className="flex h-8 w-8 items-center justify-center rounded-md bg-sky-500/10 text-sky-600 dark:text-sky-400"><GitCompareArrows className="h-4 w-4" /></span>
                <span className="min-w-0 flex-1">
                  <span className="block text-[13px] font-medium">Compare environments</span>
                  <span className="block text-[11px] text-muted-foreground">Find changed, missing, and extra variables</span>
                </span>
                <ArrowUpRight className="h-3.5 w-3.5 text-muted-foreground" />
              </Link>
              <Link href={`/app/projects/${projectId}/history`} className="group flex items-center gap-3 rounded-md border bg-background/60 px-3 py-2.5 transition-colors hover:border-primary/30 hover:bg-accent/50">
                <span className="flex h-8 w-8 items-center justify-center rounded-md bg-violet-500/10 text-violet-600 dark:text-violet-400"><History className="h-4 w-4" /></span>
                <span className="min-w-0 flex-1">
                  <span className="block text-[13px] font-medium">Version history</span>
                  <span className="block text-[11px] text-muted-foreground">Audit changes and restore previous snapshots</span>
                </span>
                <ArrowUpRight className="h-3.5 w-3.5 text-muted-foreground" />
              </Link>
            </CardContent>
          </Card>

          <Card className="bg-muted/30">
            <CardContent className="p-5">
              <div className="mb-2 flex items-center gap-2 text-[13px] font-semibold"><RefreshCw className="h-3.5 w-3.5 text-primary" /> Sync from the CLI</div>
              <p className="text-xs leading-relaxed text-muted-foreground">Initialize a working copy, then pull and push with conflict detection.</p>
              <pre className="mt-3 overflow-x-auto rounded-md border bg-[#0b0b0e] p-3 font-mono text-[11.5px] leading-relaxed text-neutral-300">
{`nexora init --project ${project.slug}
nexora pull
nexora status`}
              </pre>
            </CardContent>
          </Card>
        </div>
      </div>
    </div>
  );
}
