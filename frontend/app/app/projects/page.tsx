"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { Archive, ArrowRight, ArrowUpRight, FolderKanban, KeyRound, Layers, Plus, RefreshCw, Users } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { ProjectRoleBadge } from "@/components/domain";
import { CreateProjectDialog } from "@/features/projects/create-project-dialog";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { cn, formatRelative, pluralize } from "@/lib/utils";
import type { ProjectPage, ProjectSummary } from "@/types/api";

const STATUS_TABS = [
  { value: "", label: "All projects" },
  { value: "ACTIVE", label: "Active" },
  { value: "ARCHIVED", label: "Archived" },
] as const;

const ACCENTS = [
  "bg-orange-500/12 text-orange-600 dark:text-orange-400 border-orange-500/20",
  "bg-sky-500/12 text-sky-600 dark:text-sky-400 border-sky-500/20",
  "bg-emerald-500/12 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
  "bg-violet-500/12 text-violet-600 dark:text-violet-400 border-violet-500/20",
];

function ProjectCard({ project, index }: { project: ProjectSummary; index: number }) {
  const accent = ACCENTS[index % ACCENTS.length];
  return (
    <Link
      href={`/app/projects/${project.id}`}
      className="group flex flex-col rounded-lg border bg-card p-5 shadow-soft transition-all hover:-translate-y-0.5 hover:border-primary/30 hover:shadow-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
      <div className="flex items-start gap-3">
        <span className={cn("flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border", accent)}>
          <FolderKanban className="h-4 w-4" />
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex items-center gap-2">
            <h3 className="truncate text-[15px] font-semibold tracking-tight">{project.name}</h3>
            <ArrowUpRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground opacity-0 transition-opacity group-hover:opacity-100" />
          </div>
          <p className="truncate font-mono text-[11px] text-muted-foreground">{project.slug}</p>
        </div>
        <div className="flex shrink-0 flex-col items-end gap-1.5">
          {project.status === "ARCHIVED" ? (
            <Badge variant="warning"><Archive /> Archived</Badge>
          ) : null}
          <ProjectRoleBadge role={project.role} />
        </div>
      </div>

      <p className="mt-4 line-clamp-2 min-h-[40px] text-[13px] leading-relaxed text-muted-foreground">
        {project.description || "No description provided."}
      </p>

      <div className="mt-5 grid grid-cols-4 gap-2 rounded-md border bg-background/60 p-2.5 text-center">
        <div>
          <div className="flex items-center justify-center gap-1 text-sm font-semibold tabular-nums"><Layers className="h-3 w-3 text-muted-foreground" />{project.environmentCount}</div>
          <div className="mt-0.5 text-[10px] uppercase tracking-wide text-muted-foreground">Envs</div>
        </div>
        <div>
          <div className="text-sm font-semibold tabular-nums">{project.variableCount}</div>
          <div className="mt-0.5 text-[10px] uppercase tracking-wide text-muted-foreground">Vars</div>
        </div>
        <div>
          <div className="flex items-center justify-center gap-1 text-sm font-semibold tabular-nums"><KeyRound className="h-3 w-3 text-muted-foreground" />{project.secretCount}</div>
          <div className="mt-0.5 text-[10px] uppercase tracking-wide text-muted-foreground">Secrets</div>
        </div>
        <div>
          <div className="flex items-center justify-center gap-1 text-sm font-semibold tabular-nums"><Users className="h-3 w-3 text-muted-foreground" />{project.memberCount}</div>
          <div className="mt-0.5 text-[10px] uppercase tracking-wide text-muted-foreground">Members</div>
        </div>
      </div>

      <div className="mt-4 flex items-center justify-between text-[11px] text-muted-foreground">
        <span>Updated {formatRelative(project.updatedAt)}</span>
        <span>{pluralize(project.revisionSum, "revision")} total</span>
      </div>
    </Link>
  );
}

export default function ProjectsPage() {
  const activeOrg = useActiveOrg();
  const [status, setStatus] = React.useState<string>("");
  const [page, setPage] = React.useState(0);
  const query = useQuery<ProjectPage>({
    queryKey: ["projects", activeOrg.id, status, page],
    queryFn: () => {
      const params = new URLSearchParams({ page: String(page), size: "24" });
      if (status) params.set("status", status);
      return apiFetch<ProjectPage>(`/organizations/${activeOrg.id}/projects?${params.toString()}`);
    },
  });
  const canCreate = activeOrg.role !== "VIEWER";

  return (
    <div>
      <PageHeader
        title="Projects"
        description="Every project holds its own environments, variables, versions, members, and access policies."
        actions={
          <>
            <Button variant="outline" size="sm" onClick={() => void query.refetch()} disabled={query.isFetching}>
              <RefreshCw className={query.isFetching ? "animate-spin" : ""} /> Refresh
            </Button>
            {canCreate ? (
              <CreateProjectDialog
                trigger={
                  <Button size="sm"><Plus /> New project</Button>
                }
              />
            ) : null}
          </>
        }
      />

      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="inline-flex rounded-lg border bg-muted/50 p-0.5" role="tablist" aria-label="Filter projects by status">
          {STATUS_TABS.map((tab) => (
            <button
              key={tab.value}
              type="button"
              role="tab"
              aria-selected={status === tab.value}
              onClick={() => { setStatus(tab.value); setPage(0); }}
              className={cn(
                "rounded-md px-3 py-1.5 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                status === tab.value ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground",
              )}
            >
              {tab.label}
            </button>
          ))}
        </div>
        {query.data ? (
          <span className="text-xs text-muted-foreground">
            {query.data.total === 0 ? "No projects" : `${query.data.total} project${query.data.total === 1 ? "" : "s"}`}
          </span>
        ) : null}
      </div>

      {query.isLoading ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {Array.from({ length: 6 }).map((_, i) => (
            <Skeleton key={i} className="h-[268px] rounded-lg" />
          ))}
        </div>
      ) : query.isError ? (
        <ErrorState title="Could not load projects" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : !query.data || query.data.items.length === 0 ? (
        status ? (
          <EmptyState
            icon={<Archive className="h-5 w-5" />}
            title={`No ${status.toLowerCase()} projects`}
            description="Try a different filter, or create a new project."
            action={<Button variant="outline" onClick={() => { setStatus(""); setPage(0); }}>Show all projects</Button>}
          />
        ) : (
          <EmptyState
            icon={<FolderKanban className="h-5 w-5" />}
            title="No projects yet"
            description={canCreate ? "Create a project to start organizing environment variables by environment. Production comes secured by default." : "Ask an organization admin or developer to create a project, then add you as a member."}
            action={canCreate ? <CreateProjectDialog trigger={<Button><Plus /> Create project</Button>} /> : undefined}
          />
        )
      ) : (
        <>
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
            {query.data.items.map((project, index) => (
              <ProjectCard key={project.id} project={project} index={index} />
            ))}
          </div>
          {query.data.totalPages > 1 ? (
            <div className="mt-6 flex items-center justify-between text-xs text-muted-foreground">
              <span>Page {query.data.page + 1} of {query.data.totalPages}</span>
              <div className="flex gap-2">
                <Button variant="outline" size="sm" disabled={page === 0} onClick={() => setPage((p) => Math.max(0, p - 1))}>Previous</Button>
                <Button variant="outline" size="sm" disabled={page + 1 >= query.data.totalPages} onClick={() => setPage((p) => p + 1)}>Next <ArrowRight /></Button>
              </div>
            </div>
          ) : null}
        </>
      )}
    </div>
  );
}
