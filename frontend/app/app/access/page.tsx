"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { ArrowUpRight, Eye, FolderKanban, Layers, Lock, ShieldCheck, Unlock, Users } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { AccessModeBadge, RevealPolicyBadge } from "@/components/domain";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { pluralize, titleCase } from "@/lib/utils";
import type { AccessOverview } from "@/types/api";

export default function AccessControlPage() {
  const activeOrg = useActiveOrg();
  const query = useQuery<AccessOverview>({
    queryKey: ["access-overview", activeOrg.id],
    queryFn: () => apiFetch<AccessOverview>(`/organizations/${activeOrg.id}/access`),
  });

  return (
    <div className="mx-auto max-w-5xl">
      <PageHeader title="Access Control" description="Manage project access and environment policies." />

      <div className="mb-4 flex flex-wrap items-center gap-x-6 gap-y-2 rounded-lg border bg-card px-4 py-3 text-xs text-muted-foreground">
        <span className="inline-flex items-center gap-1.5">
          <Unlock className="h-3.5 w-3.5 text-emerald-500" />
          <span><span className="font-medium text-foreground">Open</span> — all project members can read</span>
        </span>
        <span className="inline-flex items-center gap-1.5">
          <Lock className="h-3.5 w-3.5 text-warning" />
          <span><span className="font-medium text-foreground">Restricted</span> — explicit access only</span>
        </span>
        <span className="inline-flex items-center gap-1.5">
          <Eye className="h-3.5 w-3.5 text-primary" />
          <span><span className="font-medium text-foreground">Reveal</span> — controlled per policy</span>
        </span>
      </div>

      {query.isLoading ? (
        <div className="space-y-4">
          {Array.from({ length: 2 }).map((_, i) => <Skeleton key={i} className="h-44 rounded-lg" />)}
        </div>
      ) : query.isError ? (
        <ErrorState title="Could not load access overview" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : !query.data || query.data.projects.length === 0 ? (
        <EmptyState
          icon={<ShieldCheck className="h-5 w-5" />}
          title="No projects to manage"
          description="You need project admin access to manage environment policies."
          action={<Button asChild variant="outline" size="sm"><Link href="/app/projects">Browse projects</Link></Button>}
        />
      ) : (
        <div className="space-y-4">
          {query.data.projects.map((project) => {
            const openCount = project.environments.filter((env) => env.accessMode === "OPEN").length;
            const restrictedCount = project.environments.length - openCount;
            const grantCount = project.environments.reduce((sum, env) => sum + env.grants.length, 0);
            return (
              <Card key={project.projectId} className="overflow-hidden">
                <CardContent className="p-0">
                  <div className="flex flex-wrap items-center gap-3 border-b bg-muted/20 px-4 py-3.5 sm:px-5">
                    <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-primary/25 bg-primary/10 text-primary">
                      <FolderKanban className="h-4 w-4" />
                    </span>
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <h3 className="truncate text-sm font-semibold tracking-tight">{project.projectName}</h3>
                        {project.projectStatus === "ARCHIVED" ? <Badge variant="warning">Archived</Badge> : null}
                      </div>
                      <p className="mt-0.5 text-[11px] text-muted-foreground">
                        {pluralize(project.environments.length, "environment")}
                        {project.environments.length > 0 ? ` · ${openCount} open · ${restrictedCount} restricted` : ""}
                        {grantCount > 0 ? ` · ${pluralize(grantCount, "explicit grant")}` : ""}
                      </p>
                    </div>
                    <Button asChild variant="outline" size="sm" className="shrink-0">
                      <Link href={`/app/projects/${project.projectId}/access`}>Manage access <ArrowUpRight /></Link>
                    </Button>
                  </div>

                  {project.environments.length === 0 ? (
                    <p className="px-5 py-6 text-center text-sm text-muted-foreground">No environments yet.</p>
                  ) : (
                    <div className="divide-y">
                      {project.environments.map((env) => (
                        <div key={env.id} className="flex flex-col gap-2.5 px-4 py-3.5 sm:flex-row sm:items-center sm:justify-between sm:px-5">
                          <div className="flex min-w-0 flex-wrap items-center gap-2.5">
                            <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-md border bg-muted/30 text-muted-foreground">
                              <Layers className="h-3.5 w-3.5" />
                            </span>
                            <span className="text-[13px] font-medium">{env.name}</span>
                            <span className="font-mono text-[11px] text-muted-foreground">v{env.version}</span>
                            <AccessModeBadge mode={env.accessMode} />
                            <RevealPolicyBadge policy={env.revealPolicy} />
                          </div>
                          <div className="flex flex-wrap items-center gap-1.5 sm:max-w-[55%] sm:justify-end">
                            {env.grants.length === 0 ? (
                              <span className="inline-flex items-center gap-1.5 text-[11px] text-muted-foreground">
                                {env.accessMode === "RESTRICTED" ? (
                                  <><Lock className="h-3 w-3" /> Project admins only</>
                                ) : (
                                  <><Users className="h-3 w-3" /> Open to project members</>
                                )}
                              </span>
                            ) : (
                              <>
                                {env.grants.slice(0, 3).map((grant) => (
                                  <span key={grant.userId} className="inline-flex items-center gap-1.5 rounded-md border bg-background px-2 py-1 text-[11px]">
                                    <span className="font-medium">{grant.name}</span>
                                    <span className="text-muted-foreground">{titleCase(grant.accessLevel)}{grant.canRevealSecrets ? " · reveal" : ""}</span>
                                  </span>
                                ))}
                                {env.grants.length > 3 ? (
                                  <Badge variant="neutral" title={env.grants.slice(3).map((grant) => grant.name).join(", ")}>+{env.grants.length - 3} more</Badge>
                                ) : null}
                              </>
                            )}
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}
    </div>
  );
}
