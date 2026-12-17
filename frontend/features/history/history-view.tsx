"use client";

import * as React from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, ArrowRight, CheckCircle2, GitCompareArrows, History, Lock, RefreshCw, RotateCcw, TriangleAlert } from "lucide-react";
import { toast } from "sonner";
import { useProject } from "@/features/projects/project-context";
import { CompareVersionsDialog } from "@/features/history/compare-versions-dialog";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { Select } from "@/components/ui/select";
import { EmptyState, ErrorState, Skeleton, Spinner } from "@/components/ui/feedback";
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
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { cn, formatDate, formatRelative, pluralize, titleCase } from "@/lib/utils";
import type { RollbackResult, VersionDetail, VersionPage, VersionSummary } from "@/types/api";

function SummaryChips({ summary }: { summary: VersionSummary["summary"] }) {
  const items: Array<{ label: string; className: string }> = [];
  if (summary.added) items.push({ label: `+${summary.added} added`, className: "text-emerald-600 dark:text-emerald-400" });
  if (summary.updated) items.push({ label: `~${summary.updated} updated`, className: "text-primary" });
  if (summary.deleted) items.push({ label: `-${summary.deleted} removed`, className: "text-destructive" });
  if (summary.rotated) items.push({ label: `${summary.rotated} rotated`, className: "text-amber-600 dark:text-amber-400" });
  return (
    <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-[11px] font-medium">
      {items.length === 0 ? <span className="text-muted-foreground">No change counts</span> : items.map((item) => (
        <span key={item.label} className={item.className}>{item.label}</span>
      ))}
    </div>
  );
}

function ChangeValue({ label, value, masked, isSecret }: { label: string; value?: string; masked: boolean; isSecret: boolean }) {
  if (masked) {
    return (
      <span className="inline-flex min-w-0 items-center gap-1.5 font-mono text-[12px] text-muted-foreground">
        <span className="text-[10px] font-medium text-muted-foreground/70">{label}</span>
        <Lock className="h-3 w-3" /> ••••••••
      </span>
    );
  }
  if (value === undefined) {
    return <span className="font-mono text-[12px] text-muted-foreground/60">{label} —</span>;
  }
  return (
    <span className="inline-flex min-w-0 max-w-full items-baseline gap-1.5">
      <span className="shrink-0 text-[10px] font-medium text-muted-foreground/70">{label}</span>
      <span className={cn("truncate font-mono text-[12px]", isSecret ? "text-muted-foreground" : "")} title={value.length > 80 ? value : undefined}>
        {value === "" ? <span className="text-muted-foreground/70">(empty)</span> : value}
      </span>
    </span>
  );
}

function ChangeRow({ change }: { change: VersionDetail["changes"][number] }) {
  const opVariant = change.operation === "CREATED" ? "success" : change.operation === "DELETED" ? "danger" : "orange";
  const opLabel = change.operation === "CREATED" ? "Added" : change.operation === "DELETED" ? "Deleted" : "Updated";
  const hasOld = change.operation !== "CREATED";
  const hasNew = change.operation !== "DELETED";
  const contextFields = change.changedFields.filter((f) => f !== "value" && f !== "rotatedAt");
  return (
    <div className="rounded-lg border bg-background/60 p-3.5">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant={opVariant}>{opLabel}</Badge>
        <span className="font-mono text-[12.5px] font-medium">{change.key}</span>
        {change.oldIsSecret || change.newIsSecret ? <Lock className="h-3 w-3 text-primary" aria-label="Secret variable" /> : null}
        {change.secretRotated ? <Badge variant="warning">Secret rotated</Badge> : null}
        {contextFields.length > 0 ? <span className="text-[11px] text-muted-foreground">Changed: {contextFields.map(titleCase).join(", ")}</span> : null}
      </div>
      <div className="mt-2.5 flex flex-col gap-1.5 sm:flex-row sm:items-center sm:gap-3">
        {hasOld ? <ChangeValue label="from" value={change.oldValue} masked={change.oldMasked} isSecret={change.oldIsSecret} /> : null}
        {hasOld && hasNew ? <ArrowRight className="hidden h-3.5 w-3.5 shrink-0 text-muted-foreground/60 sm:block" /> : null}
        {hasNew ? <ChangeValue label={hasOld ? "to" : "value"} value={change.newValue} masked={change.newMasked} isSecret={change.newIsSecret} /> : null}
      </div>
    </div>
  );
}

export function VersionHistoryView() {
  const { project, projectId } = useProject();
  const searchParams = useSearchParams();
  const envs = project.environments;
  const initialEnv = React.useMemo(() => {
    const preferred = searchParams.get("env");
    return envs.find((e) => e.id === preferred)?.id ?? envs[0]?.id ?? "";
  }, [envs, searchParams]);
  const [envId, setEnvId] = React.useState(initialEnv);
  const [page, setPage] = React.useState(0);
  const [selectedVersion, setSelectedVersion] = React.useState<number | null>(null);
  const [rollbackOpen, setRollbackOpen] = React.useState(false);
  const [rollbackBaseVersion, setRollbackBaseVersion] = React.useState<number | undefined>(undefined);
  const [rollingBack, setRollingBack] = React.useState(false);
  const [compareOpen, setCompareOpen] = React.useState(false);
  const [compareFrom, setCompareFrom] = React.useState<number | undefined>(undefined);
  const [compareTo, setCompareTo] = React.useState<number | undefined>(undefined);
  const queryClient = useQueryClient();

  const env = envs.find((e) => e.id === envId);
  const base = `/app/projects/${projectId}`;

  React.useEffect(() => {
    if (envs.length > 0 && !envs.some((e) => e.id === envId)) {
      setEnvId(envs[0]!.id);
    }
  }, [envs, envId]);

  const versionsQuery = useQuery<VersionPage>({
    queryKey: ["versions", envId, page],
    queryFn: () => apiFetch<VersionPage>(`/environments/${envId}/versions?page=${page}&size=30`),
    enabled: !!envId,
  });

  React.useEffect(() => {
    const items = versionsQuery.data?.items ?? [];
    if (items.length > 0 && (selectedVersion === null || !items.some((v) => v.version === selectedVersion))) {
      setSelectedVersion(items[0]!.version);
    }
    if (items.length === 0 && selectedVersion !== null) {
      setSelectedVersion(null);
    }
  }, [versionsQuery.data, selectedVersion]);

  const detailQuery = useQuery<VersionDetail>({
    queryKey: ["version-detail", envId, selectedVersion],
    queryFn: () => apiFetch<VersionDetail>(`/environments/${envId}/versions/${selectedVersion}`),
    enabled: !!envId && selectedVersion !== null,
  });

  function changeEnvironment(next: string) {
    setEnvId(next);
    setPage(0);
    setSelectedVersion(null);
  }

  async function rollback() {
    if (!env || selectedVersion === null) return;
    setRollingBack(true);
    try {
      const result = await apiFetch<RollbackResult>(`/environments/${env.id}/versions/${selectedVersion}/rollback`, {
        method: "POST",
        body: { message: `Rolled back to version ${selectedVersion}`, baseVersion: rollbackBaseVersion },
      });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["versions", env.id] }),
        queryClient.invalidateQueries({ queryKey: ["version-detail", env.id] }),
        queryClient.invalidateQueries({ queryKey: ["variables", env.id] }),
        queryClient.invalidateQueries({ queryKey: ["environment", env.id] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["projects"] }),
        queryClient.invalidateQueries({ queryKey: ["compare"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
      setRollbackOpen(false);
      setPage(0);
      setSelectedVersion(result.version);
      toast.success(`Rolled back to v${result.rolledBackTo}. Created version v${result.version} (+${result.added} ~${result.updated} -${result.deleted}).`);
    } catch (error) {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(errorMessage(error));
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ["versions", env.id] }),
          queryClient.invalidateQueries({ queryKey: ["version-detail", env.id] }),
          queryClient.invalidateQueries({ queryKey: ["variables", env.id] }),
          queryClient.invalidateQueries({ queryKey: ["environment", env.id] }),
          queryClient.invalidateQueries({ queryKey: ["project"] }),
        ]);
        setRollbackOpen(false);
        return;
      }
      toast.error(errorMessage(error));
    } finally {
      setRollingBack(false);
    }
  }

  if (envs.length === 0) {
    return <EmptyState icon={<History className="h-5 w-5" />} title="No environments available" description="Create an environment and add variables to start building version history." />;
  }

  const versions = versionsQuery.data?.items ?? [];
  const canRollback = !!env && env.canWrite && env.version > 0 && selectedVersion !== null && selectedVersion !== env.version;

  function openCompare() {
    const currentVersion = env?.version ?? versions[0]?.version;
    if (currentVersion === undefined) return;
    const older = versions.find((v) => v.version !== currentVersion)?.version;
    const from = selectedVersion !== null && selectedVersion !== currentVersion ? selectedVersion : older ?? currentVersion;
    setCompareFrom(from);
    setCompareTo(currentVersion);
    setCompareOpen(true);
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <h2 className="text-sm font-semibold tracking-tight">Version history</h2>
          <p className="mt-0.5 text-xs text-muted-foreground">
            Restore snapshots or compare versions. Secrets stay masked.
          </p>
        </div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">
          <Select
            aria-label="Select environment"
            className="h-8 w-[170px] text-xs"
            value={envId}
            onValueChange={changeEnvironment}
            options={envs.map((e) => ({ value: e.id, label: `${e.name} · v${e.version}` }))}
          />
          <Button
            variant="outline"
            size="sm"
            onClick={openCompare}
            disabled={versions.length < 2}
            title={versions.length < 2 ? "Create at least two versions to compare" : "Compare an old version with a new version"}
          >
            <GitCompareArrows /> Compare versions
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link href={`${base}/environments/${envId}`}>Open environment</Link>
          </Button>
          <Button variant="outline" size="sm" onClick={() => { void versionsQuery.refetch(); if (selectedVersion !== null) void detailQuery.refetch(); }} disabled={versionsQuery.isFetching}>
            <RefreshCw className={versionsQuery.isFetching ? "animate-spin" : ""} /> Refresh
          </Button>
        </div>
      </div>

      {versionsQuery.isLoading ? (
        <div className="grid gap-4 lg:grid-cols-[340px_1fr]">
          <div className="space-y-2.5">{Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-[84px] rounded-lg" />)}</div>
          <Skeleton className="h-[360px] rounded-lg" />
        </div>
      ) : versionsQuery.isError ? (
        <ErrorState title="Could not load versions" message={errorMessage(versionsQuery.error)} onRetry={() => void versionsQuery.refetch()} />
      ) : versions.length === 0 ? (
        <EmptyState
          icon={<History className="h-5 w-5" />}
          title="No versions yet"
          description="Add variables to start creating versions."
          action={<Button asChild><Link href={`${base}/environments/${envId}`}>Add variables</Link></Button>}
        />
      ) : (
        <div className="grid items-start gap-4 lg:grid-cols-[340px_1fr]">
          <div className="space-y-2">
            {versions.map((version) => {
              const active = version.version === selectedVersion;
              return (
                <button
                  key={version.id}
                  type="button"
                  onClick={() => setSelectedVersion(version.version)}
                  aria-pressed={active}
                  className={cn(
                    "w-full rounded-lg border p-3.5 text-left transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                    active ? "border-primary/50 bg-primary/[0.06]" : "bg-card hover:border-border hover:bg-accent/30",
                  )}
                >
                  <div className="flex items-center gap-2">
                    <span className={cn("inline-flex h-6 min-w-8 items-center justify-center rounded-md px-1.5 font-mono text-[11px] font-semibold", active ? "bg-primary text-primary-foreground" : "border bg-background text-muted-foreground")}>
                      v{version.version}
                    </span>
                    <span className="min-w-0 flex-1 truncate text-[13px] font-medium">{version.message || "Configuration updated"}</span>
                    {version.version === env?.version ? <Badge variant="success">Current</Badge> : null}
                  </div>
                  <div className="mt-2 flex items-center justify-between gap-2">
                    <span className="truncate text-[11px] text-muted-foreground">
                      {version.createdBy?.name ?? "System"} · {formatRelative(version.createdAt)}
                    </span>
                    <span className="shrink-0 text-[11px] text-muted-foreground">{pluralize(version.variableCount, "var")}</span>
                  </div>
                  <div className="mt-2"><SummaryChips summary={version.summary} /></div>
                </button>
              );
            })}
            {versionsQuery.data && versionsQuery.data.totalPages > 1 ? (
              <div className="flex items-center justify-between pt-1 text-[11px] text-muted-foreground">
                <Button variant="outline" size="sm" disabled={page === 0} onClick={() => setPage((p) => Math.max(0, p - 1))}>Previous</Button>
                <span>Page {page + 1} / {versionsQuery.data.totalPages}</span>
                <Button variant="outline" size="sm" disabled={page + 1 >= versionsQuery.data.totalPages} onClick={() => setPage((p) => p + 1)}>Next</Button>
              </div>
            ) : null}
          </div>

          <Card className="lg:sticky lg:top-6">
            {detailQuery.isLoading || selectedVersion === null ? (
              <CardContent className="space-y-3 p-5">
                <Skeleton className="h-7 w-44" />
                <Skeleton className="h-4 w-64" />
                <Skeleton className="h-20 w-full" />
                <Skeleton className="h-20 w-full" />
              </CardContent>
            ) : detailQuery.isError || !detailQuery.data ? (
              <ErrorState className="border-0" message={errorMessage(detailQuery.error)} onRetry={() => void detailQuery.refetch()} />
            ) : (
              <>
                <div className="flex flex-col gap-3 border-b p-5 sm:flex-row sm:items-start sm:justify-between">
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-mono text-lg font-semibold">v{detailQuery.data.version}</span>
                      <h3 className="text-[15px] font-semibold tracking-tight">{detailQuery.data.message || "Configuration updated"}</h3>
                      {detailQuery.data.version === env?.version ? <Badge variant="success">Current</Badge> : null}
                    </div>
                    <p className="mt-1.5 text-xs text-muted-foreground">
                      {detailQuery.data.createdBy?.name ?? "System"} · {formatDate(detailQuery.data.createdAt)} · {pluralize(detailQuery.data.variableCount, "variable")} in snapshot
                    </p>
                    <div className="mt-2"><SummaryChips summary={detailQuery.data.summary} /></div>
                  </div>
                  <div className="shrink-0">
                    {selectedVersion === env?.version ? (
                      <span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground"><CheckCircle2 className="h-3.5 w-3.5 text-success" /> Current version</span>
                    ) : (
                      <Button variant="outline" size="sm" disabled={!canRollback} onClick={() => { setRollbackBaseVersion(env?.version); setRollbackOpen(true); }} title={!env?.canWrite ? "You need write access to restore versions" : undefined}>
                        <RotateCcw /> Roll back to v{detailQuery.data.version}
                      </Button>
                    )}
                  </div>
                </div>
                <CardContent className="p-5">
                  {detailQuery.data.changes.length === 0 ? (
                    <p className="py-8 text-center text-sm text-muted-foreground">No per-variable changes recorded for this version.</p>
                  ) : (
                    <div className="space-y-2.5">
                      {detailQuery.data.changes.map((change, index) => (
                        <ChangeRow key={`${change.key}-${index}`} change={change} />
                      ))}
                    </div>
                  )}
                  <p className="mt-4 flex items-start gap-1.5 text-[11px] leading-relaxed text-muted-foreground">
                    <Lock className="mt-0.5 h-3 w-3 shrink-0" />
                    Secret values stay masked in history.
                  </p>
                </CardContent>
              </>
            )}
          </Card>
        </div>
      )}

      <CompareVersionsDialog
        open={compareOpen}
        onOpenChange={setCompareOpen}
        environmentId={envId}
        environmentName={env?.name ?? "this environment"}
        versions={versions}
        initialFrom={compareFrom}
        initialTo={compareTo}
      />

      <AlertDialog open={rollbackOpen} onOpenChange={setRollbackOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Roll back {env?.name} to v{selectedVersion}?</AlertDialogTitle>
            <AlertDialogDescription>
              Every current variable will be replaced by the snapshot from v{selectedVersion}. Variables added after that version are removed and secret values are restored and re-encrypted. A new version (v{(env?.version ?? 0) + 1}) is created, so you can roll forward again if needed.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <div className="flex items-start gap-2 rounded-md border border-warning/30 bg-warning/10 px-3 py-2.5 text-xs leading-relaxed">
            <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
            <span>Anyone who pulled the current version will receive the rolled-back configuration on their next pull.</span>
          </div>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction onClick={(e) => { e.preventDefault(); void rollback(); }} disabled={rollingBack}>
              {rollingBack ? <Spinner className="text-primary-foreground" /> : <RotateCcw className="h-4 w-4" />} Restore v{selectedVersion}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
