"use client";

import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { RefreshCw, ScrollText, Search } from "lucide-react";
import { useProject } from "@/features/projects/project-context";
import { AuditItem } from "@/features/audit/audit-item";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { apiFetch, errorMessage } from "@/lib/api";
import { AUDIT_ACTIONS, auditMeta } from "@/lib/audit";
import type { AuditLog } from "@/types/api";

export default function ProjectActivityPage() {
  const { project, projectId } = useProject();
  const [search, setSearch] = React.useState("");
  const query = useQuery<{ items: AuditLog[] }>({
    queryKey: ["project-activity", projectId, 50],
    queryFn: () => apiFetch<{ items: AuditLog[] }>(`/projects/${projectId}/activity?limit=50`),
  });
  const projectNames = { [project.id]: project.name };
  const environmentNames = Object.fromEntries(project.environments.map((env) => [env.id, env.name]));
  const items = query.data?.items ?? [];
  const q = search.trim().toLowerCase();
  const filtered = items.filter((log) => {
    if (!q) return true;
    const actor = `${log.actorName ?? ""} ${log.actorEmail ?? ""}`.toLowerCase();
    const action = `${log.action} ${auditMeta(log.action).label}`.toLowerCase();
    const meta = JSON.stringify(log.metadata ?? {}).toLowerCase();
    return actor.includes(q) || action.includes(q) || meta.includes(q);
  });

  return (
    <div className="space-y-4">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h2 className="text-sm font-semibold tracking-tight">Project activity</h2>
          <p className="mt-0.5 text-xs text-muted-foreground">The latest 50 configuration, secret, access, and membership events for this project.</p>
        </div>
        <Button variant="outline" size="sm" onClick={() => void query.refetch()} disabled={query.isFetching}>
          <RefreshCw className={query.isFetching ? "animate-spin" : ""} /> Refresh
        </Button>
      </div>

      <Card>
        <CardContent className="p-0">
          <div className="flex items-center gap-2 border-b p-3">
            <div className="relative w-full max-w-xs">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
              <Input placeholder="Filter by actor, action, or key…" className="h-8 pl-8 text-xs" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Filter activity" />
            </div>
            <span className="ml-auto text-xs text-muted-foreground">{filtered.length} event{filtered.length === 1 ? "" : "s"}</span>
          </div>
          {query.isLoading ? (
            <div className="space-y-4 p-5">
              {Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}
            </div>
          ) : query.isError ? (
            <ErrorState className="border-0" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
          ) : filtered.length === 0 ? (
            <EmptyState
              className="border-0"
              icon={<ScrollText className="h-5 w-5" />}
              title={items.length === 0 ? "No activity yet" : "No events match your filter"}
              description={items.length === 0 ? "Activity appears as soon as variables are changed, secrets revealed, or the CLI syncs." : "Try a different actor, action, or variable name."}
              action={items.length > 0 ? <Button variant="outline" size="sm" onClick={() => setSearch("")}>Clear filter</Button> : undefined}
            />
          ) : (
            <div className="divide-y px-4 sm:px-5">
              {filtered.map((log) => (
                <AuditItem key={log.id} log={log} projectNames={projectNames} environmentNames={environmentNames} showIp />
              ))}
            </div>
          )}
        </CardContent>
      </Card>
      <p className="text-[11px] text-muted-foreground">
        Available actions: {AUDIT_ACTIONS.length} event types. Audit entries never include secret values, tokens, or key material.
      </p>
    </div>
  );
}
