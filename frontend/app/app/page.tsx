"use client";

import * as React from "react";
import Link from "next/link";
import { useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { FolderKanban, KeyRound, Plus, RefreshCw } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { CreateProjectDialog } from "@/features/projects/create-project-dialog";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { cn, pluralize } from "@/lib/utils";
import type { EnvironmentSummary, ProjectDetail, ProjectPage, VariablePage, VariableView } from "@/types/api";

interface OverviewEnvironment {
  projectId: string;
  projectName: string;
  env: EnvironmentSummary;
}

interface MatrixRow {
  key: string;
  isSecret: boolean;
  cells: Array<VariableView | undefined>;
}

const MASK = "••••••••••••••";

export default function DashboardOverviewPage() {
  const activeOrg = useActiveOrg();
  const queryClient = useQueryClient();

  const projectsQuery = useQuery<ProjectPage>({
    queryKey: ["projects", activeOrg.id, "overview"],
    queryFn: () => {
      const params = new URLSearchParams({ page: "0", size: "24" });
      return apiFetch<ProjectPage>(`/organizations/${activeOrg.id}/projects?${params.toString()}`);
    },
  });

  const projects = projectsQuery.data?.items ?? [];

  const projectQueries = useQueries({
    queries: projects.map((project) => ({
      queryKey: ["project", project.id],
      queryFn: () => apiFetch<ProjectDetail>(`/projects/${project.id}`),
    })),
  });

  const environments: OverviewEnvironment[] = projectQueries.flatMap((query, index) => {
    const project = projects[index];
    const detail = query.data;
    if (!project || !detail) return [];
    return detail.environments.map((env) => ({
      projectId: project.id,
      projectName: project.name,
      env,
    }));
  });

  const variableQueries = useQueries({
    queries: environments.map(({ env }) => ({
      queryKey: ["variables", env.id, "overview"],
      queryFn: () =>
        apiFetch<VariablePage>(`/environments/${env.id}/variables?page=0&size=200&sort=key&order=asc`),
    })),
  });

  const rowsByKey = new Map<string, MatrixRow>();
  variableQueries.forEach((query, columnIndex) => {
    for (const variable of query.data?.items ?? []) {
      let row = rowsByKey.get(variable.key);
      if (!row) {
        row = { key: variable.key, isSecret: variable.isSecret, cells: environments.map(() => undefined) };
        rowsByKey.set(variable.key, row);
      }
      if (variable.isSecret) row.isSecret = true;
      row.cells[columnIndex] = variable;
    }
  });
  const rows = Array.from(rowsByKey.values()).sort((a, b) => a.key.localeCompare(b.key));

  const projectsLoading = projectsQuery.isLoading;
  const detailsLoading = projectQueries.some((query) => query.isLoading);
  const variablesLoading = variableQueries.some((query) => query.isLoading);
  const refreshing =
    projectsQuery.isFetching ||
    projectQueries.some((query) => query.isFetching) ||
    variableQueries.some((query) => query.isFetching);
  const failedDetail = projectQueries.find((query) => query.isError)?.error;
  const allColumnsFailed =
    environments.length > 0 &&
    variableQueries.length === environments.length &&
    variableQueries.every((query) => query.isError);
  const multipleProjects = new Set(environments.map((item) => item.projectId)).size > 1;

  function refresh() {
    void queryClient.invalidateQueries({ queryKey: ["projects"] });
    void queryClient.invalidateQueries({ queryKey: ["project"] });
    void queryClient.invalidateQueries({ queryKey: ["variables"] });
  }

  const loading = projectsLoading || detailsLoading;
  const columnCount = environments.length + 2;

  return (
    <div>
      <PageHeader
        title="Secrets Overview"
        description="Inspect configuration and secrets across every environment. Use the Nexora CLI to sync local .env files and CI pipelines."
        actions={
          <>
            <Button variant="outline" size="sm" onClick={refresh} disabled={refreshing}>
              <RefreshCw className={refreshing ? "animate-spin" : ""} /> Refresh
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

      {loading ? (
        <div className="overflow-hidden rounded-lg border bg-card" aria-label="Loading secrets overview">
          <div className="flex h-11 items-center gap-6 border-b bg-muted/30 px-4">
            <Skeleton className="h-3 w-24" />
            <Skeleton className="h-3 w-28" />
            <Skeleton className="h-3 w-24" />
            <Skeleton className="h-3 w-24" />
          </div>
          <div className="space-y-4 p-4">
            {Array.from({ length: 8 }).map((_, index) => (
              <div key={index} className="flex items-center gap-6">
                <Skeleton className="h-3 w-6" />
                <Skeleton className="h-3 w-44" />
                <Skeleton className="h-3 flex-1" />
                <Skeleton className="h-3 flex-1" />
                <Skeleton className="h-3 flex-1" />
              </div>
            ))}
          </div>
        </div>
      ) : projectsQuery.isError ? (
        <ErrorState
          title="Secrets overview unavailable"
          message={errorMessage(projectsQuery.error)}
          onRetry={() => void projectsQuery.refetch()}
        />
      ) : projects.length === 0 ? (
        <EmptyState
          icon={<FolderKanban className="h-4 w-4" />}
          title="Create your first project"
          description="Projects group environments and variables. Start with Development, Staging, and a restricted Production environment, then invite your team."
          action={
            <CreateProjectDialog
              trigger={
                <Button>
                  <Plus /> Create project
                </Button>
              }
            />
          }
        />
      ) : environments.length === 0 ? (
        failedDetail ? (
          <ErrorState
            title="Could not load environments"
            message={errorMessage(failedDetail)}
            onRetry={refresh}
          />
        ) : (
          <EmptyState
            icon={<KeyRound className="h-4 w-4" />}
            title="No environments available"
            description="You do not have access to an environment in this organization yet. Ask a project admin to add you."
          />
        )
      ) : allColumnsFailed ? (
        <ErrorState
          title="Could not load environment variables"
          message={errorMessage(variableQueries.find((query) => query.isError)?.error)}
          onRetry={refresh}
        />
      ) : (
        <>
          <div className="overflow-hidden rounded-lg border bg-card">
            <div className="overflow-x-auto">
              <table className="w-full min-w-[720px] border-collapse text-left text-[13px]">
                <thead>
                  <tr className="border-b bg-muted/30 text-[11px] font-medium text-muted-foreground">
                    <th className="w-12 px-4 py-2.5 text-right font-medium">#</th>
                    <th className="min-w-[220px] px-4 py-2.5 font-medium">Secret</th>
                    {environments.map(({ projectName, env }) => (
                      <th key={env.id} className="min-w-[170px] px-4 py-2.5 align-bottom font-medium">
                        <div className="flex items-center gap-2">
                          <span className="text-[12px] font-medium text-foreground">{env.name}</span>
                          <span className="inline-flex h-4 min-w-4 items-center justify-center rounded-[3px] bg-primary/90 px-1 text-[10px] font-semibold leading-none text-primary-foreground">
                            {env.variableCount}
                          </span>
                        </div>
                        {multipleProjects ? (
                          <div className="mt-0.5 text-[10px] font-normal text-muted-foreground">{projectName}</div>
                        ) : null}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {variablesLoading && rows.length === 0 ? (
                    Array.from({ length: 6 }).map((_, rowIndex) => (
                      <tr key={rowIndex}>
                        <td className="px-4 py-3 text-right">
                          <Skeleton className="ml-auto h-3 w-4" />
                        </td>
                        <td className="px-4 py-3">
                          <Skeleton className="h-3 w-36" />
                        </td>
                        {environments.map(({ env }) => (
                          <td key={env.id} className="px-4 py-3">
                            <Skeleton className="h-3 w-24" />
                          </td>
                        ))}
                      </tr>
                    ))
                  ) : rows.length === 0 ? (
                    <tr>
                      <td colSpan={columnCount} className="px-6 py-16 text-center">
                        <div className="mx-auto mb-3 flex h-10 w-10 items-center justify-center rounded-md border bg-muted/50 text-muted-foreground">
                          <KeyRound className="h-4 w-4" />
                        </div>
                        <h2 className="text-sm font-semibold">No variables yet</h2>
                        <p className="mx-auto mt-1 max-w-md text-[13px] text-muted-foreground">
                          Add variables to an environment, import an existing .env file, or push from the CLI.
                        </p>
                        <Button asChild size="sm" variant="outline" className="mt-4">
                          <Link href={`/app/projects/${environments[0]!.projectId}/environments/${environments[0]!.env.id}`}>
                            Open {environments[0]!.env.name}
                          </Link>
                        </Button>
                      </td>
                    </tr>
                  ) : (
                    rows.map((row, rowIndex) => (
                      <tr key={row.key} className="transition-colors hover:bg-accent/30">
                        <td className="px-4 py-2.5 text-right font-mono text-[11px] text-muted-foreground">{rowIndex + 1}</td>
                        <td className="whitespace-nowrap px-4 py-2.5 font-mono text-[12px] text-foreground/90">{row.key}</td>
                        {environments.map(({ env }, columnIndex) => {
                          const variable = row.cells[columnIndex];
                          const columnQuery = variableQueries[columnIndex];
                          return (
                            <td key={env.id} className="px-4 py-2.5">
                              {columnQuery?.isLoading ? (
                                <Skeleton className="h-3 w-24" />
                              ) : columnQuery?.isError ? (
                                <span className="font-mono text-[12px] text-muted-foreground">unavailable</span>
                              ) : !variable ? (
                                <span className="font-mono text-[12px] italic text-missing">missing</span>
                              ) : variable.isSecret ? (
                                <span className="select-none font-mono text-[12px] tracking-[0.14em] text-muted-foreground">{MASK}</span>
                              ) : (
                                <span
                                  className={cn(
                                    "block max-w-[220px] truncate font-mono text-[12px] text-muted-foreground",
                                    variable.value === "" && "italic",
                                  )}
                                  title={variable.value && variable.value.length > 32 ? variable.value : undefined}
                                >
                                  {variable.value === "" ? "empty" : variable.value}
                                </span>
                              )}
                            </td>
                          );
                        })}
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>

            <div className="flex flex-wrap items-center gap-2 border-t bg-muted/20 px-3 py-3">
              {environments.map(({ projectId, projectName, env }) => (
                <Button
                  key={env.id}
                  asChild
                  variant="outline"
                  size="sm"
                  className="min-w-[132px] flex-1 justify-center bg-background"
                  title={multipleProjects ? `${projectName} · ${env.name}` : env.name}
                >
                  <Link href={`/app/projects/${projectId}/environments/${env.id}`}>Open {env.name}</Link>
                </Button>
              ))}
            </div>
          </div>

          <p className="mt-3 text-[11px] text-muted-foreground">
            {pluralize(rows.length, "key")} across {pluralize(environments.length, "environment")}. Secret values stay masked; open an environment to reveal with permission.
          </p>
        </>
      )}
    </div>
  );
}
