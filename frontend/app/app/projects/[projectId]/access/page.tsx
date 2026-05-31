"use client";

import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { Lock, Settings2, ShieldCheck, Users } from "lucide-react";
import { useProject } from "@/features/projects/project-context";
import { EnvironmentAccessDialog } from "@/features/environments/environment-access-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Badge } from "@/components/ui/badge";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { AccessModeBadge, EnvironmentTypeIcon, RevealPolicyBadge } from "@/components/domain";
import { AdminRequired } from "@/components/layout/admin-gate";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { cn, titleCase } from "@/lib/utils";
import type { AccessOverview, AccessibleProjectAccess } from "@/types/api";

export default function ProjectAccessPage() {
  const { project, projectId } = useProject();
  const activeOrg = useActiveOrg();
  const [managedEnvId, setManagedEnvId] = React.useState<string | null>(null);

  const query = useQuery<AccessOverview>({
    queryKey: ["access-overview", activeOrg.id],
    queryFn: () => apiFetch<AccessOverview>(`/organizations/${activeOrg.id}/access`),
    enabled: project.capabilities.canManageAccess,
  });

  if (!project.capabilities.canManageAccess) {
    return <AdminRequired title="Project admin access required" />;
  }

  const projectAccess: AccessibleProjectAccess | undefined = query.data?.projects.find((p) => p.projectId === projectId);

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <h2 className="text-sm font-semibold tracking-tight">Environment access policies</h2>
          <p className="mt-1 max-w-3xl text-xs leading-relaxed text-muted-foreground">
            Each environment is independent. <span className="font-medium text-foreground">Open</span> environments are readable by every project member.{" "}
            <span className="font-medium text-foreground">Restricted</span> environments require an explicit grant (project admins always have access). Reveal policies decide who may decrypt secret values.
          </p>
        </div>
        <Badge variant="neutral" className="w-fit shrink-0"><ShieldCheck /> Project admins have full access</Badge>
      </div>

      {query.isLoading ? (
        <div className="space-y-3">
          {Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-28 w-full rounded-lg" />)}
        </div>
      ) : query.isError ? (
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : !projectAccess || projectAccess.environments.length === 0 ? (
        <EmptyState icon={<Lock className="h-5 w-5" />} title="No environments to configure" description="Create an environment first, then define its access policy here." />
      ) : (
        <div className="space-y-3">
          {project.environments.map((env) => {
            const envAccess = projectAccess.environments.find((e) => e.id === env.id);
            return (
              <Card key={env.id}>
                <CardContent className="p-4 sm:p-5">
                  <div className="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
                    <div className="flex min-w-0 items-start gap-3">
                      <span
                        className={cn(
                          "flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border",
                          env.type === "PRODUCTION" ? "border-primary/30 bg-primary/10 text-primary" : "border-border bg-muted text-muted-foreground",
                        )}
                      >
                        <EnvironmentTypeIcon type={env.type} />
                      </span>
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <h3 className="text-[14px] font-semibold">{env.name}</h3>
                          <span className="font-mono text-[11px] text-muted-foreground">{env.slug}</span>
                          <span className="font-mono text-[11px] text-muted-foreground">· v{env.version}</span>
                        </div>
                        <div className="mt-2 flex flex-wrap items-center gap-1.5">
                          <AccessModeBadge mode={env.accessMode} />
                          <RevealPolicyBadge policy={env.revealPolicy} />
                        </div>
                        <div className="mt-3 flex flex-wrap items-center gap-1.5">
                          {!envAccess || envAccess.grants.length === 0 ? (
                            <span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground">
                              <Users className="h-3.5 w-3.5" /> No explicit grants. {env.accessMode === "RESTRICTED" ? "Only project admins can access." : "All project members can read."}
                            </span>
                          ) : (
                            envAccess.grants.map((grant) => (
                              <span key={grant.userId} className="inline-flex items-center gap-1.5 rounded-full border bg-background py-0.5 pl-1 pr-2 text-[11px]">
                                <span className="flex h-4 w-4 items-center justify-center rounded-full bg-primary/15 text-[9px] font-semibold text-primary">
                                  {grant.name.slice(0, 1).toUpperCase()}
                                </span>
                                <span className="font-medium">{grant.name}</span>
                                <span className="text-muted-foreground">· {titleCase(grant.accessLevel)}{grant.canRevealSecrets ? " · reveal" : ""}</span>
                              </span>
                            ))
                          )}
                        </div>
                      </div>
                    </div>
                    <Button variant="outline" size="sm" className="shrink-0 self-start" onClick={() => setManagedEnvId(env.id)}>
                      <Settings2 /> Manage access
                    </Button>
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}

      <EnvironmentAccessDialog environmentId={managedEnvId} open={!!managedEnvId} onOpenChange={(open) => !open && setManagedEnvId(null)} />
    </div>
  );
}
