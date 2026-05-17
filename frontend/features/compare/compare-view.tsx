"use client";

import * as React from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { ArrowLeftRight, ArrowRight, Copy, GitCompareArrows, Lock, RefreshCw, Search } from "lucide-react";
import { useProject } from "@/features/projects/project-context";
import { CopyVariablesDialog } from "@/features/environments/copy-variables-dialog";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/select";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { apiFetch, errorMessage } from "@/lib/api";
import { cn } from "@/lib/utils";
import type { CompareEntry, CompareView, EnvironmentSummary } from "@/types/api";

function pickDefault(envs: EnvironmentSummary[], preferred: string | null, excludeId?: string): string {
  if (preferred && envs.some((e) => e.id === preferred && e.id !== excludeId)) return preferred;
  return envs.find((e) => e.id !== excludeId)?.id ?? "";
}

function initialSelection(envs: EnvironmentSummary[], baseParam: string | null, targetParam: string | null): { base: string; target: string } {
  if (envs.length < 2) return { base: envs[0]?.id ?? "", target: "" };
  const dev = envs.find((e) => e.slug === "development" || e.type === "DEVELOPMENT");
  const staging = envs.find((e) => e.slug === "staging" || e.type === "STAGING");
  const base = pickDefault(envs, baseParam, undefined);
  let target = targetParam && targetParam !== base && envs.some((e) => e.id === targetParam) ? targetParam : "";
  if (!target) target = staging && staging.id !== base ? staging.id : dev && dev.id !== base ? dev.id : envs.find((e) => e.id !== base)?.id ?? "";
  return { base: base || dev?.id || envs[0]!.id, target };
}

function statusBadge(entry: CompareEntry) {
  switch (entry.status) {
    case "SAME":
      return <Badge variant="neutral">Same</Badge>;
    case "CHANGED":
      return <Badge variant="orange">Changed</Badge>;
    case "ONLY_BASE":
      return <Badge variant="warning">Only in base</Badge>;
    case "ONLY_TARGET":
      return <Badge variant="blue">Only in target</Badge>;
  }
}

function ValueCell({ present, masked, value }: { present: boolean; masked: boolean; value?: string }) {
  if (!present) return <span className="text-muted-foreground/50">—</span>;
  if (masked) {
    return (
      <span className="inline-flex items-center gap-1.5 font-mono text-[12px] text-muted-foreground">
        <Lock className="h-3 w-3" /> ••••••••
      </span>
    );
  }
  const display = value === undefined ? "" : value;
  return (
    <span className="block max-w-[280px] truncate font-mono text-[12px]" title={display.length > 60 ? display : undefined}>
      {display === "" ? <span className="text-muted-foreground/70">(empty)</span> : display}
    </span>
  );
}

export function EnvironmentCompareView() {
  const { project, projectId } = useProject();
  const searchParams = useSearchParams();
  const envs = project.environments;
  const initial = React.useMemo(
    () => initialSelection(envs, searchParams.get("base"), searchParams.get("target")),
    // Initial selection only; later selector changes are local state.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [],
  );
  const [baseId, setBaseId] = React.useState(initial.base);
  const [targetId, setTargetId] = React.useState(initial.target);
  const [filter, setFilter] = React.useState<"all" | "differences" | "missing">("all");
  const [search, setSearch] = React.useState("");
  const [copyOpen, setCopyOpen] = React.useState(false);

  const compareQuery = useQuery<CompareView>({
    queryKey: ["compare", projectId, baseId, targetId],
    queryFn: () => apiFetch<CompareView>(`/projects/${projectId}/compare?base=${baseId}&target=${targetId}`),
    enabled: !!baseId && !!targetId && baseId !== targetId,
  });

  const baseEnv = envs.find((e) => e.id === baseId);
  const targetEnv = envs.find((e) => e.id === targetId);

  React.useEffect(() => {
    // If an environment was removed or access changed, repair the selection.
    if (envs.length >= 2 && (!envs.some((e) => e.id === baseId) || !envs.some((e) => e.id === targetId))) {
      const next = initialSelection(envs, null, null);
      setBaseId(next.base);
      setTargetId(next.target);
    }
  }, [envs, baseId, targetId]);

  function changeBase(next: string) {
    setBaseId(next);
    if (next === targetId) {
      const other = envs.find((e) => e.id !== next);
      if (other) setTargetId(other.id);
    }
  }

  function changeTarget(next: string) {
    setTargetId(next);
    if (next === baseId) {
      const other = envs.find((e) => e.id !== next);
      if (other) setBaseId(other.id);
    }
  }

  if (envs.length < 2) {
    return (
      <EmptyState
        icon={<GitCompareArrows className="h-5 w-5" />}
        title="You need access to at least two environments"
        description="Environment comparison works across any two environments you can read. Ask a project admin for access to another environment, or create one."
        action={<Button asChild variant="outline"><Link href={`/app/projects/${projectId}`}>Back to project</Link></Button>}
      />
    );
  }

  const data = compareQuery.data;
  const hasBaseSecrets = data?.entries.some((e) => e.baseIsSecret) ?? false;
  const copyEligible = !!data && data.target.canWrite && (data.base.canReveal || !hasBaseSecrets);
  const q = search.trim().toLowerCase();
  const entries = (data?.entries ?? []).filter((entry) => {
    if (filter === "differences" && !entry.changed) return false;
    if (filter === "missing" && entry.status !== "ONLY_BASE" && entry.status !== "ONLY_TARGET") return false;
    if (q && !entry.key.toLowerCase().includes(q)) return false;
    return true;
  });

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <h2 className="text-sm font-semibold tracking-tight">Compare environments</h2>
          <p className="mt-0.5 max-w-2xl text-xs leading-relaxed text-muted-foreground">
            See changed values, missing variables, and extras between two environments. Secret values are compared on the server and never returned here.
          </p>
        </div>
        <div className="flex shrink-0 gap-2">
          <Button variant="outline" size="sm" onClick={() => void compareQuery.refetch()} disabled={compareQuery.isFetching || baseId === targetId}>
            <RefreshCw className={compareQuery.isFetching ? "animate-spin" : ""} /> Refresh
          </Button>
          <Button size="sm" onClick={() => setCopyOpen(true)} disabled={!copyEligible} title={!copyEligible ? "Requires write access to the target and reveal access (or no secrets) in the base" : undefined}>
            <Copy /> Copy base <ArrowRight /> target
          </Button>
        </div>
      </div>

      <Card>
        <CardContent className="p-4">
          <div className="grid items-end gap-3 sm:grid-cols-[1fr_auto_1fr]">
            <div className="space-y-1.5">
              <label htmlFor="compare-base" className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">Base environment</label>
              <Select id="compare-base" value={baseId} onChange={(e) => changeBase(e.target.value)} options={envs.map((e) => ({ value: e.id, label: `${e.name} · v${e.version}` }))} />
              {baseEnv ? (
                <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-muted-foreground">
                  <span>{baseEnv.variableCount} variables</span><span>·</span><span>{baseEnv.secretCount} secrets</span><span>·</span><span>{baseEnv.canReveal ? "reveal allowed" : "reveal restricted"}</span>
                </div>
              ) : null}
            </div>
            <Button
              type="button"
              variant="outline"
              size="icon"
              onClick={() => { const b = baseId; setBaseId(targetId); setTargetId(b); }}
              aria-label="Swap base and target environments"
              title="Swap environments"
              className="mb-5 hidden sm:inline-flex"
            >
              <ArrowLeftRight />
            </Button>
            <div className="space-y-1.5">
              <label htmlFor="compare-target" className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">Target environment</label>
              <Select id="compare-target" value={targetId} onChange={(e) => changeTarget(e.target.value)} options={envs.map((e) => ({ value: e.id, label: `${e.name} · v${e.version}` }))} />
              {targetEnv ? (
                <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-muted-foreground">
                  <span>{targetEnv.variableCount} variables</span><span>·</span><span>{targetEnv.secretCount} secrets</span><span>·</span><span>{targetEnv.canWrite ? "writable" : "read-only"}</span>
                </div>
              ) : null}
            </div>
          </div>
        </CardContent>
      </Card>

      {compareQuery.isLoading ? (
        <div className="space-y-3">
          <div className="grid gap-3 sm:grid-cols-5">{Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-20 rounded-lg" />)}</div>
          <Skeleton className="h-72 w-full rounded-lg" />
        </div>
      ) : compareQuery.isError ? (
        <ErrorState title="Comparison failed" message={errorMessage(compareQuery.error)} onRetry={() => void compareQuery.refetch()} />
      ) : !data ? (
        <EmptyState icon={<GitCompareArrows className="h-5 w-5" />} title="Select two different environments" description="Choose a base and target environment to compare their variables." />
      ) : (
        <>
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
            {[
              { label: "Total keys", value: data.summary.total, tone: "text-foreground" },
              { label: "Same", value: data.summary.same, tone: "text-foreground" },
              { label: "Changed", value: data.summary.changed, tone: "text-primary" },
              { label: "Only in base", value: data.summary.onlyBase, tone: "text-warning" },
              { label: "Only in target", value: data.summary.onlyTarget, tone: "text-sky-600 dark:text-sky-400" },
            ].map((stat) => (
              <div key={stat.label} className="rounded-lg border bg-card px-4 py-3 shadow-soft">
                <div className={cn("text-xl font-semibold tabular-nums", stat.tone)}>{stat.value}</div>
                <div className="mt-1 text-[11px] text-muted-foreground">{stat.label}</div>
              </div>
            ))}
          </div>

          {data.summary.missing > 0 ? (
            <div className="flex items-start gap-2.5 rounded-lg border border-warning/25 bg-warning/[0.07] px-4 py-3 text-xs leading-relaxed">
              <GitCompareArrows className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
              <span>
                <span className="font-medium">{data.summary.missing} variable{data.summary.missing === 1 ? "" : "s"}</span> exist in only one environment. Use <span className="font-medium">Copy base → target</span> to bring the target in line, or review the key list below.
              </span>
            </div>
          ) : null}

          <Card>
            <CardContent className="p-0">
              <div className="flex flex-col gap-2 border-b p-3 sm:flex-row sm:items-center">
                <div className="inline-flex w-fit rounded-lg border bg-muted/50 p-0.5">
                  {([
                    { value: "all", label: "All" },
                    { value: "differences", label: "Differences" },
                    { value: "missing", label: "Missing / extras" },
                  ] as const).map((tab) => (
                    <button
                      key={tab.value}
                      type="button"
                      onClick={() => setFilter(tab.value)}
                      className={cn(
                        "rounded-md px-2.5 py-1 text-xs font-medium transition-colors",
                        filter === tab.value ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground",
                      )}
                    >
                      {tab.label}
                    </button>
                  ))}
                </div>
                <div className="relative sm:ml-auto sm:w-56">
                  <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
                  <Input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Filter keys…" className="h-8 pl-8 text-xs" aria-label="Filter keys" />
                </div>
              </div>

              {entries.length === 0 ? (
                <EmptyState
                  className="border-0"
                  icon={<GitCompareArrows className="h-5 w-5" />}
                  title={data.entries.length === 0 ? "Both environments are empty" : "No entries match this view"}
                  description={data.entries.length === 0 ? "Add variables to either environment, then compare again." : filter === "differences" && data.summary.changed === 0 && data.summary.missing === 0 ? "The two environments have identical variable sets and values." : "Try another filter or search term."}
                  action={data.entries.length > 0 ? <Button variant="outline" size="sm" onClick={() => { setFilter("all"); setSearch(""); }}>Show all entries</Button> : undefined}
                />
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full min-w-[720px] text-sm">
                    <thead>
                      <tr className="border-b text-left text-[11px] uppercase tracking-wider text-muted-foreground">
                        <th className="px-4 py-2.5 font-medium">Variable</th>
                        <th className="px-4 py-2.5 font-medium">{data.base.name}</th>
                        <th className="px-4 py-2.5 font-medium">{data.target.name}</th>
                        <th className="px-4 py-2.5 font-medium">Status</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y">
                      {entries.map((entry) => (
                        <tr key={entry.key} className={cn("hover:bg-accent/30", entry.status === "CHANGED" && "bg-primary/[0.025]")}>
                          <td className="px-4 py-2.5">
                            <div className="flex items-center gap-1.5">
                              <span className="font-mono text-[12.5px] font-medium">{entry.key}</span>
                              {entry.baseIsSecret || entry.targetIsSecret ? <Lock className="h-3 w-3 text-primary" aria-label="Secret" /> : null}
                            </div>
                          </td>
                          <td className="px-4 py-2.5">
                            <ValueCell present={entry.status !== "ONLY_TARGET"} masked={entry.baseMasked} value={entry.baseValue} />
                          </td>
                          <td className="px-4 py-2.5">
                            <ValueCell present={entry.status !== "ONLY_BASE"} masked={entry.targetMasked} value={entry.targetValue} />
                          </td>
                          <td className="whitespace-nowrap px-4 py-2.5">{statusBadge(entry)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
              <div className="flex flex-wrap items-center justify-between gap-2 border-t px-4 py-2.5 text-[11px] text-muted-foreground">
                <span>Base v{data.base.version} · target v{data.target.version}</span>
                <span>Secret values are compared server-side and never returned</span>
              </div>
            </CardContent>
          </Card>
        </>
      )}

      <CopyVariablesDialog
        open={copyOpen}
        onOpenChange={setCopyOpen}
        source={{ id: data?.base.id ?? baseId, name: data?.base.name ?? baseEnv?.name ?? "Base", secretCount: hasBaseSecrets ? 1 : 0, canReveal: data?.base.canReveal ?? false }}
        targets={envs.map((e) => ({ id: e.id, name: e.name, canWrite: e.canWrite }))}
        fixedTargetId={targetId}
      />
    </div>
  );
}
