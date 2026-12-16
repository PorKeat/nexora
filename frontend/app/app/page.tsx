"use client";

import * as React from "react";
import Link from "next/link";
import { useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowUpRight,
  Clock,
  Copy,
  Download,
  Eye,
  EyeOff,
  FileUp,
  FolderKanban,
  GitCompareArrows,
  History,
  KeyRound,
  Layers,
  Lock,
  MoreHorizontal,
  Pencil,
  Plus,
  RefreshCw,
  RotateCw,
  Search,
  Terminal,
  Trash2,
  Upload,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { CopyButton } from "@/components/ui/copy-button";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/select";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/dialog";
import { EmptyState, ErrorState, Skeleton, Spinner } from "@/components/ui/feedback";
import { AccessModeBadge, EnvironmentTypeIcon, RevealPolicyBadge, ValueTypeBadge } from "@/components/domain";
import { CreateProjectDialog } from "@/features/projects/create-project-dialog";
import { VariableFormDialog } from "@/features/environments/variable-form-dialog";
import { ImportVariablesDialog } from "@/features/environments/import-variables-dialog";
import { ExportVariablesDialog } from "@/features/environments/export-variables-dialog";
import { CopyVariablesDialog } from "@/features/environments/copy-variables-dialog";
import { RotateSecretDialog } from "@/features/environments/rotate-secret-dialog";
import { VariableHistoryDialog } from "@/features/environments/variable-history-dialog";
import { SyncEnvironmentDialog } from "@/features/environments/sync-environment-dialog";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { cn, copyToClipboard, formatDate, formatRelative, pluralize } from "@/lib/utils";
import type { EnvironmentSummary, ProjectDetail, ProjectPage, VariablePage, VariableView } from "@/types/api";

interface WorkspaceEnvironment {
  projectId: string;
  projectName: string;
  projectSlug: string;
  projectStatus: "ACTIVE" | "ARCHIVED";
  env: EnvironmentSummary;
}

interface RevealedValue {
  value: string;
  expiresAt: number;
}

const MASK = "••••••••••••••";
const REVEAL_DURATION_MS = 60_000;
const PAGE_SIZE = 50;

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

  const environments: WorkspaceEnvironment[] = projectQueries.flatMap((query, index) => {
    const project = projects[index];
    const detail = query.data;
    if (!project || !detail) return [];
    return detail.environments.map((env) => ({
      projectId: project.id,
      projectName: project.name,
      projectSlug: detail.slug,
      projectStatus: detail.status,
      env,
    }));
  });

  // ------------------------------------------------------------- state

  const [selectedEnvId, setSelectedEnvId] = React.useState("");
  const [searchInput, setSearchInput] = React.useState("");
  const [search, setSearch] = React.useState("");
  const [secretFilter, setSecretFilter] = React.useState<"" | "true" | "false">("");
  const [page, setPage] = React.useState(0);
  const [revealed, setRevealed] = React.useState<Record<string, RevealedValue>>({});
  const [revealBusyId, setRevealBusyId] = React.useState<string | null>(null);

  const [formState, setFormState] = React.useState<{ open: boolean; mode: "create" | "edit"; variable?: VariableView }>({ open: false, mode: "create" });
  const [rotating, setRotating] = React.useState<VariableView | null>(null);
  const [historyVariable, setHistoryVariable] = React.useState<VariableView | null>(null);
  const [importOpen, setImportOpen] = React.useState(false);
  const [exportOpen, setExportOpen] = React.useState(false);
  const [copyOpen, setCopyOpen] = React.useState(false);
  const [syncOpen, setSyncOpen] = React.useState(false);
  const [deleting, setDeleting] = React.useState<VariableView | null>(null);
  const [deletingBusy, setDeletingBusy] = React.useState(false);

  React.useEffect(() => {
    if (environments.length === 0) {
      if (selectedEnvId) setSelectedEnvId("");
      return;
    }
    if (!environments.some((item) => item.env.id === selectedEnvId)) {
      setSelectedEnvId(environments[0]!.env.id);
    }
  }, [environments, selectedEnvId]);

  const selected = environments.find((item) => item.env.id === selectedEnvId) ?? environments[0] ?? null;
  const activeEnvId = selected?.env.id ?? "";
  const env = selected?.env ?? null;

  React.useEffect(() => {
    setSearchInput("");
    setSearch("");
    setSecretFilter("");
    setPage(0);
    setRevealed({});
    setRevealBusyId(null);
    setFormState({ open: false, mode: "create" });
    setRotating(null);
    setHistoryVariable(null);
    setImportOpen(false);
    setExportOpen(false);
    setCopyOpen(false);
    setSyncOpen(false);
    setDeleting(null);
  }, [activeEnvId]);

  React.useEffect(() => {
    const timer = window.setTimeout(() => {
      setSearch(searchInput.trim());
      setPage(0);
    }, 300);
    return () => window.clearTimeout(timer);
  }, [searchInput]);

  // Revealed secrets automatically re-mask after 60 seconds.
  React.useEffect(() => {
    const ids = Object.keys(revealed);
    if (ids.length === 0) return;
    const interval = window.setInterval(() => {
      setRevealed((current) => {
        const now = Date.now();
        const next: Record<string, RevealedValue> = {};
        let changed = false;
        for (const [id, entry] of Object.entries(current)) {
          if (entry.expiresAt > now) next[id] = entry;
          else changed = true;
        }
        return changed ? next : current;
      });
    }, 1000);
    return () => window.clearInterval(interval);
  }, [revealed]);

  const queryString = React.useMemo(() => {
    const qs = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE), sort: "key", order: "asc" });
    if (search) qs.set("search", search);
    if (secretFilter) qs.set("secret", secretFilter);
    return qs.toString();
  }, [page, search, secretFilter]);

  const variablesQuery = useQuery<VariablePage>({
    queryKey: ["variables", activeEnvId, "workspace", queryString],
    queryFn: () => apiFetch<VariablePage>(`/environments/${activeEnvId}/variables?${queryString}`),
    enabled: !!activeEnvId,
    placeholderData: (previous) => previous,
  });

  const items = variablesQuery.data?.items ?? [];
  const hasActiveFilters = !!search || !!secretFilter;
  const canWrite = env?.canWrite ?? false;
  const canReveal = env?.canReveal ?? false;
  const otherTargets = selected
    ? environments
        .filter((item) => item.projectId === selected.projectId && item.env.id !== activeEnvId)
        .map((item) => ({ id: item.env.id, name: item.env.name, canWrite: item.env.canWrite }))
    : [];
  const canCopy = !!selected && otherTargets.some((t) => t.canWrite) && (selected.env.canReveal || selected.env.secretCount === 0) && selected.projectStatus !== "ARCHIVED";

  const projectGroups: Array<{ projectId: string; projectName: string; items: WorkspaceEnvironment[] }> = [];
  for (const item of environments) {
    let group = projectGroups.find((entry) => entry.projectId === item.projectId);
    if (!group) {
      group = { projectId: item.projectId, projectName: item.projectName, items: [] };
      projectGroups.push(group);
    }
    group.items.push(item);
  }

  const projectsLoading = projectsQuery.isLoading;
  const detailsLoading = projectQueries.some((query) => query.isLoading);
  const loading = projectsLoading || detailsLoading;
  const refreshing = projectsQuery.isFetching || projectQueries.some((query) => query.isFetching) || variablesQuery.isFetching;
  const failedDetail = projectQueries.find((query) => query.isError)?.error;

  function refresh() {
    void queryClient.invalidateQueries({ queryKey: ["projects"] });
    void queryClient.invalidateQueries({ queryKey: ["project"] });
    void queryClient.invalidateQueries({ queryKey: ["variables"] });
  }

  async function invalidateAll(variableId?: string) {
    if (!activeEnvId) return;
    const keys: Array<Promise<unknown>> = [
      queryClient.invalidateQueries({ queryKey: ["variables", activeEnvId] }),
      queryClient.invalidateQueries({ queryKey: ["environment", activeEnvId] }),
      queryClient.invalidateQueries({ queryKey: ["versions", activeEnvId] }),
      queryClient.invalidateQueries({ queryKey: ["version-detail", activeEnvId] }),
      queryClient.invalidateQueries({ queryKey: ["project"] }),
      queryClient.invalidateQueries({ queryKey: ["projects"] }),
      queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      queryClient.invalidateQueries({ queryKey: ["compare"] }),
      queryClient.invalidateQueries({ queryKey: ["project-activity"] }),
      queryClient.invalidateQueries({ queryKey: ["access-overview"] }),
    ];
    if (variableId) {
      keys.push(queryClient.invalidateQueries({ queryKey: ["variable-history", activeEnvId, variableId] }));
    }
    await Promise.all(keys);
  }

  async function toggleReveal(variable: VariableView) {
    if (!activeEnvId) return;
    if (revealed[variable.id]) {
      setRevealed((prev) => {
        const next = { ...prev };
        delete next[variable.id];
        return next;
      });
      return;
    }
    setRevealBusyId(variable.id);
    try {
      const result = await apiFetch<{ id: string; key: string; value: string; revealedAt: string }>(
        `/environments/${activeEnvId}/variables/${variable.id}/reveal`,
        { method: "POST" },
      );
      setRevealed((prev) => ({ ...prev, [variable.id]: { value: result.value, expiresAt: Date.now() + REVEAL_DURATION_MS } }));
      toast.info("Secret revealed for 60 seconds", { description: "This reveal was recorded in the audit log and admins were notified." });
      queryClient.invalidateQueries({ queryKey: ["notifications-unread"] });
      queryClient.invalidateQueries({ queryKey: ["project-activity"] });
    } catch (error) {
      if (error instanceof ApiError && error.code === "SECRET_REVEAL_FORBIDDEN") {
        toast.error("You don't have permission to reveal secrets in this environment");
      } else {
        toast.error(errorMessage(error));
      }
    } finally {
      setRevealBusyId(null);
    }
  }

  async function deleteOne() {
    if (!deleting || !activeEnvId) return;
    setDeletingBusy(true);
    const target = deleting;
    try {
      await apiFetch<void>(`/environments/${activeEnvId}/variables/${target.id}`, { method: "DELETE" });
      setRevealed((prev) => {
        const next = { ...prev };
        delete next[target.id];
        return next;
      });
      await invalidateAll(target.id);
      toast.success(`${target.key} deleted. A new version was recorded.`);
      setDeleting(null);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setDeletingBusy(false);
    }
  }

  function clearRevealed(id: string) {
    setRevealed((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
  }

  function renderVariableInfo(variable: VariableView) {
    const expiringSoon = !!variable.expiresAt && new Date(variable.expiresAt).getTime() - Date.now() < 14 * 86_400_000;
    const expired = !!variable.expiresAt && new Date(variable.expiresAt).getTime() <= Date.now();
    return (
      <>
        <div className="flex items-center gap-1.5">
          <span className="truncate font-mono text-[12.5px] font-medium">{variable.key}</span>
          {variable.isSecret ? <Lock className="h-3 w-3 shrink-0 text-primary" aria-label="Secret" /> : null}
        </div>
        {variable.description ? <p className="mt-0.5 truncate text-[11px] text-muted-foreground" title={variable.description}>{variable.description}</p> : null}
        <div className="mt-1.5 flex flex-wrap items-center gap-1.5">
          <Badge variant={variable.isSecret ? "warning" : "neutral"}>{variable.isSecret ? "Secret" : "Config"}</Badge>
          <ValueTypeBadge type={variable.valueType} />
          {variable.tags.slice(0, 2).map((tag) => (
            <span key={tag} className="rounded border bg-background px-1.5 py-px text-[10px] text-muted-foreground">{tag}</span>
          ))}
          {variable.tags.length > 2 ? <span className="text-[10px] text-muted-foreground">+{variable.tags.length - 2}</span> : null}
          {variable.expiresAt ? (
            <span className={cn("inline-flex items-center gap-1 rounded px-1.5 py-px text-[10px]", expired ? "bg-destructive/10 text-destructive" : expiringSoon ? "bg-warning/15 text-warning" : "text-muted-foreground")}>
              <Clock className="h-2.5 w-2.5" /> {expired ? "Rotation overdue" : `Rotate by ${formatDate(variable.expiresAt, false)}`}
            </span>
          ) : null}
        </div>
      </>
    );
  }

  function renderVariableValue(variable: VariableView) {
    const revealedEntry = revealed[variable.id];
    const isRevealed = !!revealedEntry;
    if (!variable.isSecret) {
      return (
        <code className="block max-w-[280px] truncate font-mono text-[12px] text-muted-foreground" title={(variable.value ?? "").length > 60 ? (variable.value ?? "") : undefined}>
          {variable.value === "" ? <span className="text-muted-foreground/60">(empty)</span> : (variable.value ?? "")}
        </code>
      );
    }
    if (isRevealed && revealedEntry) {
      return (
        <>
          <div className="flex items-start gap-1.5">
            <code className="max-w-[240px] break-all rounded bg-warning/10 px-1.5 py-0.5 font-mono text-[12px] text-foreground">{revealedEntry.value || "(empty)"}</code>
            <CopyButton value={revealedEntry.value} toastLabel="Secret copied — clipboard is sensitive" />
          </div>
          <button type="button" onClick={() => void toggleReveal(variable)} className="mt-1 inline-flex items-center gap-1 text-[10px] text-muted-foreground hover:text-foreground">
            <EyeOff className="h-3 w-3" /> Hide now (auto-hides in 60s)
          </button>
        </>
      );
    }
    return (
      <button
        type="button"
        onClick={() => void toggleReveal(variable)}
        disabled={!canReveal || revealBusyId === variable.id}
        className="group inline-flex items-center gap-2 rounded px-1 py-0.5 text-left font-mono text-[12px] text-muted-foreground transition-colors hover:text-foreground disabled:cursor-not-allowed disabled:opacity-60"
        title={!canReveal ? "You don't have permission to reveal secrets in this environment" : "Reveal for 60 seconds (audited)"}
      >
        <span className="tracking-wider">{MASK}</span>
        {revealBusyId === variable.id ? <Spinner className="h-3 w-3" /> : canReveal ? <Eye className="h-3.5 w-3.5 text-muted-foreground group-hover:text-primary" /> : <Lock className="h-3 w-3" />}
      </button>
    );
  }

  function renderVariableActions(variable: VariableView) {
    const revealedEntry = revealed[variable.id];
    const isRevealed = !!revealedEntry;
    return (
      <>
        {variable.isSecret ? (
          <Button
            variant="ghost"
            size="sm"
            className="h-8 gap-1.5 px-2 text-xs"
            onClick={() => void toggleReveal(variable)}
            disabled={!canReveal || revealBusyId === variable.id}
            title={!canReveal ? "Reveal permission required" : undefined}
          >
            {isRevealed ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
            {isRevealed ? "Hide" : "Reveal"}
          </Button>
        ) : null}
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button variant="ghost" size="icon-sm" aria-label={`Actions for ${variable.key}`}>
              <MoreHorizontal />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-[190px]">
            <DropdownMenuItem
              disabled={!canWrite}
              onSelect={() => {
                clearRevealed(variable.id);
                setFormState({ open: true, mode: "edit", variable });
              }}
              className="cursor-pointer"
            >
              <Pencil /> Edit variable
            </DropdownMenuItem>
            {variable.isSecret ? (
              <DropdownMenuItem
                disabled={!canWrite}
                onSelect={() => {
                  clearRevealed(variable.id);
                  setRotating(variable);
                }}
                className="cursor-pointer"
              >
                <RotateCw /> Rotate secret
              </DropdownMenuItem>
            ) : null}
            <DropdownMenuItem onSelect={() => setHistoryVariable(variable)} className="cursor-pointer">
              <History /> View history
            </DropdownMenuItem>
            {!variable.isSecret || isRevealed ? (
              <DropdownMenuItem
                onSelect={() => {
                  const copyValue = variable.isSecret ? (revealedEntry?.value ?? "") : (variable.value ?? "");
                  void copyToClipboard(copyValue).then((ok) => {
                    if (ok) toast.success("Copied to clipboard");
                    else toast.error("Could not copy to clipboard");
                  });
                }}
                className="cursor-pointer"
              >
                <Copy /> Copy value
              </DropdownMenuItem>
            ) : null}
            <DropdownMenuSeparator />
            <DropdownMenuItem
              destructive
              disabled={!canWrite}
              onSelect={() => setDeleting(variable)}
              className="cursor-pointer"
            >
              <Trash2 /> Delete variable
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </>
    );
  }

  // ------------------------------------------------------------- render

  return (
    <div>
      <header className="relative mb-5 overflow-hidden rounded-2xl border border-border/80 bg-card/80 shadow-[0_1px_0_0_hsl(var(--foreground)/0.04)_inset,0_28px_70px_-52px_rgb(0_0_0/0.9)] backdrop-blur">
        <div aria-hidden className="pointer-events-none absolute inset-0">
          <div className="absolute -right-16 -top-28 h-72 w-72 rounded-full bg-primary/[0.16] blur-3xl" />
          <div className="absolute -bottom-28 left-1/3 h-56 w-56 rounded-full bg-primary/[0.07] blur-3xl" />
          <div className="absolute inset-0 opacity-40 [background-image:linear-gradient(to_right,hsl(var(--border)/0.45)_1px,transparent_1px),linear-gradient(to_bottom,hsl(var(--border)/0.45)_1px,transparent_1px)] [background-size:34px_34px] [mask-image:radial-gradient(ellipse_65%_90%_at_82%_0%,black,transparent_76%)]" />
          <div className="absolute inset-x-0 top-0 h-px bg-gradient-to-r from-transparent via-primary/55 to-transparent" />
        </div>
        <div className="relative flex flex-col gap-4 p-5 sm:p-6 lg:flex-row lg:items-center lg:justify-between">
          <div className="flex min-w-0 items-start gap-3.5">
            <span className="relative flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-primary/30 bg-gradient-to-br from-primary/25 via-primary/10 to-transparent text-primary shadow-[inset_0_1px_0_0_hsl(var(--foreground)/0.1),0_12px_28px_-16px_hsl(var(--primary)/0.75)]">
              <KeyRound className="h-[21px] w-[21px]" />
            </span>
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2.5">
                <h1 className="text-balance text-[24px] font-semibold leading-tight tracking-[-0.035em] sm:text-[28px]">Secrets Overview</h1>
                {projectsQuery.data && projects.length > 0 ? (
                  <Badge variant="outline" className="gap-1.5">
                    {pluralize(projects.length, "project")}
                    {environments.length > 0 ? <><span className="text-muted-foreground/40">•</span>{pluralize(environments.length, "environment")}</> : null}
                  </Badge>
                ) : null}
              </div>
              <p className="mt-1.5 max-w-2xl text-[13px] leading-relaxed text-muted-foreground">
                One place to manage environment variables and secrets. Paste a <code className="rounded border border-border/70 bg-background/60 px-1 py-0.5 font-mono text-[11px] text-foreground/80">.env</code>, upload a file, compare environments, and sync local or CI copies with the Nexora CLI.
              </p>
            </div>
          </div>
          <div className="flex shrink-0 flex-wrap items-center gap-2">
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
          </div>
        </div>
      </header>

      {loading ? (
        <div className="grid gap-5 lg:grid-cols-[260px_minmax(0,1fr)]" aria-label="Loading secrets workspace">
          <Skeleton className="hidden h-80 rounded-2xl lg:block" />
          <div className="space-y-5">
            <Skeleton className="h-56 rounded-2xl" />
            <Skeleton className="h-[420px] rounded-2xl" />
          </div>
        </div>
      ) : projectsQuery.isError ? (
        <div className="rounded-2xl border border-border/80 bg-card">
          <ErrorState className="border-0 bg-transparent" title="Secrets overview unavailable" message={errorMessage(projectsQuery.error)} onRetry={() => void projectsQuery.refetch()} />
        </div>
      ) : projects.length === 0 ? (
        <div className="relative overflow-hidden rounded-2xl border border-border/80 bg-card">
          <div aria-hidden className="pointer-events-none absolute -right-16 -top-24 h-52 w-52 rounded-full bg-primary/[0.08] blur-3xl" />
          <EmptyState
            className="relative border-0 bg-transparent py-14"
            icon={<FolderKanban className="h-4 w-4" />}
            title="Create your first project"
            description="Projects group environments and variables. Create a project, add an environment, then paste a .env or upload a file to get started."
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
        </div>
      ) : environments.length === 0 ? (
        failedDetail ? (
          <ErrorState className="rounded-2xl border-border/80 bg-card" title="Could not load environments" message={errorMessage(failedDetail)} onRetry={refresh} />
        ) : (
          <div className="relative overflow-hidden rounded-2xl border border-border/80 bg-card">
            <EmptyState
              className="relative border-0 bg-transparent py-14"
              icon={<KeyRound className="h-4 w-4" />}
              title="No environments yet"
              description="Create an environment in one of your projects, then come back here to add, paste, or upload secrets."
              action={
                <Button asChild size="sm" variant="outline">
                  <Link href="/app/projects"><FolderKanban /> Open projects</Link>
                </Button>
              }
            />
          </div>
        )
      ) : selected && env ? (
        <>
          <div className="mb-4 xl:hidden">
            <label htmlFor="workspace-env-picker" className="mb-1.5 block text-[11px] font-medium text-muted-foreground">Environment</label>
            <Select
              id="workspace-env-picker"
              value={activeEnvId}
              onChange={(event) => setSelectedEnvId(event.target.value)}
              options={environments.map((item) => ({ value: item.env.id, label: `${item.projectName} · ${item.env.name}` }))}
            />
          </div>

          <div className="grid gap-5 xl:grid-cols-[260px_minmax(0,1fr)]">
            <aside className="hidden xl:block">
              <div className="sticky top-6 rounded-2xl border border-border/80 bg-card p-3 shadow-[0_1px_0_0_hsl(var(--foreground)/0.035)_inset,0_22px_54px_-46px_rgb(0_0_0/0.8)]">
                <div className="flex items-center justify-between px-2 pb-2 pt-1">
                  <div>
                    <div className="text-[13px] font-semibold tracking-[-0.01em]">Environments</div>
                    <div className="mt-0.5 text-[11px] text-muted-foreground">{pluralize(environments.length, "environment")}</div>
                  </div>
                  <Badge variant="outline" className="text-[10px]">{pluralize(projects.length, "project")}</Badge>
                </div>

                {projectGroups.map((group) => (
                  <div key={group.projectId} className="mt-2 first:mt-0">
                    <div className="flex items-center gap-1.5 px-2 py-1.5 text-[10.5px] font-medium text-muted-foreground">
                      <FolderKanban className="h-3 w-3 shrink-0" />
                      <span className="truncate" title={group.projectName}>{group.projectName}</span>
                    </div>
                    <div className="space-y-1">
                      {group.items.map((item) => {
                        const active = item.env.id === activeEnvId;
                        return (
                          <button
                            key={item.env.id}
                            type="button"
                            onClick={() => setSelectedEnvId(item.env.id)}
                            aria-current={active ? "true" : undefined}
                            className={cn(
                              "group relative flex w-full items-center gap-2.5 rounded-xl border px-2.5 py-2.5 text-left transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                              active
                                ? "border-primary/30 bg-gradient-to-r from-primary/[0.15] via-primary/[0.05] to-transparent shadow-[0_12px_26px_-20px_hsl(var(--primary)/0.75)]"
                                : "border-transparent hover:border-border/70 hover:bg-accent/40",
                            )}
                          >
                            <span
                              className={cn(
                                "flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border transition-colors",
                                active
                                  ? "border-primary/30 bg-primary/10 text-primary"
                                  : "border-border/70 bg-muted/30 text-muted-foreground group-hover:text-foreground",
                              )}
                            >
                              <EnvironmentTypeIcon type={item.env.type} className="h-3.5 w-3.5" />
                            </span>
                            <span className="min-w-0 flex-1">
                              <span className="block truncate text-[12.5px] font-medium">{item.env.name}</span>
                              <span className="mt-0.5 flex items-center gap-1.5 text-[10.5px] text-muted-foreground">
                                <span>v{item.env.version}</span>
                                <span className="text-muted-foreground/40">•</span>
                                <span>{item.env.variableCount} var{item.env.variableCount === 1 ? "" : "s"}</span>
                              </span>
                            </span>
                            {item.env.accessMode === "RESTRICTED" ? <Lock className="h-3 w-3 shrink-0 text-warning/80" aria-label="Restricted access" /> : null}
                            {active ? <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-primary shadow-[0_0_8px_hsl(var(--primary)/0.85)]" /> : null}
                          </button>
                        );
                      })}
                    </div>
                  </div>
                ))}

                <div className="mt-3 border-t border-border/60 pt-2">
                  <Link
                    href="/app/projects"
                    className="flex items-center justify-between rounded-lg px-2.5 py-2 text-[11.5px] font-medium text-muted-foreground transition-colors hover:bg-accent/40 hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                  >
                    Manage projects <ArrowUpRight className="h-3 w-3" />
                  </Link>
                </div>
              </div>
            </aside>

            <div className="min-w-0 space-y-5">
              {/* Environment workspace header */}
              <section className="relative overflow-hidden rounded-2xl border border-border/80 bg-card shadow-[0_1px_0_0_hsl(var(--foreground)/0.035)_inset,0_22px_54px_-46px_rgb(0_0_0/0.8)]">
                <div aria-hidden className="pointer-events-none absolute -right-12 -top-20 h-52 w-52 rounded-full bg-primary/[0.1] blur-3xl" />
                <div className="relative p-5">
                  <div className="flex flex-col gap-4 xl:flex-row xl:items-start xl:justify-between">
                    <div className="flex min-w-0 items-start gap-3.5">
                      <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-primary/30 bg-gradient-to-br from-primary/25 via-primary/10 to-transparent text-primary shadow-[inset_0_1px_0_0_hsl(var(--foreground)/0.1),0_12px_28px_-16px_hsl(var(--primary)/0.75)]">
                        <EnvironmentTypeIcon type={env.type} className="h-5 w-5" />
                      </span>
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <h2 className="text-balance text-[22px] font-semibold leading-tight tracking-[-0.03em] sm:text-[24px]">{env.name}</h2>
                          <AccessModeBadge mode={env.accessMode} />
                          <RevealPolicyBadge policy={env.revealPolicy} />
                        </div>
                        <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-[11.5px] text-muted-foreground">
                          <span className="font-medium text-foreground/80">{selected.projectName}</span>
                          <span className="text-muted-foreground/40">•</span>
                          <span className="font-mono text-[10.5px]">{env.slug}</span>
                          <span className="text-muted-foreground/40">•</span>
                          <span>Version {env.version}</span>
                        </div>
                        <p className="mt-2 max-w-xl text-xs leading-relaxed text-muted-foreground">{env.description || "No description provided for this environment."}</p>
                        <div className="mt-3 flex flex-wrap items-center gap-2 text-[10.5px] text-muted-foreground">
                          <span className="inline-flex items-center gap-1.5 rounded-full border border-border/70 bg-background/50 px-2.5 py-1">
                            <Layers className="h-3 w-3 text-primary/80" /> {pluralize(env.variableCount, "variable")}
                          </span>
                          <span className="inline-flex items-center gap-1.5 rounded-full border border-border/70 bg-background/50 px-2.5 py-1">
                            <Lock className="h-3 w-3 text-primary/80" /> {pluralize(env.secretCount, "secret")}
                          </span>
                          <span className="inline-flex items-center gap-1.5 rounded-full border border-border/70 bg-background/50 px-2.5 py-1">
                            <Clock className="h-3 w-3 text-primary/80" /> {env.lastSyncedAt ? `Synced ${formatRelative(env.lastSyncedAt)}` : "Not synced yet"}
                          </span>
                        </div>
                      </div>
                    </div>
                    <div className="flex shrink-0 flex-wrap items-center gap-2">
                      <Button
                        size="sm"
                        onClick={() => setFormState({ open: true, mode: "create" })}
                        disabled={!canWrite}
                        title={!canWrite ? "You need write access to add variables" : undefined}
                      >
                        <Plus /> Add variable
                      </Button>
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => setImportOpen(true)}
                        disabled={!canWrite}
                        title={!canWrite ? "You need write access to import variables" : undefined}
                      >
                        <FileUp /> Paste .env / Upload file
                      </Button>
                    </div>
                  </div>

                  <div className="mt-5 flex flex-wrap items-center gap-2 border-t border-border/60 pt-4">
                    <Button
                      size="sm"
                      variant="outline"
                      className="border-primary/30 bg-primary/[0.06] hover:bg-primary/10"
                      onClick={() => setSyncOpen(true)}
                    >
                      <Terminal /> Sync with CLI
                    </Button>
                    <Button asChild size="sm" variant="outline">
                      <Link href={`/app/projects/${selected.projectId}/compare?base=${env.id}`}><GitCompareArrows /> Compare</Link>
                    </Button>
                    <Button size="sm" variant="outline" onClick={() => setExportOpen(true)}>
                      <Download /> Export
                    </Button>
                    <Button asChild size="sm" variant="outline">
                      <Link href={`/app/projects/${selected.projectId}/history`}><History /> History</Link>
                    </Button>
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => setCopyOpen(true)}
                      disabled={!canCopy}
                      title={!canCopy ? (env.secretCount > 0 && !env.canReveal ? "Copying secrets requires reveal access in this environment" : "You need write access to another environment") : "Copy variables to another environment"}
                    >
                      <Copy /> Copy to…
                    </Button>
                    <Button asChild size="sm" variant="ghost" className="ml-auto text-muted-foreground">
                      <Link href={`/app/projects/${selected.projectId}/environments/${env.id}`}>Open full environment <ArrowUpRight /></Link>
                    </Button>
                  </div>
                </div>
              </section>

              {/* Variables workspace */}
              <section className="overflow-hidden rounded-2xl border border-border/80 bg-card shadow-[0_1px_0_0_hsl(var(--foreground)/0.035)_inset,0_22px_54px_-46px_rgb(0_0_0/0.8)]">
                <div className="flex flex-col gap-3 border-b border-border/60 bg-muted/[0.16] px-5 py-4 xl:flex-row xl:items-center xl:justify-between">
                  <div className="flex items-center gap-3">
                    <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl border border-primary/25 bg-primary/10 text-primary">
                      <KeyRound className="h-4 w-4" />
                    </span>
                    <div>
                      <h2 className="text-[15px] font-semibold leading-tight tracking-[-0.015em]">Variables</h2>
                      <p className="mt-0.5 text-xs text-muted-foreground">
                        {pluralize(env.variableCount, "variable")} · {pluralize(env.secretCount, "secret")} in {env.name}
                      </p>
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <div className="relative w-full sm:w-56">
                      <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
                      <Input
                        value={searchInput}
                        onChange={(event) => setSearchInput(event.target.value)}
                        placeholder="Search variables…"
                        aria-label="Search variables"
                        className="h-8 pl-8 text-xs"
                      />
                    </div>
                    <Select
                      id="workspace-secret-filter"
                      aria-label="Filter by classification"
                      value={secretFilter}
                      onChange={(event) => { setSecretFilter(event.target.value as "" | "true" | "false"); setPage(0); }}
                      className="h-8 w-[136px] text-xs"
                      options={[
                        { value: "", label: "All variables" },
                        { value: "true", label: "Secrets only" },
                        { value: "false", label: "Config only" },
                      ]}
                    />
                    <Button variant="ghost" size="icon-sm" onClick={() => void variablesQuery.refetch()} disabled={variablesQuery.isFetching} aria-label="Refresh variables">
                      <RefreshCw className={variablesQuery.isFetching ? "animate-spin" : ""} />
                    </Button>
                  </div>
                </div>

                {variablesQuery.isLoading ? (
                  <div className="space-y-3.5 p-5" aria-label="Loading variables">
                    {Array.from({ length: 6 }).map((_, index) => (
                      <div key={index} className="flex items-center gap-4">
                        <Skeleton className="h-3 w-44" />
                        <Skeleton className="h-3 flex-1" />
                        <Skeleton className="hidden h-3 w-24 sm:block" />
                      </div>
                    ))}
                  </div>
                ) : variablesQuery.isError ? (
                  <ErrorState
                    className="border-0 bg-transparent"
                    title="Could not load variables"
                    message={errorMessage(variablesQuery.error)}
                    onRetry={() => void variablesQuery.refetch()}
                  />
                ) : items.length === 0 ? (
                  hasActiveFilters ? (
                    <EmptyState
                      className="border-0 bg-transparent"
                      icon={<Search className="h-5 w-5" />}
                      title="No variables match your filters"
                      description="Try a different search term or classification."
                      action={
                        <Button variant="outline" size="sm" onClick={() => { setSearchInput(""); setSearch(""); setSecretFilter(""); setPage(0); }}>
                          Clear filters
                        </Button>
                      }
                    />
                  ) : (
                    <div className="p-5">
                      <div className="relative overflow-hidden rounded-xl border border-dashed border-border/80 bg-gradient-to-br from-muted/25 via-background/20 to-transparent p-6 text-center sm:p-9">
                        <div aria-hidden className="pointer-events-none absolute -right-10 -top-16 h-40 w-40 rounded-full bg-primary/[0.07] blur-2xl" />
                        <div className="relative">
                          <div className="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl border border-primary/25 bg-gradient-to-br from-primary/20 via-primary/[0.06] to-transparent text-primary shadow-[0_12px_26px_-18px_hsl(var(--primary)/0.7)]">
                            <Upload className="h-6 w-6" />
                          </div>
                          <h3 className="text-[15px] font-semibold">Start by pasting a .env or uploading a file</h3>
                          <p className="mx-auto mt-1.5 max-w-md text-xs leading-relaxed text-muted-foreground">
                            Import a .env, JSON, or YAML file into {env.name}, or add variables one by one. Every import creates a new version you can roll back to later.
                          </p>
                          {canWrite ? (
                            <div className="mt-5 flex flex-wrap justify-center gap-2">
                              <Button size="sm" onClick={() => setImportOpen(true)}><FileUp /> Paste .env / Upload file</Button>
                              <Button size="sm" variant="outline" onClick={() => setFormState({ open: true, mode: "create" })}><Plus /> Add variable</Button>
                              <Button size="sm" variant="ghost" onClick={() => setSyncOpen(true)}><Terminal /> Sync with CLI</Button>
                            </div>
                          ) : (
                            <p className="mx-auto mt-4 max-w-sm rounded-lg border border-border/70 bg-background/50 px-3 py-2 text-[11px] text-muted-foreground">
                              You have read-only access to this environment. A developer or project admin can add variables or import files.
                            </p>
                          )}
                        </div>
                      </div>
                    </div>
                  )
                ) : (
                  <>
                    <div className="divide-y divide-border/60 md:hidden">
                      {items.map((variable) => (
                        <div key={variable.id} className="space-y-3 p-4 transition-colors hover:bg-accent/20">
                          <div className="flex items-start justify-between gap-3">
                            <div className="min-w-0">{renderVariableInfo(variable)}</div>
                            <div className="flex shrink-0 items-center gap-0.5">{renderVariableActions(variable)}</div>
                          </div>
                          <div className="rounded-lg border border-border/60 bg-background/40 px-3 py-2.5">{renderVariableValue(variable)}</div>
                          <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-muted-foreground">
                            <span>Updated {formatRelative(variable.updatedAt)}</span>
                            <span>{variable.updatedBy?.name ?? "Unknown"}</span>
                          </div>
                        </div>
                      ))}
                    </div>
                    <div className="hidden overflow-x-auto md:block">
                      <table className="w-full min-w-[640px] text-sm">
                        <thead>
                          <tr className="border-b border-border/60 bg-muted/20 text-left text-[11px] text-muted-foreground">
                            <th className="px-5 py-2.5 font-medium">Variable</th>
                            <th className="px-3 py-2.5 font-medium">Value</th>
                            <th className="px-3 py-2.5 font-medium">Updated</th>
                            <th className="px-5 py-2.5 text-right font-medium">Actions</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-border/60">
                          {items.map((variable) => (
                            <tr key={variable.id} className="align-middle transition-colors hover:bg-accent/30">
                              <td className="max-w-[280px] px-5 py-3.5">{renderVariableInfo(variable)}</td>
                              <td className="max-w-[300px] px-3 py-3.5">{renderVariableValue(variable)}</td>
                              <td className="whitespace-nowrap px-3 py-3.5">
                                <div className="text-xs text-foreground/90">{formatRelative(variable.updatedAt)}</div>
                                <div className="mt-0.5 text-[11px] text-muted-foreground">{variable.updatedBy?.name ?? "Unknown"}</div>
                              </td>
                              <td className="px-5 py-3.5">
                                <div className="flex items-center justify-end gap-1">{renderVariableActions(variable)}</div>
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                    {variablesQuery.data && variablesQuery.data.total > 0 ? (
                      <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border/60 px-5 py-3 text-[11px] text-muted-foreground">
                        <span>
                          Showing {items.length} of {variablesQuery.data.total} variables{hasActiveFilters ? " (filtered)" : ""}
                        </span>
                        {variablesQuery.data.totalPages > 1 ? (
                          <div className="flex items-center gap-2">
                            <Button variant="outline" size="sm" className="h-7" disabled={page === 0} onClick={() => setPage((p) => Math.max(0, p - 1))}>Previous</Button>
                            <span>Page {variablesQuery.data.page + 1} of {variablesQuery.data.totalPages}</span>
                            <Button variant="outline" size="sm" className="h-7" disabled={page + 1 >= variablesQuery.data.totalPages} onClick={() => setPage((p) => p + 1)}>Next</Button>
                          </div>
                        ) : null}
                      </div>
                    ) : null}
                  </>
                )}
              </section>

              <p className="flex items-start gap-1.5 px-1 text-[11px] leading-relaxed text-muted-foreground">
                <Lock className="mt-0.5 h-3 w-3 shrink-0" />
                Secret values are encrypted with AES-256-GCM at rest and never included in list, history, notification, or audit responses. Reveals are permissioned, audited, and auto-hidden after 60 seconds.
              </p>
            </div>
          </div>

          <VariableFormDialog
            mode={formState.mode}
            environmentId={activeEnvId}
            variable={formState.variable}
            open={formState.open}
            onOpenChange={(open) => setFormState((prev) => ({ ...prev, open }))}
          />
          <RotateSecretDialog environmentId={activeEnvId} variable={rotating} onOpenChange={(open) => !open && setRotating(null)} />
          <VariableHistoryDialog environmentId={activeEnvId} variable={historyVariable} onOpenChange={(open) => !open && setHistoryVariable(null)} />
          <ImportVariablesDialog environmentId={activeEnvId} environmentName={env.name} open={importOpen} onOpenChange={setImportOpen} />
          <ExportVariablesDialog environmentId={activeEnvId} environmentName={env.name} canReveal={env.canReveal} open={exportOpen} onOpenChange={setExportOpen} />
          <CopyVariablesDialog
            open={copyOpen}
            onOpenChange={setCopyOpen}
            source={{ id: env.id, name: env.name, secretCount: env.secretCount, canReveal: env.canReveal }}
            targets={otherTargets}
          />
          <SyncEnvironmentDialog
            open={syncOpen}
            onOpenChange={setSyncOpen}
            projectId={selected.projectId}
            projectName={selected.projectName}
            projectSlug={selected.projectSlug}
            environmentId={env.id}
            environmentName={env.name}
            environmentSlug={env.slug}
          />

          <AlertDialog open={!!deleting} onOpenChange={(open) => !open && setDeleting(null)}>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>Delete {deleting?.key}?</AlertDialogTitle>
                <AlertDialogDescription>
                  {deleting?.isSecret ? "This permanently removes the encrypted secret and its value. " : "This permanently removes the variable. "}
                  A new version is created without it, so developers who already pulled the current version keep their local copy until they pull again.
                </AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>Cancel</AlertDialogCancel>
                <AlertDialogAction
                  destructive
                  disabled={deletingBusy}
                  onClick={(event) => { event.preventDefault(); void deleteOne(); }}
                >
                  {deletingBusy ? <Spinner className="text-destructive-foreground" /> : <Trash2 className="h-4 w-4" />} Delete variable
                </AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
        </>
      ) : null}
    </div>
  );
}
