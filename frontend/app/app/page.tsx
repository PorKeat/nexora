"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import {
  Activity,
  ArrowRight,
  ArrowUpRight,
  BellRing,
  FolderKanban,
  KeyRound,
  Layers,
  Plus,
  RefreshCw,
  Server,
  Users,
} from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton, ErrorState, EmptyState } from "@/components/ui/feedback";
import { CreateProjectDialog } from "@/features/projects/create-project-dialog";
import { AuditItem } from "@/features/audit/audit-item";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg, useAuth } from "@/lib/auth";
import { formatRelative, pluralize } from "@/lib/utils";
import type { DashboardResponse } from "@/types/api";

function MetricCard({
  label,
  value,
  hint,
  icon: Icon,
}: {
  label: string;
  value: number | string;
  hint: string;
  icon: React.ComponentType<{ className?: string }>;
}) {
  return (
    <Card className="relative overflow-hidden">
      <CardContent className="p-5">
        <div className="flex items-center justify-between">
          <span className="text-[13px] font-medium text-muted-foreground">{label}</span>
          <span className="flex h-7 w-7 items-center justify-center rounded-md border bg-background text-muted-foreground">
            <Icon className="h-3.5 w-3.5" />
          </span>
        </div>
        <div className="mt-2.5 text-[28px] font-semibold leading-none tracking-tight tabular-nums">{value}</div>
        <div className="mt-2 text-xs text-muted-foreground">{hint}</div>
      </CardContent>
    </Card>
  );
}

function ChartTooltip({
  active,
  payload,
  label,
}: {
  active?: boolean;
  payload?: Array<{ value?: number | string; dataKey?: string; color?: string }>;
  label?: string;
}) {
  if (!active || !payload || payload.length === 0) return null;
  return (
    <div className="rounded-lg border bg-popover px-3 py-2 text-xs shadow-xl">
      <div className="mb-1 font-medium">{label}</div>
      {payload.map((entry) => (
        <div key={String(entry.dataKey)} className="flex items-center gap-2 text-muted-foreground">
          <span className="h-1.5 w-1.5 rounded-full" style={{ background: entry.color }} />
          <span>{entry.dataKey === "changes" ? "Config changes" : "Secret & sync"}</span>
          <span className="ml-auto font-medium text-foreground tabular-nums">{entry.value ?? 0}</span>
        </div>
      ))}
    </div>
  );
}

export default function DashboardOverviewPage() {
  const activeOrg = useActiveOrg();
  const { user } = useAuth();
  const dashboardQuery = useQuery<DashboardResponse>({
    queryKey: ["dashboard", activeOrg.id],
    queryFn: () => apiFetch<DashboardResponse>(`/organizations/${activeOrg.id}/dashboard`),
  });

  const data = dashboardQuery.data;

  return (
    <div>
      <PageHeader
        eyebrow={activeOrg.name}
        title={`Welcome back${user?.name ? `, ${user.name.split(" ")[0]}` : ""}`}
        description="A live view of configuration, secret access, and synchronization across your organization."
        actions={
          <>
            <Button variant="outline" size="sm" onClick={() => void dashboardQuery.refetch()} disabled={dashboardQuery.isFetching}>
              <RefreshCw className={dashboardQuery.isFetching ? "animate-spin" : ""} /> Refresh
            </Button>
            <CreateProjectDialog
              trigger={
                <Button size="sm">
                  <Plus /> New project
                </Button>
              }
            />
          </>
        }
      />

      {dashboardQuery.isLoading ? (
        <div className="space-y-5" aria-label="Loading dashboard">
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            {Array.from({ length: 4 }).map((_, i) => (
              <Skeleton key={i} className="h-[122px] rounded-lg" />
            ))}
          </div>
          <div className="grid gap-4 lg:grid-cols-[1.55fr_1fr]">
            <Skeleton className="h-[330px] rounded-lg" />
            <Skeleton className="h-[330px] rounded-lg" />
          </div>
          <div className="grid gap-4 lg:grid-cols-2">
            <Skeleton className="h-[300px] rounded-lg" />
            <Skeleton className="h-[300px] rounded-lg" />
          </div>
        </div>
      ) : dashboardQuery.isError || !data ? (
        <ErrorState title="Dashboard unavailable" message={errorMessage(dashboardQuery.error)} onRetry={() => void dashboardQuery.refetch()} />
      ) : (
        <div className="space-y-5">
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <MetricCard label="Projects" value={data.counts.projects} hint={data.counts.projects === 0 ? "Create your first project" : "Across this organization"} icon={FolderKanban} />
            <MetricCard label="Environments" value={data.counts.environments} hint="Development, staging, production & custom" icon={Layers} />
            <MetricCard label="Team members" value={data.counts.members} hint="Owners, admins, developers, viewers" icon={Users} />
            <MetricCard label="Configuration variables" value={data.counts.variables} hint={`${pluralize(data.counts.secrets, "secret")} encrypted at rest`} icon={KeyRound} />
          </div>

          {data.counts.projects === 0 ? (
            <EmptyState
              icon={<FolderKanban className="h-5 w-5" />}
              title="Create your first project"
              description="Projects group environments and variables. Start with Development, Staging, and a restricted Production environment, then invite your team."
              action={
                <>
                  <CreateProjectDialog
                    trigger={
                      <Button><Plus /> Create project</Button>
                    }
                  />
                  <Button asChild variant="outline"><Link href="/app/team">Invite team members</Link></Button>
                </>
              }
            />
          ) : (
            <>
              <div className="grid gap-4 lg:grid-cols-[1.55fr_1fr]">
                <Card>
                  <CardHeader className="flex-row items-start justify-between space-y-0">
                    <div>
                      <CardTitle>Activity</CardTitle>
                      <CardDescription>Changes and secret access over the last 14 days</CardDescription>
                    </div>
                    <div className="flex items-center gap-3 text-[11px] text-muted-foreground">
                      <span className="inline-flex items-center gap-1.5"><span className="h-2 w-2 rounded-sm bg-primary" /> Config changes</span>
                      <span className="inline-flex items-center gap-1.5"><span className="h-2 w-2 rounded-sm bg-sky-500" /> Secret &amp; sync</span>
                    </div>
                  </CardHeader>
                  <CardContent>
                    <div className="h-[230px] w-full">
                      <ResponsiveContainer width="100%" height="100%">
                        <AreaChart data={data.activitySeries} margin={{ top: 8, right: 4, left: -24, bottom: 0 }}>
                          <defs>
                            <linearGradient id="fillChanges" x1="0" y1="0" x2="0" y2="1">
                              <stop offset="5%" stopColor="hsl(var(--primary))" stopOpacity={0.28} />
                              <stop offset="95%" stopColor="hsl(var(--primary))" stopOpacity={0} />
                            </linearGradient>
                            <linearGradient id="fillSecret" x1="0" y1="0" x2="0" y2="1">
                              <stop offset="5%" stopColor="#0ea5e9" stopOpacity={0.22} />
                              <stop offset="95%" stopColor="#0ea5e9" stopOpacity={0} />
                            </linearGradient>
                          </defs>
                          <CartesianGrid strokeDasharray="3 3" stroke="hsl(var(--border))" vertical={false} />
                          <XAxis
                            dataKey="date"
                            tickLine={false}
                            axisLine={false}
                            tick={{ fill: "hsl(var(--muted-foreground))", fontSize: 11 }}
                            tickFormatter={(value: string) => value.slice(5).replace("-", "/")}
                            minTickGap={24}
                          />
                          <YAxis allowDecimals={false} tickLine={false} axisLine={false} tick={{ fill: "hsl(var(--muted-foreground))", fontSize: 11 }} width={44} />
                          <Tooltip content={<ChartTooltip />} cursor={{ stroke: "hsl(var(--border))" }} />
                          <Area type="monotone" dataKey="secretAccess" stroke="#0ea5e9" strokeWidth={1.8} fill="url(#fillSecret)" />
                          <Area type="monotone" dataKey="changes" stroke="hsl(var(--primary))" strokeWidth={2} fill="url(#fillChanges)" />
                        </AreaChart>
                      </ResponsiveContainer>
                    </div>
                  </CardContent>
                </Card>

                <Card>
                  <CardHeader className="flex-row items-start justify-between space-y-0">
                    <div>
                      <CardTitle>Synchronization status</CardTitle>
                      <CardDescription>Latest environment versions and CLI activity</CardDescription>
                    </div>
                    <Server className="h-4 w-4 text-muted-foreground" />
                  </CardHeader>
                  <CardContent className="space-y-1">
                    {data.syncStatus.length === 0 ? (
                      <p className="py-8 text-center text-sm text-muted-foreground">No environments available.</p>
                    ) : (
                      data.syncStatus.map((env) => (
                        <Link
                          key={env.environmentId}
                          href={`/app/projects/${env.projectId}/environments/${env.environmentId}`}
                          className="group flex items-center gap-3 rounded-md px-2 py-2.5 transition-colors hover:bg-accent/60"
                        >
                          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-md border bg-background text-xs font-semibold text-muted-foreground">
                            v{env.version}
                          </div>
                          <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-2">
                              <span className="truncate text-[13px] font-medium">{env.environmentName}</span>
                              <span className="truncate text-xs text-muted-foreground">· {env.projectName}</span>
                            </div>
                            <div className="mt-0.5 flex items-center gap-2 text-[11px] text-muted-foreground">
                              <span>{pluralize(env.variableCount, "var")}</span>
                              <span>·</span>
                              <span>{pluralize(env.secretCount, "secret")}</span>
                              <span>·</span>
                              <span>{env.lastSyncedAt ? `Synced ${formatRelative(env.lastSyncedAt)}` : "Not synced via API yet"}</span>
                            </div>
                          </div>
                          <ArrowUpRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground opacity-0 transition-opacity group-hover:opacity-100" />
                        </Link>
                      ))
                    )}
                    <div className="pt-2">
                      <Button asChild variant="ghost" size="sm" className="w-full justify-between text-muted-foreground">
                        <Link href="/app/projects">Browse all projects <ArrowRight className="h-3.5 w-3.5" /></Link>
                      </Button>
                    </div>
                  </CardContent>
                </Card>
              </div>

              <div className="grid gap-4 lg:grid-cols-2">
                <Card>
                  <CardHeader className="flex-row items-start justify-between space-y-0">
                    <div>
                      <CardTitle>Recent activity</CardTitle>
                      <CardDescription>Changes across projects you can access</CardDescription>
                    </div>
                    <Activity className="h-4 w-4 text-muted-foreground" />
                  </CardHeader>
                  <CardContent>
                    {data.recentActivity.length === 0 ? (
                      <p className="py-8 text-center text-sm text-muted-foreground">No activity yet. Add a variable or push from the CLI to see changes here.</p>
                    ) : (
                      <div className="divide-y">
                        {data.recentActivity.slice(0, 7).map((log) => (
                          <AuditItem
                            key={log.id}
                            log={log}
                            projectNames={data.projectNames}
                            environmentNames={data.environmentNames}
                            href={log.projectId && log.environmentId ? `/app/projects/${log.projectId}/environments/${log.environmentId}` : undefined}
                          />
                        ))}
                      </div>
                    )}
                  </CardContent>
                </Card>

                <Card>
                  <CardHeader className="flex-row items-start justify-between space-y-0">
                    <div>
                      <CardTitle>Secret access activity</CardTitle>
                      <CardDescription>Reveals, exports, sync pulls, and rotations</CardDescription>
                    </div>
                    <BellRing className="h-4 w-4 text-muted-foreground" />
                  </CardHeader>
                  <CardContent>
                    {data.secretActivity.length === 0 ? (
                      <div className="flex flex-col items-center py-8 text-center">
                        <p className="text-sm text-muted-foreground">No secret access recorded yet.</p>
                        <p className="mt-1 text-xs text-muted-foreground/80">Reveals and CLI pulls appear here with the actor and time.</p>
                      </div>
                    ) : (
                      <div className="divide-y">
                        {data.secretActivity.map((log) => (
                          <AuditItem key={log.id} log={log} projectNames={data.projectNames} environmentNames={data.environmentNames} />
                        ))}
                      </div>
                    )}
                  </CardContent>
                </Card>
              </div>
            </>
          )}
        </div>
      )}
    </div>
  );
}
