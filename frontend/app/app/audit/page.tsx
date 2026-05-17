"use client";

import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { RefreshCw, ScrollText } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { AdminRequired } from "@/components/layout/admin-gate";
import { Avatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Select } from "@/components/ui/select";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { AuditActionBadge } from "@/features/audit/audit-item";
import { apiFetch, errorMessage } from "@/lib/api";
import { AUDIT_ACTIONS, auditMeta, describeAudit } from "@/lib/audit";
import { canManageOrg, useActiveOrg } from "@/lib/auth";
import { formatDate, formatRelative } from "@/lib/utils";
import type { AuditPage, ProjectPage } from "@/types/api";

export default function AuditLogsPage() {
  const activeOrg = useActiveOrg();
  const isAdmin = canManageOrg(activeOrg.role);
  const [action, setAction] = React.useState("");
  const [projectId, setProjectId] = React.useState("");
  const [page, setPage] = React.useState(0);
  const size = 30;

  const projectsQuery = useQuery<ProjectPage>({
    queryKey: ["projects", activeOrg.id, "audit-filter"],
    queryFn: () => apiFetch<ProjectPage>(`/organizations/${activeOrg.id}/projects?page=0&size=48`),
    enabled: isAdmin,
  });
  const projectNames = React.useMemo(() => {
    const map: Record<string, string> = {};
    (projectsQuery.data?.items ?? []).forEach((p) => { map[p.id] = p.name; });
    return map;
  }, [projectsQuery.data]);

  const query = useQuery<AuditPage>({
    queryKey: ["audit", activeOrg.id, projectId, action, page],
    queryFn: () => {
      const qs = new URLSearchParams({ orgId: activeOrg.id, page: String(page), size: String(size) });
      if (action) qs.set("action", action);
      if (projectId) qs.set("projectId", projectId);
      return apiFetch<AuditPage>(`/audit?${qs.toString()}`);
    },
    enabled: isAdmin,
  });

  if (!isAdmin) {
    return (
      <div>
        <PageHeader title="Audit Logs" description="Organization-wide security and configuration audit trail." />
        <AdminRequired title="Audit logs require organization admin access" />
      </div>
    );
  }

  const actionOptions = [
    { value: "", label: "All events" },
    ...AUDIT_ACTIONS.map((value) => ({ value, label: auditMeta(value).label })),
  ];

  return (
    <div>
      <PageHeader
        title="Audit Logs"
        description="An append-only record of configuration changes, secret accesses, synchronization, and administrative actions. Values, tokens, and key material are never recorded."
        actions={
          <Button variant="outline" size="sm" onClick={() => void query.refetch()} disabled={query.isFetching}>
            <RefreshCw className={query.isFetching ? "animate-spin" : ""} /> Refresh
          </Button>
        }
      />

      <Card>
        <CardContent className="p-0">
          <div className="flex flex-col gap-2.5 border-b p-3.5 sm:flex-row sm:items-center">
            <Select
              aria-label="Filter by event type"
              className="h-8 w-full text-xs sm:w-[220px]"
              value={action}
              onChange={(e) => { setAction(e.target.value); setPage(0); }}
              options={actionOptions}
            />
            <Select
              aria-label="Filter by project"
              className="h-8 w-full text-xs sm:w-[200px]"
              value={projectId}
              onChange={(e) => { setProjectId(e.target.value); setPage(0); }}
              options={[{ value: "", label: "All projects" }, ...(projectsQuery.data?.items ?? []).map((p) => ({ value: p.id, label: p.name }))]}
            />
            {(action || projectId) ? (
              <Button variant="ghost" size="sm" className="h-8 text-xs text-muted-foreground" onClick={() => { setAction(""); setProjectId(""); setPage(0); }}>Clear filters</Button>
            ) : null}
            {query.data ? <span className="text-xs text-muted-foreground sm:ml-auto">{query.data.total} event{query.data.total === 1 ? "" : "s"}</span> : null}
          </div>

          {query.isLoading ? (
            <div className="space-y-3 p-5">{Array.from({ length: 7 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
          ) : query.isError ? (
            <ErrorState className="border-0" title="Could not load audit logs" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
          ) : !query.data || query.data.items.length === 0 ? (
            <EmptyState
              className="border-0"
              icon={<ScrollText className="h-5 w-5" />}
              title="No audit events match"
              description={action || projectId ? "Try clearing the event type or project filters." : "Configuration changes, reveals, and administrative actions will appear here."}
              action={action || projectId ? <Button variant="outline" size="sm" onClick={() => { setAction(""); setProjectId(""); setPage(0); }}>Clear filters</Button> : undefined}
            />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[860px] text-sm">
                <thead>
                  <tr className="border-b text-left text-[11px] uppercase tracking-wider text-muted-foreground">
                    <th className="px-4 py-2.5 font-medium">Time</th>
                    <th className="px-4 py-2.5 font-medium">Actor</th>
                    <th className="px-4 py-2.5 font-medium">Event</th>
                    <th className="px-4 py-2.5 font-medium">Project</th>
                    <th className="px-4 py-2.5 font-medium">Source IP</th>
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {query.data.items.map((log) => {
                    const actor = log.actorName || log.actorEmail || "System";
                    const description = describeAudit(log, projectNames);
                    const automatable = log.action.startsWith("VARIABLE_") || log.action === "ENVIRONMENT_UPDATED" || log.action.startsWith("SECRET") || log.action === "SYNC_PUSH";
                    return (
                      <tr key={log.id} className="align-top hover:bg-accent/30">
                        <td className="whitespace-nowrap px-4 py-3">
                          <div className="text-xs font-medium">{formatRelative(log.createdAt)}</div>
                          <div className="mt-0.5 text-[11px] text-muted-foreground">{formatDate(log.createdAt)}</div>
                        </td>
                        <td className="px-4 py-3">
                          <div className="flex items-center gap-2.5">
                            <Avatar name={actor} size="sm" />
                            <div className="min-w-0">
                              <div className="max-w-[180px] truncate text-[13px] font-medium">{actor}</div>
                              {log.actorEmail && log.actorEmail !== actor ? <div className="max-w-[180px] truncate text-[11px] text-muted-foreground">{log.actorEmail}</div> : null}
                            </div>
                          </div>
                        </td>
                        <td className="max-w-[360px] px-4 py-3">
                          <AuditActionBadge action={log.action} />
                          <p className="mt-1 text-xs leading-relaxed text-muted-foreground">{description}</p>
                          {automatable && log.resourceType && log.resourceType !== "organization" ? <p className="mt-0.5 text-[10px] text-muted-foreground/70">{log.resourceType}</p> : null}
                        </td>
                        <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">
                          {log.projectId ? (projectNames[log.projectId] ?? "Project") : "Organization"}
                        </td>
                        <td className="whitespace-nowrap px-4 py-3 font-mono text-[11px] text-muted-foreground">{log.ipAddress ?? "—"}</td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
          {query.data && query.data.totalPages > 1 ? (
            <div className="flex items-center justify-between border-t px-4 py-3 text-xs text-muted-foreground">
              <span>Page {query.data.page + 1} of {query.data.totalPages}</span>
              <div className="flex gap-2">
                <Button variant="outline" size="sm" className="h-7" disabled={page === 0} onClick={() => setPage((p) => Math.max(0, p - 1))}>Previous</Button>
                <Button variant="outline" size="sm" className="h-7" disabled={page + 1 >= query.data.totalPages} onClick={() => setPage((p) => p + 1)}>Next</Button>
              </div>
            </div>
          ) : null}
        </CardContent>
      </Card>
    </div>
  );
}
