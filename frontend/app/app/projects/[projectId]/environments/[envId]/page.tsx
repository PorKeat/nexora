"use client";

import * as React from "react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowLeft,
  Check,
  Clock,
  Copy,
  Download,
  Eye,
  EyeOff,
  FileUp,
  GitCompareArrows,
  History,
  KeyRound,
  Lock,
  MoreHorizontal,
  Pencil,
  Plus,
  RefreshCw,
  RotateCw,
  Search,
  Settings2,
  Trash2,
  TriangleAlert,
  Upload,
  X,
} from "lucide-react";
import { toast } from "sonner";
import { useProject } from "@/features/projects/project-context";
import { EnvironmentAccessDialog } from "@/features/environments/environment-access-dialog";
import { VariableFormDialog } from "@/features/environments/variable-form-dialog";
import { RotateSecretDialog } from "@/features/environments/rotate-secret-dialog";
import { VariableHistoryDialog } from "@/features/environments/variable-history-dialog";
import { ImportVariablesDialog } from "@/features/environments/import-variables-dialog";
import { ExportVariablesDialog } from "@/features/environments/export-variables-dialog";
import { CopyVariablesDialog } from "@/features/environments/copy-variables-dialog";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/select";
import { Checkbox } from "@/components/ui/switch";
import { CopyButton } from "@/components/ui/copy-button";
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
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { EmptyState, ErrorState, PageLoader, Skeleton, Spinner } from "@/components/ui/feedback";
import { AccessModeBadge, EnvironmentTypeBadge, RevealPolicyBadge, ValueTypeBadge } from "@/components/domain";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { cn, copyToClipboard, formatDate, formatRelative, pluralize } from "@/lib/utils";
import type { EnvironmentDetail, VariablePage, VariableView } from "@/types/api";

interface RevealedValue {
  value: string;
  expiresAt: number;
}

const REVEAL_DURATION_MS = 60_000;
const PAGE_SIZE = 50;

export default function EnvironmentVariablesPage() {
  const params = useParams<{ projectId: string; envId: string }>();
  const projectId = params.projectId;
  const envId = params.envId;
  const { project } = useProject();
  const queryClient = useQueryClient();

  const [searchInput, setSearchInput] = React.useState("");
  const [search, setSearch] = React.useState("");
  const [secretFilter, setSecretFilter] = React.useState<"" | "true" | "false">("");
  const [typeFilter, setTypeFilter] = React.useState("");
  const [sort, setSort] = React.useState<"key" | "updatedAt" | "createdAt">("key");
  const [order, setOrder] = React.useState<"asc" | "desc">("asc");
  const [page, setPage] = React.useState(0);
  const [selected, setSelected] = React.useState<Set<string>>(new Set());
  const [revealed, setRevealed] = React.useState<Record<string, RevealedValue>>({});
  const [revealBusyId, setRevealBusyId] = React.useState<string | null>(null);

  const [formState, setFormState] = React.useState<{ open: boolean; mode: "create" | "edit"; variable?: VariableView; baseVersion?: number }>({ open: false, mode: "create" });
  const [rotating, setRotating] = React.useState<{ variable: VariableView; baseVersion: number } | null>(null);
  const [historyVariable, setHistoryVariable] = React.useState<VariableView | null>(null);
  const [importOpen, setImportOpen] = React.useState(false);
  const [importBaseVersion, setImportBaseVersion] = React.useState<number | undefined>(undefined);
  const [exportOpen, setExportOpen] = React.useState(false);
  const [accessOpen, setAccessOpen] = React.useState(false);
  const [copyOpen, setCopyOpen] = React.useState(false);
  const [deleting, setDeleting] = React.useState<{ variable: VariableView; baseVersion: number } | null>(null);
  const [bulkDeleteOpen, setBulkDeleteOpen] = React.useState(false);
  const [deletingBusy, setDeletingBusy] = React.useState(false);

  React.useEffect(() => {
    setSearchInput("");
    setSearch("");
    setSecretFilter("");
    setTypeFilter("");
    setSort("key");
    setOrder("asc");
    setPage(0);
    setSelected(new Set());
    setRevealed({});
  }, [envId]);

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

  const envQuery = useQuery<EnvironmentDetail>({
    queryKey: ["environment", envId],
    queryFn: () => apiFetch<EnvironmentDetail>(`/environments/${envId}`),
    retry: false,
  });
  const env = envQuery.data;

  const queryString = React.useMemo(() => {
    const qs = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE), sort, order });
    if (search) qs.set("search", search);
    if (secretFilter) qs.set("secret", secretFilter);
    if (typeFilter) qs.set("type", typeFilter);
    return qs.toString();
  }, [page, sort, order, search, secretFilter, typeFilter]);

  const variablesQuery = useQuery<VariablePage>({
    queryKey: ["variables", envId, queryString],
    queryFn: () => apiFetch<VariablePage>(`/environments/${envId}/variables?${queryString}`),
    enabled: !!env,
    placeholderData: (previous) => previous,
  });

  const items = variablesQuery.data?.items ?? [];
  const hasActiveFilters = !!search || !!secretFilter || !!typeFilter;
  const canWrite = env?.canWrite ?? false;
  const archived = env?.archived ?? false;
  const otherTargets = project.environments
    .filter((e) => e.id !== envId)
    .map((e) => ({ id: e.id, name: e.name, version: e.version, canWrite: e.canWrite, secretCount: e.secretCount, canReveal: e.canReveal }));
  const anyCopyTarget = otherTargets.some((t) => t.canWrite);
  const canCopy = !!env && anyCopyTarget && (env.canReveal || env.secretCount === 0) && !env.archived;
  const allSelected = items.length > 0 && items.every((item) => selected.has(item.id));
  const someSelected = items.some((item) => selected.has(item.id));
  const emptyEnvironment = !!variablesQuery.data && variablesQuery.data.total === 0 && !hasActiveFilters;

  function openImport() {
    setImportBaseVersion(envQuery.data?.version);
    setImportOpen(true);
  }

  function toggleSelect(id: string) {
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  function toggleSelectAll() {
    setSelected((prev) => {
      if (allSelected) {
        const next = new Set(prev);
        items.forEach((item) => next.delete(item.id));
        return next;
      }
      const next = new Set(prev);
      items.forEach((item) => next.add(item.id));
      return next;
    });
  }

  async function invalidateAll(variableId?: string) {
    const keys: Array<Promise<unknown>> = [
      queryClient.invalidateQueries({ queryKey: ["variables", envId] }),
      queryClient.invalidateQueries({ queryKey: ["environment", envId] }),
      queryClient.invalidateQueries({ queryKey: ["versions", envId] }),
      queryClient.invalidateQueries({ queryKey: ["version-detail", envId] }),
      queryClient.invalidateQueries({ queryKey: ["project"] }),
      queryClient.invalidateQueries({ queryKey: ["projects"] }),
      queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      queryClient.invalidateQueries({ queryKey: ["compare"] }),
      queryClient.invalidateQueries({ queryKey: ["project-activity"] }),
      queryClient.invalidateQueries({ queryKey: ["access-overview"] }),
    ];
    if (variableId) {
      keys.push(queryClient.invalidateQueries({ queryKey: ["variable-history", envId, variableId] }));
    }
    await Promise.all(keys);
  }

  async function toggleReveal(variable: VariableView) {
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
        `/environments/${envId}/variables/${variable.id}/reveal`,
        { method: "POST" },
      );
      setRevealed((prev) => ({ ...prev, [variable.id]: { value: result.value, expiresAt: Date.now() + REVEAL_DURATION_MS } }));
      toast.info("Secret revealed for 60 seconds", { description: "This reveal was recorded in the audit log and admins were notified." });
      queryClient.invalidateQueries({ queryKey: ["notifications-unread"] });
      queryClient.invalidateQueries({ queryKey: ["dashboard"] });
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
    if (!deleting) return;
    setDeletingBusy(true);
    const target = deleting.variable;
    const baseVersion = deleting.baseVersion;
    try {
      await apiFetch<void>(`/environments/${envId}/variables/${target.id}?baseVersion=${encodeURIComponent(String(baseVersion))}`, { method: "DELETE" });
      setRevealed((prev) => {
        const next = { ...prev };
        delete next[target.id];
        return next;
      });
      setSelected((prev) => {
        const next = new Set(prev);
        next.delete(target.id);
        return next;
      });
      await invalidateAll(target.id);
      toast.success(`${target.key} deleted. A new version was recorded.`);
      setDeleting(null);
    } catch (error) {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(errorMessage(error));
        await invalidateAll();
        setDeleting(null);
        return;
      }
      toast.error(errorMessage(error));
    } finally {
      setDeletingBusy(false);
    }
  }

  async function deleteSelected() {
    const ids = Array.from(selected);
    if (ids.length === 0) return;
    setDeletingBusy(true);
    let removed = 0;
    let failed = 0;
    for (const id of ids) {
      try {
        await apiFetch<void>(`/environments/${envId}/variables/${id}`, { method: "DELETE" });
        removed++;
      } catch {
        failed++;
      }
    }
    await invalidateAll();
    setSelected(new Set());
    setRevealed({});
    setDeletingBusy(false);
    setBulkDeleteOpen(false);
    if (failed === 0) toast.success(`${pluralize(removed, "variable")} deleted`);
    else if (removed > 0) toast.warning(`${removed} deleted, ${failed} failed`);
    else toast.error("Could not delete the selected variables");
  }

  if (envQuery.isLoading) return <PageLoader label="Loading environment" />;
  if (envQuery.isError || !env) {
    const notFound = envQuery.error instanceof ApiError && envQuery.error.status === 404;
    return (
      <div className="space-y-4">
        <ErrorState
          title={notFound ? "Environment not accessible" : "Could not load environment"}
          message={notFound ? "This environment doesn't exist or you don't have access. Restricted environments require an explicit grant from a project admin." : errorMessage(envQuery.error)}
          onRetry={notFound ? undefined : () => void envQuery.refetch()}
        />
        <div className="flex justify-center">
          <Button asChild variant="outline" size="sm"><Link href={`/app/projects/${projectId}`}><ArrowLeft /> Back to project</Link></Button>
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div>
        <div className="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2.5">
              <h1 className="text-[24px] font-semibold leading-tight tracking-[-0.02em] sm:text-[26px]">{env.name}</h1>
              <EnvironmentTypeBadge type={env.type} />
              <span className="rounded border bg-background px-1.5 py-0.5 font-mono text-[11px] font-medium text-muted-foreground">v{env.version}</span>
            </div>
            {env.description ? <p className="mt-1 max-w-2xl text-[13px] text-muted-foreground">{env.description}</p> : null}
            <div className="mt-2.5 flex flex-wrap items-center gap-x-2.5 gap-y-1.5 text-xs text-muted-foreground">
              <AccessModeBadge mode={env.accessMode} />
              <RevealPolicyBadge policy={env.revealPolicy} />
              <span>{pluralize(env.variableCount, "variable")}</span>
              <span aria-hidden className="text-muted-foreground/40">·</span>
              <span>{pluralize(env.secretCount, "secret")}</span>
              <span aria-hidden className="text-muted-foreground/40">·</span>
              <span>{env.lastSyncedAt ? `Synced ${formatRelative(env.lastSyncedAt)}` : "Not synced yet"}</span>
              {!env.canWrite && !env.archived ? (
                <>
                  <span aria-hidden className="text-muted-foreground/40">·</span>
                  <span>Read-only</span>
                </>
              ) : null}
            </div>
          </div>
          <div className="flex shrink-0 flex-wrap items-center gap-1.5">
            <Button asChild variant="outline" size="sm">
              <Link href={`/app/projects/${projectId}/compare?base=${env.id}`}><GitCompareArrows /> Compare</Link>
            </Button>
            <Button asChild variant="outline" size="sm">
              <Link href={`/app/projects/${projectId}/history?env=${env.id}`}><History /> History</Link>
            </Button>
            {env.canManage ? (
              <Button variant="ghost" size="icon-sm" onClick={() => setAccessOpen(true)} aria-label="Access" title="Environment access">
                <Settings2 />
              </Button>
            ) : null}
            <Button variant="ghost" size="icon-sm" onClick={() => { void envQuery.refetch(); void variablesQuery.refetch(); }} disabled={variablesQuery.isFetching} aria-label="Refresh" title="Refresh">
              <RefreshCw className={variablesQuery.isFetching ? "animate-spin" : ""} />
            </Button>
          </div>
        </div>
      </div>

      {archived ? (
        <div className="flex items-start gap-2.5 rounded-lg border border-warning/30 bg-warning/10 px-4 py-3 text-sm">
          <TriangleAlert className="mt-0.5 h-4 w-4 shrink-0 text-warning" />
          <div>
            <p className="font-medium">This environment is read-only because its project is archived.</p>
            <p className="text-muted-foreground">Restore the project from Project Settings to add, edit, or push variables.</p>
          </div>
        </div>
      ) : null}

      {variablesQuery.isLoading ? (
        <Card>
          <CardContent className="space-y-3 p-5">
            {Array.from({ length: 6 }).map((_, i) => <Skeleton key={i} className="h-11 w-full" />)}
          </CardContent>
        </Card>
      ) : variablesQuery.isError ? (
        <Card>
          <CardContent className="p-0">
            <ErrorState
              className="border-0"
              title="Could not load variables"
              message={errorMessage(variablesQuery.error)}
              onRetry={() => void variablesQuery.refetch()}
            />
          </CardContent>
        </Card>
      ) : emptyEnvironment ? (
        <Card>
          <CardContent className="px-6 py-12 text-center">
            <div className="mx-auto mb-3 flex h-10 w-10 items-center justify-center rounded-lg border bg-muted/40 text-muted-foreground">
              <KeyRound className="h-4 w-4" />
            </div>
            <h2 className="text-sm font-semibold">No variables yet</h2>
            <p className="mx-auto mt-1 max-w-sm text-xs leading-relaxed text-muted-foreground">
              {canWrite ? "Add a variable or import a .env file to get started." : "No variables have been added yet."}
            </p>
            {canWrite ? (
              <div className="mt-4 flex flex-wrap justify-center gap-2">
                <Button size="sm" onClick={() => setFormState({ open: true, mode: "create" })}><Plus /> Add variable</Button>
                <Button size="sm" variant="outline" onClick={() => openImport()}><FileUp /> Import .env</Button>
              </div>
            ) : null}
          </CardContent>
        </Card>
      ) : (
      <Card>
        <CardContent className="p-0">
          {/* Toolbar */}
          <div className="flex flex-col gap-3 border-b p-3 lg:flex-row lg:items-center">
            <div className="relative min-w-0 flex-1 lg:max-w-xs">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
              <Input value={searchInput} onChange={(e) => setSearchInput(e.target.value)} placeholder="Search name or description…" className="h-8 pl-8 pr-7 text-xs" aria-label="Search variables" />
              {searchInput ? (
                <button type="button" onClick={() => setSearchInput("")} className="absolute right-2 top-1/2 -translate-y-1/2 rounded p-0.5 text-muted-foreground hover:text-foreground" aria-label="Clear search">
                  <X className="h-3.5 w-3.5" />
                </button>
              ) : null}
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <div className="inline-flex rounded-md border bg-muted/40 p-0.5" role="group" aria-label="Filter by classification">
                {([
                  { value: "", label: "All" },
                  { value: "true", label: "Secrets" },
                  { value: "false", label: "Config" },
                ] as const).map((tab) => (
                  <button
                    key={tab.value}
                    type="button"
                    onClick={() => { setSecretFilter(tab.value); setPage(0); }}
                    aria-pressed={secretFilter === tab.value}
                    className={cn("rounded px-2.5 py-1 text-[11px] font-medium transition-colors", secretFilter === tab.value ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground")}
                  >
                    {tab.label}
                  </button>
                ))}
              </div>
              <Select
                aria-label="Filter by value type"
                className="h-8 w-[116px] text-xs"
                value={typeFilter}
                onValueChange={(value) => { setTypeFilter(value); setPage(0); }}
                options={[
                  { value: "", label: "All types" },
                  { value: "STRING", label: "String" },
                  { value: "NUMBER", label: "Number" },
                  { value: "BOOLEAN", label: "Boolean" },
                  { value: "JSON", label: "JSON" },
                  { value: "URL", label: "URL" },
                ]}
              />
              <Select
                aria-label="Sort variables"
                className="h-8 w-[142px] text-xs"
                value={`${sort}:${order}`}
                onValueChange={(value) => {
                  const [nextSort, nextOrder] = value.split(":") as ["key" | "updatedAt" | "createdAt", "asc" | "desc"];
                  setSort(nextSort);
                  setOrder(nextOrder);
                  setPage(0);
                }}
                options={[
                  { value: "key:asc", label: "Name A → Z" },
                  { value: "key:desc", label: "Name Z → A" },
                  { value: "updatedAt:desc", label: "Recently updated" },
                  { value: "createdAt:desc", label: "Recently added" },
                ]}
              />
            </div>
            <div className="flex flex-wrap items-center gap-2 lg:ml-auto">
              <Button variant="outline" size="sm" onClick={() => openImport()} disabled={!canWrite} title={!canWrite ? "You need write access to import variables" : undefined}>
                <Upload /> Import
              </Button>
              <Button size="sm" onClick={() => setFormState({ open: true, mode: "create" })} disabled={!canWrite} title={!canWrite ? "You need write access to add variables" : undefined}>
                <Plus /> Add variable
              </Button>
              <DropdownMenu>
                <DropdownMenuTrigger asChild>
                  <Button variant="outline" size="icon-sm" aria-label="More actions" title="More actions">
                    <MoreHorizontal />
                  </Button>
                </DropdownMenuTrigger>
                <DropdownMenuContent align="end" className="w-[190px]">
                  <DropdownMenuItem onSelect={() => setExportOpen(true)} className="cursor-pointer">
                    <Download /> Export
                  </DropdownMenuItem>
                  <DropdownMenuItem
                    disabled={!canCopy}
                    onSelect={() => setCopyOpen(true)}
                    className="cursor-pointer"
                    title={!canCopy ? (env.secretCount > 0 && !env.canReveal ? "Copying secrets requires reveal access in this environment" : "You need write access to another environment") : undefined}
                  >
                    <Copy /> Copy to…
                  </DropdownMenuItem>
                </DropdownMenuContent>
              </DropdownMenu>
            </div>
          </div>

          {/* Bulk bar */}
          {selected.size > 0 ? (
            <div className="flex flex-wrap items-center gap-3 border-b bg-primary/[0.05] px-3.5 py-2.5 text-xs">
              <span className="inline-flex items-center gap-1.5 font-medium text-primary"><Check className="h-3.5 w-3.5" /> {pluralize(selected.size, "variable")} selected</span>
              <button type="button" onClick={() => setSelected(new Set())} className="text-muted-foreground underline-offset-2 hover:text-foreground hover:underline">Clear selection</button>
              <Button variant="destructive-outline" size="sm" className="ml-auto h-7 text-[11px]" onClick={() => setBulkDeleteOpen(true)} disabled={!canWrite}>
                <Trash2 /> Delete selected
              </Button>
            </div>
          ) : null}

          {items.length === 0 ? (
            <EmptyState
              className="border-0"
              icon={<Search className="h-5 w-5" />}
              title="No variables match your filters"
              description="Try a different search term, classification, or value type."
              action={<Button variant="outline" size="sm" onClick={() => { setSearchInput(""); setSearch(""); setSecretFilter(""); setTypeFilter(""); setPage(0); }}>Clear all filters</Button>}
            />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[880px] text-sm">
                <thead>
                  <tr className="border-b bg-muted/40 text-left text-[11px] text-muted-foreground">
                    <th className="w-10 px-4 py-2.5">
                      <Checkbox
                        checked={allSelected ? true : someSelected ? "indeterminate" : false}
                        onCheckedChange={toggleSelectAll}
                        aria-label="Select all variables on this page"
                      />
                    </th>
                    <th className="px-3 py-2.5 font-medium">Variable</th>
                    <th className="px-3 py-2.5 font-medium">Type</th>
                    <th className="px-3 py-2.5 font-medium">Value</th>
                    <th className="px-3 py-2.5 font-medium">Last updated</th>
                    <th className="px-4 py-2.5 text-right font-medium">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {items.map((variable) => {
                    const revealedEntry = revealed[variable.id];
                    const isRevealed = !!revealedEntry;
                    const selectedRow = selected.has(variable.id);
                    const expiringSoon = variable.expiresAt && new Date(variable.expiresAt).getTime() - Date.now() < 14 * 86_400_000;
                    const expired = variable.expiresAt && new Date(variable.expiresAt).getTime() <= Date.now();
                    return (
                      <tr key={variable.id} className={cn("align-middle transition-colors", selectedRow ? "bg-primary/[0.045]" : "hover:bg-accent/30")}>
                        <td className="px-4 py-3">
                          <Checkbox checked={selectedRow} onCheckedChange={() => toggleSelect(variable.id)} aria-label={`Select ${variable.key}`} />
                        </td>
                        <td className="max-w-[260px] px-3 py-3">
                          <div className="flex items-center gap-1.5">
                            <span className="truncate font-mono text-[12.5px] font-medium">{variable.key}</span>
                            {variable.isSecret ? <Lock className="h-3 w-3 shrink-0 text-primary" aria-label="Secret" /> : null}
                          </div>
                          {variable.description ? <p className="mt-0.5 truncate text-[11px] text-muted-foreground" title={variable.description}>{variable.description}</p> : null}
                          <div className="mt-1 flex flex-wrap items-center gap-1">
                            {variable.tags.slice(0, 3).map((tag) => (
                              <span key={tag} className="rounded border bg-background px-1.5 py-px text-[10px] text-muted-foreground">{tag}</span>
                            ))}
                            {variable.tags.length > 3 ? <span className="text-[10px] text-muted-foreground">+{variable.tags.length - 3}</span> : null}
                            {variable.expiresAt ? (
                              <span className={cn("inline-flex items-center gap-1 rounded px-1.5 py-px text-[10px]", expired ? "bg-destructive/10 text-destructive" : expiringSoon ? "bg-warning/15 text-warning" : "text-muted-foreground")}>
                                <Clock className="h-2.5 w-2.5" /> {expired ? "Rotation overdue" : `Rotate by ${formatDate(variable.expiresAt, false)}`}
                              </span>
                            ) : null}
                          </div>
                        </td>
                        <td className="px-3 py-3">
                          <div className="flex flex-col items-start gap-1">
                            <Badge variant={variable.isSecret ? "warning" : "neutral"}>{variable.isSecret ? "Secret" : "Config"}</Badge>
                            <ValueTypeBadge type={variable.valueType} />
                          </div>
                        </td>
                        <td className="max-w-[300px] px-3 py-3">
                          {variable.isSecret ? (
                            isRevealed && revealedEntry ? (
                              <div className="flex items-start gap-1.5">
                                <code className="max-w-[240px] break-all rounded bg-warning/10 px-1.5 py-0.5 font-mono text-[12px] text-foreground">{revealedEntry.value || "(empty)"}</code>
                                <CopyButton value={revealedEntry.value} toastLabel="Secret copied — clipboard is sensitive" />
                              </div>
                            ) : (
                              <button
                                type="button"
                                onClick={() => void toggleReveal(variable)}
                                disabled={!env.canReveal || revealBusyId === variable.id}
                                className="group inline-flex items-center gap-2 rounded px-1 py-0.5 text-left font-mono text-[12px] text-muted-foreground transition-colors hover:text-foreground disabled:cursor-not-allowed disabled:opacity-60"
                                title={!env.canReveal ? "You don't have permission to reveal secrets in this environment" : "Reveal for 60 seconds (audited)"}
                              >
                                <span className="tracking-wider">••••••••••••</span>
                                {revealBusyId === variable.id ? <Spinner className="h-3 w-3" /> : env.canReveal ? <Eye className="h-3.5 w-3.5 text-muted-foreground group-hover:text-primary" /> : <Lock className="h-3 w-3" />}
                              </button>
                            )
                          ) : (
                            <code className="block max-w-[280px] truncate font-mono text-[12px] text-muted-foreground" title={(variable.value ?? "").length > 60 ? (variable.value ?? "") : undefined}>
                              {variable.value === "" ? <span className="text-muted-foreground/60">(empty)</span> : (variable.value ?? "")}
                            </code>
                          )}
                          {isRevealed ? (
                            <button type="button" onClick={() => void toggleReveal(variable)} className="mt-1 inline-flex items-center gap-1 text-[10px] text-muted-foreground hover:text-foreground">
                              <EyeOff className="h-3 w-3" /> Hide now (auto-hides in 60s)
                            </button>
                          ) : null}
                        </td>
                        <td className="whitespace-nowrap px-3 py-3">
                          <div className="text-xs text-foreground/90">{formatRelative(variable.updatedAt)}</div>
                          <div className="mt-0.5 text-[11px] text-muted-foreground">{variable.updatedBy?.name ?? "Unknown"}</div>
                        </td>
                        <td className="px-4 py-3">
                          <div className="flex items-center justify-end gap-1">
                            {variable.isSecret ? (
                              <Button variant="ghost" size="sm" className="h-8 gap-1.5 px-2 text-xs" onClick={() => void toggleReveal(variable)} disabled={!env.canReveal || revealBusyId === variable.id} title={!env.canReveal ? "Reveal permission required" : undefined}>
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
                                <DropdownMenuItem disabled={!canWrite} onSelect={() => setFormState({ open: true, mode: "edit", variable, baseVersion: env.version })} className="cursor-pointer">
                                  <Pencil /> Edit variable
                                </DropdownMenuItem>
                                {variable.isSecret ? (
                                  <DropdownMenuItem
                                    disabled={!canWrite || !env.canReveal}
                                    onSelect={() => setRotating({ variable, baseVersion: env.version })}
                                    className="cursor-pointer"
                                    title={!env.canReveal ? "Reveal access is required to rotate a secret" : undefined}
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
                                <DropdownMenuItem destructive disabled={!canWrite} onSelect={() => setDeleting({ variable, baseVersion: env.version })} className="cursor-pointer">
                                  <Trash2 /> Delete variable
                                </DropdownMenuItem>
                              </DropdownMenuContent>
                            </DropdownMenu>
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}

          {variablesQuery.data && variablesQuery.data.total > 0 ? (
            <div className="flex flex-wrap items-center justify-between gap-3 border-t px-4 py-3 text-xs text-muted-foreground">
              <span>
                Showing {variablesQuery.data.items.length} of {variablesQuery.data.total} {variablesQuery.data.total === 1 ? "variable" : "variables"}
                {hasActiveFilters ? " (filtered)" : ""}
                {selected.size > 0 ? ` · ${selected.size} selected` : ""}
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
        </CardContent>
      </Card>
      )}

      <p className="flex items-start gap-1.5 text-[11px] leading-relaxed text-muted-foreground">
        <Lock className="mt-0.5 h-3 w-3 shrink-0" />
        Values stay encrypted at rest; reveals are audited and auto-hide after 60 seconds.
      </p>

      <VariableFormDialog
        mode={formState.mode}
        environmentId={envId}
        variable={formState.variable}
        baseVersion={formState.baseVersion}
        open={formState.open}
        onOpenChange={(open) => setFormState((prev) => ({ ...prev, open }))}
        canReveal={env.canReveal}
      />
      <RotateSecretDialog
        environmentId={envId}
        variable={rotating?.variable ?? null}
        baseVersion={rotating?.baseVersion}
        onOpenChange={(open) => !open && setRotating(null)}
      />
      <VariableHistoryDialog environmentId={envId} variable={historyVariable} onOpenChange={(open) => !open && setHistoryVariable(null)} />
      <ImportVariablesDialog
        environmentId={envId}
        environmentName={env.name}
        baseVersion={importBaseVersion}
        open={importOpen}
        onOpenChange={setImportOpen}
      />
      <ExportVariablesDialog environmentId={envId} environmentName={env.name} canReveal={env.canReveal} open={exportOpen} onOpenChange={setExportOpen} />
      <EnvironmentAccessDialog environmentId={envId} open={accessOpen} onOpenChange={setAccessOpen} />
      <CopyVariablesDialog
        open={copyOpen}
        onOpenChange={setCopyOpen}
        source={{ id: env.id, name: env.name, secretCount: env.secretCount, canReveal: env.canReveal }}
        targets={otherTargets}
      />

      <AlertDialog open={!!deleting} onOpenChange={(open) => !open && setDeleting(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Delete {deleting?.variable.key}?</AlertDialogTitle>
            <AlertDialogDescription>
              {deleting?.variable.isSecret ? "This permanently removes the encrypted secret and its value. " : "This permanently removes the variable. "}
              A new version is created without it, so developers who already pulled the current version keep their local copy until they pull again.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction destructive disabled={deletingBusy} onClick={(e) => { e.preventDefault(); void deleteOne(); }}>
              {deletingBusy ? <Spinner className="text-destructive-foreground" /> : <Trash2 className="h-4 w-4" />} Delete variable
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <AlertDialog open={bulkDeleteOpen} onOpenChange={setBulkDeleteOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Delete {pluralize(selected.size, "selected variable")}?</AlertDialogTitle>
            <AlertDialogDescription>
              This removes every selected variable from {env.name}. Each deletion is recorded as a version, so the change can be rolled back from version history.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction destructive disabled={deletingBusy} onClick={(e) => { e.preventDefault(); void deleteSelected(); }}>
              {deletingBusy ? <Spinner className="text-destructive-foreground" /> : <Trash2 className="h-4 w-4" />} Delete {selected.size} variable{selected.size === 1 ? "" : "s"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
