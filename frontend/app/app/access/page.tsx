"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { ArrowUpRight, Eye, Lock, ShieldCheck, Unlock, Users } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { AccessModeBadge, RevealPolicyBadge } from "@/components/domain";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { titleCase } from "@/lib/utils";
import type { AccessOverview } from "@/types/api";

export default function AccessControlPage() {
  const activeOrg = useActiveOrg();
  const query = useQuery<AccessOverview>({
    queryKey: ["access-overview", activeOrg.id],
    queryFn: () => apiFetch<AccessOverview>(`/organizations/${activeOrg.id}/access`),
  });

  return (
    <div>
      <PageHeader
        title="Access Control"
        description="Organization roles, project membership, and per-environment policies combine to decide who can read, write, or reveal secrets."
      />

      <div className="mb-5 grid gap-3 md:grid-cols-3">
        <div className="rounded-lg border bg-card p-4 shadow-soft">
          <div className="flex items-center gap-2 text-[13px] font-semibold"><Unlock className="h-3.5 w-3.5 text-emerald-500" /> Open environment</div>
          <p className="mt-1.5 text-xs leading-relaxed text-muted-foreground">Every project member can read variables. Project developers and admins can edit. Reveal depends on the secret policy.</p>
        </div>
        <div className="rounded-lg border bg-card p-4 shadow-soft">
          <div className="flex items-center gap-2 text-[13px] font-semibold"><Lock className="h-3.5 w-3.5 text-warning" /> Restricted environment</div>
          <p className="mt-1.5 text-xs leading-relaxed text-muted-foreground">Only project admins and explicitly granted project members can see the environment. Grants never exceed a member&apos;s project role.</p>
        </div>
        <div className="rounded-lg border bg-card p-4 shadow-soft">
          <div className="flex items-center gap-2 text-[13px] font-semibold"><Eye className="h-3.5 w-3.5 text-primary" /> Reveal policy</div>
          <p className="mt-1.5 text-xs leading-relaxed text-muted-foreground">Developers, admins only, or explicit per-member grants. Project viewers can never reveal secrets. Organization admins always have full access.</p>
        </div>
      </div>

      {query.isLoading ? (
        <div className="space-y-4">{Array.from({ length: 2 }).map((_, i) => <Skeleton key={i} className="h-40 rounded-lg" />)}</div>
      ) : query.isError ? (
        <ErrorState title="Could not load access overview" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : !query.data || query.data.projects.length === 0 ? (
        <EmptyState
          icon={<ShieldCheck className="h-5 w-5" />}
          title="No projects you can administer"
          description="This overview lists projects where you are a project admin or an organization admin. Open the Access tab inside any project you manage to view or edit its environment policies."
          action={<Button asChild variant="outline" size="sm"><Link href="/app/projects">Browse projects</Link></Button>}
        />
      ) : (
        <div className="space-y-4">
          {query.data.projects.map((project) => (
            <Card key={project.projectId}>
              <CardContent className="p-0">
                <div className="flex flex-wrap items-center gap-3 border-b px-4 py-3.5 sm:px-5">
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <h3 className="truncate text-sm font-semibold tracking-tight">{project.projectName}</h3>
                      <span className="font-mono text-[11px] text-muted-foreground">{project.projectSlug}</span>
                      {project.projectStatus === "ARCHIVED" ? <Badge variant="warning">Archived</Badge> : null}
                    </div>
                    <p className="mt-0.5 text-xs text-muted-foreground">{project.environments.length} environment{project.environments.length === 1 ? "" : "s"} · you can manage access</p>
                  </div>
                  <Button asChild variant="outline" size="sm">
                    <Link href={`/app/projects/${project.projectId}/access`}>Manage project access <ArrowUpRight /></Link>
                  </Button>
                </div>
                {project.environments.length === 0 ? (
                  <p className="px-5 py-6 text-center text-sm text-muted-foreground">No environments in this project.</p>
                ) : (
                  <div className="divide-y">
                    {project.environments.map((env) => (
                      <div key={env.id} className="flex flex-col gap-2.5 px-4 py-3.5 sm:flex-row sm:items-center sm:px-5">
                        <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">
                          <span className="text-[13px] font-medium">{env.name}</span>
                          <span className="font-mono text-[11px] text-muted-foreground">v{env.version}</span>
                          <AccessModeBadge mode={env.accessMode} />
                          <RevealPolicyBadge policy={env.revealPolicy} />
                        </div>
                        <div className="flex flex-wrap items-center gap-1.5 sm:max-w-[55%] sm:justify-end">
                          {env.grants.length === 0 ? (
                            <span className="inline-flex items-center gap-1.5 text-[11px] text-muted-foreground"><Users className="h-3 w-3" /> No explicit grants</span>
                          ) : (
                            env.grants.map((grant) => (
                              <span key={grant.userId} className="inline-flex items-center gap-1 rounded-full border bg-background px-2 py-0.5 text-[11px]">
                                <span className="font-medium">{grant.name}</span>
                                <span className="text-muted-foreground">· {titleCase(grant.accessLevel)}{grant.canRevealSecrets ? " · reveal" : ""}</span>
                              </span>
                            ))
                          )}
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </CardContent>
            </Card>
          ))}
        </div>
      )}
    </div>
  );
}
