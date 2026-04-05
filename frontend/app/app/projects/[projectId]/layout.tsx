"use client";

import * as React from "react";
import Link from "next/link";
import { useParams, usePathname } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { Activity, Archive, ArrowLeft, LayoutGrid, Plus, Settings2, ShieldCheck, Users } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { ErrorState, Skeleton } from "@/components/ui/feedback";
import { ProjectRoleBadge } from "@/components/domain";
import { ProjectProvider } from "@/features/projects/project-context";
import { CreateEnvironmentDialog } from "@/features/environments/create-environment-dialog";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { cn } from "@/lib/utils";
import type { ProjectDetail } from "@/types/api";

const TABS = [
  { href: "", label: "Overview", icon: LayoutGrid },
  { href: "/members", label: "Members", icon: Users },
  { href: "/access", label: "Access", icon: ShieldCheck },
  { href: "/activity", label: "Activity", icon: Activity },
  { href: "/settings", label: "Settings", icon: Settings2 },
] as const;

export default function ProjectLayout({ children }: { children: React.ReactNode }) {
  const params = useParams<{ projectId: string }>();
  const projectId = params.projectId;
  const pathname = usePathname();
  const base = `/app/projects/${projectId}`;
  const query = useQuery<ProjectDetail>({
    queryKey: ["project", projectId],
    queryFn: () => apiFetch<ProjectDetail>(`/projects/${projectId}`),
    retry: false,
  });

  if (query.isLoading) {
    return (
      <div className="space-y-5" aria-label="Loading project">
        <Skeleton className="h-4 w-36" />
        <div className="flex items-start justify-between gap-4">
          <div className="space-y-2.5">
            <Skeleton className="h-8 w-64" />
            <Skeleton className="h-4 w-96 max-w-full" />
          </div>
          <Skeleton className="h-9 w-36" />
        </div>
        <Skeleton className="h-10 w-full max-w-xl" />
        <Skeleton className="h-56 w-full rounded-lg" />
      </div>
    );
  }

  if (query.isError || !query.data) {
    const notFound = query.error instanceof ApiError && query.error.status === 404;
    return (
      <div className="mx-auto max-w-lg py-16">
        <ErrorState
          title={notFound ? "Project not found" : "Could not load project"}
          message={notFound ? "This project doesn't exist or you don't have access to it. Ask a project admin to add you." : errorMessage(query.error)}
          onRetry={notFound ? undefined : () => void query.refetch()}
        />
        <div className="mt-4 flex justify-center">
          <Button asChild variant="outline" size="sm"><Link href="/app/projects"><ArrowLeft /> Back to projects</Link></Button>
        </div>
      </div>
    );
  }

  const project = query.data;

  return (
    <ProjectProvider project={project} projectId={projectId}>
      <div>
        <Link href="/app/projects" className="mb-4 inline-flex items-center gap-1.5 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground">
          <ArrowLeft className="h-3.5 w-3.5" /> Projects
          <span className="text-muted-foreground/50">/</span>
          <span className="text-muted-foreground">{project.organizationName}</span>
        </Link>

        <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2.5">
              <h1 className="text-balance text-[24px] font-semibold leading-tight tracking-tight sm:text-[26px]">{project.name}</h1>
              {project.status === "ARCHIVED" ? <Badge variant="warning"><Archive /> Archived</Badge> : <Badge variant="success">Active</Badge>}
              <ProjectRoleBadge role={project.projectRole} />
            </div>
            <p className="mt-1.5 max-w-2xl text-sm text-muted-foreground">{project.description || "No description provided for this project."}</p>
          </div>
          <div className="flex shrink-0 flex-wrap gap-2">
            {project.capabilities.canCreateEnvironment ? (
              <CreateEnvironmentDialog
                projectId={projectId}
                trigger={
                  <Button size="sm"><Plus /> New environment</Button>
                }
              />
            ) : null}
          </div>
        </div>

        {project.status === "ARCHIVED" ? (
          <div className="mt-5 flex items-start gap-2.5 rounded-lg border border-warning/30 bg-warning/10 px-4 py-3 text-sm">
            <Archive className="mt-0.5 h-4 w-4 shrink-0 text-warning" />
            <div>
              <p className="font-medium">This project is archived</p>
              <p className="text-muted-foreground">Environments are read-only. Restore the project from Settings to add or edit variables.</p>
            </div>
          </div>
        ) : null}

        <nav className="no-scrollbar mt-6 flex gap-1 overflow-x-auto border-b" aria-label="Project sections">
          {TABS.map((tab) => {
            const href = `${base}${tab.href}`;
            const active = tab.href === "" ? pathname === base || pathname === `${base}/` : pathname.startsWith(href);
            const Icon = tab.icon;
            return (
              <Link
                key={tab.href}
                href={href}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "relative inline-flex shrink-0 items-center gap-2 px-3 py-2.5 text-[13px] font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                  active ? "text-foreground" : "text-muted-foreground hover:text-foreground",
                )}
              >
                <Icon className={cn("h-3.5 w-3.5", active ? "text-primary" : "")} />
                {tab.label}
                {active ? <span className="absolute inset-x-1 -bottom-px h-0.5 rounded-full bg-primary" /> : null}
              </Link>
            );
          })}
        </nav>

        <div className="pt-6">{children}</div>
      </div>
    </ProjectProvider>
  );
}
